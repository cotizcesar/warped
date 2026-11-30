package com.warped.data.local.voicegen

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import com.warped.data.local.audio.AudioMastering
import com.warped.data.local.audio.WavWriter
import com.warped.data.local.generation.GenerationKeepAlive
import com.warped.data.local.inference.CpuTopology
import com.warped.data.local.inference.EngineManager
import com.warped.data.local.inference.ThermalMonitor
import com.warped.data.local.preferences.AdvancedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import timber.log.Timber
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Locale
import java.util.Random
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

data class VoiceGenProgress(val progress: Float, val phase: String)

data class VoiceGenerationResult(
    val file: File,
    val durationMs: Long,
    val sampleRate: Int,
    val bundle: VoiceBundles.Bundle,
    val voiceStyleId: String,
    val quality: VoiceQuality,
    val elapsedMs: Long,
)

/**
 * On-device neural voice synthesis engine powered by ONNX Runtime Android.
 *
 * Supports:
 * - **Supertonic 2 & Supertonic 3** (flow-matching diffusion TTS, 44.1 kHz,
 *   10 built-in studio voices F1–F5 & M1–M5, multilingual EN/ES/+).
 * - **Meta MMS-TTS (Spanish & English INT8)** (38 MB single-file VITS, 16 kHz).
 */
@Singleton
class VoiceGenerationEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val engineManager: EngineManager,
    private val keepAlive: GenerationKeepAlive,
    private val thermal: ThermalMonitor,
    private val advancedPreferences: AdvancedPreferences,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    sealed interface State {
        data object Idle : State
        data class Running(val progress: VoiceGenProgress) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val lock = Mutex()
    @Volatile private var cancelled = false

    val outputDir: File get() = File(context.filesDir, "voicegen/out").apply { mkdirs() }

    fun bundleDirFor(bundle: VoiceBundles.Bundle): File =
        File(context.filesDir, "voicegen/${bundle.id}")

    fun isBundleInstalled(bundle: VoiceBundles.Bundle): Boolean =
        VoiceBundles.isComplete(bundle, bundleDirFor(bundle))

    fun installedBundles(): List<VoiceBundles.Bundle> =
        VoiceBundles.ALL.filter { isBundleInstalled(it) }

    fun isInstalled(): Boolean = VoiceBundles.ALL.any { isBundleInstalled(it) }

    suspend fun activeBundle(): VoiceBundles.Bundle {
        val preferredId = runCatching { advancedPreferences.activeVoiceBundleId.first() }
            .getOrDefault(VoiceBundles.SUPERTONIC_2.id)
        val preferred = VoiceBundles.byId(preferredId)
        if (preferred != null && isBundleInstalled(preferred)) return preferred
        return installedBundles().firstOrNull() ?: preferred ?: VoiceBundles.SUPERTONIC_2
    }

    suspend fun preferredStyleId(): String =
        runCatching { advancedPreferences.activeVoiceStyleId.first() }.getOrDefault("F1")

    suspend fun preferredQuality(): VoiceQuality =
        VoiceQuality.fromKey(runCatching { advancedPreferences.voiceQuality.first() }.getOrNull())

    fun deleteBundle(bundle: VoiceBundles.Bundle): Boolean =
        bundleDirFor(bundle).deleteRecursively()

    fun cancel() {
        cancelled = true
    }

    /**
     * Synthesizes [text] into a studio-mastered, playable 16-bit PCM WAV file.
     *
     * @param language ISO 639-1 code (`es`, `en`, `fr`, `pt`, `ko`, etc.); if null,
     *   auto-detects from text / device locale constrained to the bundle's supported languages.
     * @param voiceStyleId Style ID (`F1`..`F5`, `M1`..`M5` for Supertonic; ignored by MMS).
     * @param speed Speaking rate multiplier (`0.75f`..`1.35f`, default `1.0f`).
     * @param quality Quality preset (`FAST` 5×, `BALANCED` 8×, `STUDIO` 12× default).
     * @param steps Explicit step override (optional; overrides [quality]).
     */
    suspend fun synthesize(
        text: String,
        language: String? = null,
        voiceStyleId: String? = null,
        speed: Float = 1.0f,
        quality: VoiceQuality? = null,
        steps: Int? = null,
        bundleOverride: VoiceBundles.Bundle? = null,
        seed: Long = System.currentTimeMillis(),
    ): VoiceGenerationResult = lock.withLock {
        val cleanText = text.trim()
        require(cleanText.isNotEmpty()) { "Voice synthesis text cannot be empty" }
        val bundle = bundleOverride ?: activeBundle()
        check(isBundleInstalled(bundle)) { "Voice model not installed: ${bundle.displayName}" }
        check(thermal.level.value < ThermalMonitor.Level.HOT) { "THERMAL" }
        check(!engineManager.isApiGenerationActive()) { "LOCAL_API_BUSY" }

        val effectiveQuality = quality ?: preferredQuality()
        val effectiveStyle = voiceStyleId?.takeIf { id -> bundle.styles.any { it.id == id } }
            ?: preferredStyleId().takeIf { id -> bundle.styles.any { it.id == id } }
            ?: bundle.styles.first().id
        val effectiveLang = resolveLanguage(cleanText, language, bundle)
        val clampedSpeed = speed.coerceIn(0.70f, 1.40f)
        val clampedSteps = (steps ?: effectiveQuality.supertonicSteps).coerceIn(2, 16)

        cancelled = false
        _state.value = State.Running(VoiceGenProgress(0.05f, "loading"))
        keepAlive.begin()
        val startedMs = System.currentTimeMillis()
        try {
            withContext(Dispatchers.Default) {
                // Free the chat LLM for larger Supertonic models to preserve headroom on 6–8 GB phones.
                if (bundle.totalBytes > 150_000_000L) {
                    engineManager.unloadNow()
                }
                val dir = bundleDirFor(bundle)
                val threads = CpuTopology.optimalImageGenThreads().coerceIn(2, 6)

                val (rawSamples, sampleRate) = when (bundle.architecture) {
                    VoiceBundles.Architecture.SUPERTONIC -> runSupertonic(
                        dir = dir,
                        text = cleanText,
                        lang = effectiveLang,
                        styleId = effectiveStyle,
                        speed = clampedSpeed,
                        totalStep = clampedSteps,
                        threads = threads,
                        seed = seed,
                    )
                    VoiceBundles.Architecture.MMS_VITS -> runMmsVits(
                        dir = dir,
                        bundle = bundle,
                        text = cleanText,
                        threads = threads,
                    )
                }

                if (cancelled) throw CancellationException("Voice synthesis cancelled")
                _state.value = State.Running(VoiceGenProgress(0.95f, "mastering"))

                val mastered = AudioMastering.masterVoice(rawSamples, sampleRate)
                val outFile = File(outputDir, "voice_${System.currentTimeMillis()}.wav")
                val durationMs = WavWriter.writePcm16(
                    file = outFile,
                    samples = mastered,
                    sampleRate = sampleRate,
                    channels = 1,
                    normalizePeak = false,
                )
                pruneOldOutputs()

                val elapsedMs = System.currentTimeMillis() - startedMs
                Timber.d(
                    "VoiceGen(%s/%s/%s %dx): %d ms synthesis -> %.2f s audio (%d Hz)",
                    bundle.id,
                    effectiveStyle,
                    effectiveQuality.key,
                    clampedSteps,
                    elapsedMs,
                    durationMs / 1000.0,
                    sampleRate,
                )
                VoiceGenerationResult(
                    file = outFile,
                    durationMs = durationMs,
                    sampleRate = sampleRate,
                    bundle = bundle,
                    voiceStyleId = effectiveStyle,
                    quality = effectiveQuality,
                    elapsedMs = elapsedMs,
                )
            }
        } finally {
            keepAlive.end()
            _state.value = State.Idle
        }
    }

    private fun runSupertonic(
        dir: File,
        text: String,
        lang: String,
        styleId: String,
        speed: Float,
        totalStep: Int,
        threads: Int,
        seed: Long,
    ): Pair<FloatArray, Int> {
        val ttsJson = Json.parseToJsonElement(File(dir, "onnx/tts.json").readText()).jsonObject
        val ae = ttsJson.getValue("ae").jsonObject
        val ttl = ttsJson.getValue("ttl").jsonObject
        val sampleRate = ae.getValue("sample_rate").jsonPrimitive.int
        val baseChunkSize = ae.getValue("base_chunk_size").jsonPrimitive.int
        val chunkCompress = ttl.getValue("chunk_compress_factor").jsonPrimitive.int
        val latentDimBase = ttl.getValue("latent_dim").jsonPrimitive.int

        val processor = SupertonicTextProcessor.fromIndexerJson(
            File(dir, "onnx/unicode_indexer.json").readText()
        )
        val styleJson = Json.parseToJsonElement(File(dir, "voice_styles/$styleId.json").readText()).jsonObject
        val styleTtl = parseStyleTensor(styleJson.getValue("style_ttl").jsonObject)
        val styleDp = parseStyleTensor(styleJson.getValue("style_dp").jsonObject)

        val maxChunkLen = if (lang == "ko" || lang == "ja") 120 else 280
        val chunks = SupertonicTextProcessor.chunkText(text, maxChunkLen)
        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }

        val rng = Random(seed)
        val outChunks = ArrayList<FloatArray>(chunks.size)
        val silenceSamples = (0.25f * sampleRate).toInt()

        opts.use { sessionOpts ->
            env.createSession(File(dir, "onnx/duration_predictor.onnx").absolutePath, sessionOpts).use { dpSession ->
                env.createSession(File(dir, "onnx/text_encoder.onnx").absolutePath, sessionOpts).use { textEncSession ->
                    env.createSession(File(dir, "onnx/vector_estimator.onnx").absolutePath, sessionOpts).use { vecSession ->
                        env.createSession(File(dir, "onnx/vocoder.onnx").absolutePath, sessionOpts).use { vocoderSession ->
                            OnnxTensor.createTensor(env, FloatBuffer.wrap(styleTtl.first), styleTtl.second).use { ttlTensor ->
                                OnnxTensor.createTensor(env, FloatBuffer.wrap(styleDp.first), styleDp.second).use { dpTensor ->
                                    chunks.forEachIndexed { chunkIdx, chunk ->
                                        if (cancelled) throw CancellationException("Voice synthesis cancelled")
                                        val baseFrac = chunkIdx.toFloat() / chunks.size
                                        val chunkSpan = 0.85f / chunks.size
                                        _state.value = State.Running(VoiceGenProgress(0.10f + baseFrac * 0.85f, "encoding"))

                                        val encoded = processor.encode(chunk, lang)
                                        val textIdsShape = longArrayOf(1L, encoded.length.toLong())
                                        val textMaskShape = longArrayOf(1L, 1L, encoded.length.toLong())

                                        OnnxTensor.createTensor(env, LongBuffer.wrap(encoded.textIds), textIdsShape).use { textIdsT ->
                                            OnnxTensor.createTensor(env, FloatBuffer.wrap(encoded.textMask), textMaskShape).use { textMaskT ->
                                                // 1. Duration predictor
                                                val durationSec = dpSession.run(
                                                    mapOf(
                                                        "text_ids" to textIdsT,
                                                        "style_dp" to dpTensor,
                                                        "text_mask" to textMaskT,
                                                    )
                                                ).use { dpRes ->
                                                    val rawDur = extractFirstFloat(dpRes[0].value)
                                                    (rawDur / speed).coerceIn(0.25f, 45.0f)
                                                }

                                                // 2. Text encoder
                                                textEncSession.run(
                                                    mapOf(
                                                        "text_ids" to textIdsT,
                                                        "style_ttl" to ttlTensor,
                                                        "text_mask" to textMaskT,
                                                    )
                                                ).use { encRes ->
                                                    val textEmbT = encRes[0] as OnnxTensor

                                                    // 3. Noisy latent initialization
                                                    val wavLen = (durationSec * sampleRate).toLong().coerceAtLeast(1L)
                                                    val chunkSize = baseChunkSize * chunkCompress
                                                    val latentLen = ((wavLen + chunkSize - 1L) / chunkSize).toInt().coerceAtLeast(1)
                                                    val latentDim = latentDimBase * chunkCompress
                                                    val latentShape = longArrayOf(1L, latentDim.toLong(), latentLen.toLong())
                                                    val latentMaskShape = longArrayOf(1L, 1L, latentLen.toLong())

                                                    var xt = FloatArray(latentDim * latentLen) {
                                                        val u1 = max(1e-10, rng.nextDouble())
                                                        val u2 = rng.nextDouble()
                                                        (sqrt(-2.0 * ln(u1)) * cos(2.0 * Math.PI * u2)).toFloat()
                                                    }
                                                    val latentMask = FloatArray(latentLen) { 1.0f }

                                                    // 4. Flow-matching Euler denoising loop
                                                    OnnxTensor.createTensor(env, FloatBuffer.wrap(latentMask), latentMaskShape).use { latMaskT ->
                                                        OnnxTensor.createTensor(env, floatArrayOf(totalStep.toFloat())).use { totalStepT ->
                                                            for (step in 0 until totalStep) {
                                                                if (cancelled) throw CancellationException("Voice synthesis cancelled")
                                                                val stepFrac = (step + 1).toFloat() / (totalStep + 1)
                                                                _state.value = State.Running(
                                                                    VoiceGenProgress(
                                                                        0.10f + baseFrac * 0.85f + stepFrac * chunkSpan,
                                                                        "synthesizing",
                                                                    )
                                                                )
                                                                OnnxTensor.createTensor(env, floatArrayOf(step.toFloat())).use { curStepT ->
                                                                    OnnxTensor.createTensor(env, FloatBuffer.wrap(xt), latentShape).use { noisyT ->
                                                                        vecSession.run(
                                                                            mapOf(
                                                                                "noisy_latent" to noisyT,
                                                                                "text_emb" to textEmbT,
                                                                                "style_ttl" to ttlTensor,
                                                                                "latent_mask" to latMaskT,
                                                                                "text_mask" to textMaskT,
                                                                                "current_step" to curStepT,
                                                                                "total_step" to totalStepT,
                                                                            )
                                                                        ).use { vecRes ->
                                                                            xt = flattenFloatOutput(vecRes[0].value)
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }

                                                    // 5. Vocoder -> PCM float waveform
                                                    _state.value = State.Running(
                                                        VoiceGenProgress(0.10f + (baseFrac + 0.9f / chunks.size) * 0.85f, "decoding")
                                                    )
                                                    val wavChunk = OnnxTensor.createTensor(env, FloatBuffer.wrap(xt), latentShape).use { finalLatT ->
                                                        vocoderSession.run(mapOf("latent" to finalLatT)).use { vocRes ->
                                                            val raw = flattenFloatOutput(vocRes[0].value)
                                                            val targetLen = wavLen.toInt().coerceIn(1, raw.size)
                                                            if (targetLen == raw.size) raw else raw.copyOf(targetLen)
                                                        }
                                                    }
                                                    outChunks.add(wavChunk)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val merged = AudioMastering.joinChunksWithFade(outChunks, silenceSamples, sampleRate)
        return merged to sampleRate
    }

    private fun runMmsVits(
        dir: File,
        bundle: VoiceBundles.Bundle,
        text: String,
        threads: Int,
    ): Pair<FloatArray, Int> {
        val cfg = Json.parseToJsonElement(File(dir, "config.json").readText()).jsonObject
        val sampleRate = cfg["sampling_rate"]?.jsonPrimitive?.int ?: 16_000
        val tokenizer = MmsVitsTokenizer.fromVocabJson(File(dir, "vocab.json").readText())
        val chunks = SupertonicTextProcessor.chunkText(text, maxLen = 220)

        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        val silenceSamples = (0.22f * sampleRate).toInt()
        val outChunks = ArrayList<FloatArray>(chunks.size)

        opts.use { sessionOpts ->
            env.createSession(File(dir, VoiceBundles.safePath(bundle.vitsModelFile)).absolutePath, sessionOpts).use { session ->
                val inputNames = session.inputNames
                chunks.forEachIndexed { idx, chunk ->
                    if (cancelled) throw CancellationException("Voice synthesis cancelled")
                    _state.value = State.Running(
                        VoiceGenProgress(0.15f + (idx.toFloat() / chunks.size) * 0.75f, "synthesizing")
                    )
                    val ids = tokenizer.encode(chunk)
                    val shape = longArrayOf(1L, ids.size.toLong())
                    val mask = LongArray(ids.size) { 1L }

                    OnnxTensor.createTensor(env, LongBuffer.wrap(ids), shape).use { idsT ->
                        OnnxTensor.createTensor(env, LongBuffer.wrap(mask), shape).use { maskT ->
                            val inputs = LinkedHashMap<String, OnnxTensor>()
                            inputs["input_ids"] = idsT
                            if ("attention_mask" in inputNames) {
                                inputs["attention_mask"] = maskT
                            }
                            session.run(inputs).use { res ->
                                outChunks.add(flattenFloatOutput(res[0].value))
                            }
                        }
                    }
                }
            }
        }

        val merged = AudioMastering.joinChunksWithFade(outChunks, silenceSamples, sampleRate)
        return merged to sampleRate
    }

    private fun parseStyleTensor(obj: JsonObject): Pair<FloatArray, LongArray> {
        val dimsArr = obj.getValue("dims").jsonArray
        val dims = LongArray(dimsArr.size) { dimsArr[it].jsonPrimitive.long }
        val total = dims.fold(1L) { acc, d -> acc * d }.toInt()
        val flat = FloatArray(total)
        var cursor = 0
        fun visit(arr: JsonArray) {
            for (elem in arr) {
                if (elem is JsonArray) visit(elem)
                else flat[cursor++] = elem.jsonPrimitive.float
            }
        }
        visit(obj.getValue("data").jsonArray)
        return flat to dims
    }

    private fun extractFirstFloat(value: Any?): Float = when (value) {
        is FloatArray -> value.firstOrNull() ?: 1.0f
        is Array<*> -> extractFirstFloat(value.firstOrNull())
        is Float -> value
        else -> 1.0f
    }

    private fun flattenFloatOutput(value: Any?): FloatArray {
        return when (value) {
            is FloatArray -> value
            is Array<*> -> {
                val parts = value.map { flattenFloatOutput(it) }
                val total = parts.sumOf { it.size }
                val out = FloatArray(total)
                var pos = 0
                for (p in parts) {
                    System.arraycopy(p, 0, out, pos, p.size)
                    pos += p.size
                }
                out
            }
            else -> FloatArray(0)
        }
    }

    private fun pruneOldOutputs(maxFiles: Int = MAX_SAVED_OUTPUTS) {
        val files = outputDir.listFiles()?.filter { it.isFile && it.name.endsWith(".wav") } ?: return
        if (files.size <= maxFiles) return
        files.sortedByDescending { it.lastModified() }
            .drop(maxFiles)
            .forEach { runCatching { it.delete() } }
    }

    companion object {
        const val DEFAULT_SUPERTONIC_STEPS = 5
        private const val MAX_SAVED_OUTPUTS = 50

        /**
         * Resolves the best synthesis language supported by [bundle] from an explicit
         * override, simple Spanish/English heuristic on [text], or device locale.
         */
        fun resolveLanguage(text: String, explicit: String?, bundle: VoiceBundles.Bundle): String {
            val supported = bundle.languages.toSet()
            explicit?.lowercase()?.takeIf { it in supported }?.let { return it }
            if (supported.size == 1) return bundle.defaultLang

            val lower = text.lowercase()
            val hasSpanishMarkers = lower.any { it in "áéíóúñ¿¡" } ||
                Regex("\\b(hola|que|para|como|gracias|esta|este|una|los|las|con|por|buenos|dias|noche)\\b").containsMatchIn(lower)
            val hasEnglishMarkers = Regex("\\b(the|and|this|that|with|from|hello|welcome|today|your|about)\\b").containsMatchIn(lower)

            if (hasSpanishMarkers && !hasEnglishMarkers && "es" in supported) return "es"
            if (hasEnglishMarkers && !hasSpanishMarkers && "en" in supported) return "en"

            val sysLang = Locale.getDefault().language.lowercase()
            return if (sysLang in supported) sysLang else bundle.defaultLang
        }
    }
}
