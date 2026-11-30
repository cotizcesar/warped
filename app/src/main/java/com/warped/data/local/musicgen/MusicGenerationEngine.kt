package com.warped.data.local.musicgen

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
import timber.log.Timber
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Random
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.exp

data class MusicGenProgress(
    val progress: Float,
    val phase: String,
    val step: Int = 0,
    val totalSteps: Int = 0,
)

data class MusicGenerationResult(
    val file: File,
    val durationMs: Long,
    val sampleRate: Int,
    val bundle: MusicBundles.Bundle,
    val prompt: String,
    val seed: Long,
    val elapsedMs: Long,
    val quality: MusicQuality = MusicQuality.DEFAULT,
)

/**
 * On-device neural music generation engine powered by Meta MusicGen Small
 * (`Xenova/musicgen-small`) running on ONNX Runtime Android (32 kHz EnCodec).
 *
 * Pipeline:
 * 1. T5 Unigram tokenizer (`tokenizer.json`) + `bundle.textEncoderFile` (INT8 or FP32)
 * 2. Autoregressive 4-codebook delayed-pattern transformer decoder with
 *    KV-cache + Classifier-Free Guidance + Top-K & Top-P (nucleus) sampling
 * 3. `bundle.encodecFile` (INT8 or lossless FP32 32 kHz EnCodec)
 * 4. [AudioMastering.masterMusic] (DC removal, `-14 dBFS` mastering loudness,
 *    `-0.8 dBFS` soft-knee peak limiter, 20 ms fade-in, 280 ms musical fade-out)
 *    -> 32 kHz PCM-16 WAV via [WavWriter]
 *
 * Memory policy: unloads the chat LLM before generating and closes each ONNX
 * stage immediately after use so peak RAM fits comfortably on 6–8 GB devices.
 */
@Singleton
class MusicGenerationEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val engineManager: EngineManager,
    private val keepAlive: GenerationKeepAlive,
    private val thermal: ThermalMonitor,
    private val advancedPreferences: AdvancedPreferences,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    sealed interface State {
        data object Idle : State
        data class Running(val progress: MusicGenProgress) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val lock = Mutex()
    @Volatile private var cancelled = false

    val outputDir: File get() = File(context.filesDir, "musicgen/out").apply { mkdirs() }

    fun bundleDirFor(bundle: MusicBundles.Bundle): File =
        File(context.filesDir, "musicgen/${bundle.id}")

    fun isBundleInstalled(bundle: MusicBundles.Bundle): Boolean =
        MusicBundles.isComplete(bundle, bundleDirFor(bundle))

    fun installedBundles(): List<MusicBundles.Bundle> =
        MusicBundles.ALL.filter { isBundleInstalled(it) }

    fun isInstalled(): Boolean = MusicBundles.ALL.any { isBundleInstalled(it) }

    suspend fun activeBundle(): MusicBundles.Bundle {
        val preferredId = runCatching { advancedPreferences.activeMusicBundleId.first() }
            .getOrDefault(MusicBundles.MUSICGEN_INT8.id)
        val preferred = MusicBundles.byId(preferredId)
        if (preferred != null && isBundleInstalled(preferred)) return preferred
        return installedBundles().firstOrNull() ?: preferred ?: MusicBundles.MUSICGEN_Q4
    }

    suspend fun preferredQuality(): MusicQuality =
        MusicQuality.fromKey(
            runCatching { advancedPreferences.musicQuality.first() }
                .getOrDefault(MusicQuality.DEFAULT.key),
        )

    fun deleteBundle(bundle: MusicBundles.Bundle): Boolean =
        bundleDirFor(bundle).deleteRecursively()

    fun cancel() {
        cancelled = true
    }

    /**
     * Generates a studio-mastered neural music clip matching [prompt] and saves a 32 kHz WAV file.
     *
     * @param durationSec Target duration in seconds (`2..15`, default `6`).
     * @param quality Quality preset controlling CFG, top-K, top-P nucleus, and temperature.
     * @param guidanceScale Optional explicit CFG override (`1.0f..5.0f`); defaults to [quality].
     * @param temperature Optional explicit sampling temperature override; defaults to [quality].
     * @param topK Optional explicit top-k override; defaults to [quality].
     * @param topP Optional explicit nucleus top-p override (`0.1f..1.0f`); defaults to [quality].
     * @param isTemplatePrompt When true, preserves curated template prompts verbatim.
     */
    suspend fun generate(
        prompt: String,
        durationSec: Int = DEFAULT_DURATION_SEC,
        quality: MusicQuality? = null,
        guidanceScale: Float? = null,
        temperature: Float? = null,
        topK: Int? = null,
        topP: Float? = null,
        isTemplatePrompt: Boolean = false,
        seed: Long = kotlin.random.Random.nextLong(0, Int.MAX_VALUE.toLong()),
        bundleOverride: MusicBundles.Bundle? = null,
    ): MusicGenerationResult = lock.withLock {
        val cleanPrompt = prompt.trim()
        require(cleanPrompt.isNotEmpty()) { "Music prompt cannot be empty" }
        val bundle = bundleOverride ?: activeBundle()
        check(isBundleInstalled(bundle)) { "Music model not installed: ${bundle.displayName}" }
        check(thermal.level.value < ThermalMonitor.Level.HOT) { "THERMAL" }
        check(!engineManager.isApiGenerationActive()) { "LOCAL_API_BUSY" }

        val effectiveQuality = quality ?: preferredQuality()
        val effectiveCfg = (guidanceScale ?: effectiveQuality.guidanceScale).coerceIn(1.0f, 5.0f)
        val effectiveTemp = (temperature ?: effectiveQuality.temperature).coerceIn(0.4f, 1.5f)
        val effectiveTopK = (topK ?: effectiveQuality.topK).coerceIn(20, 500)
        val effectiveTopP = (topP ?: effectiveQuality.topP).coerceIn(0.1f, 1.0f)
        val conditionedPrompt = MusicPromptEnhancer.enhance(cleanPrompt, isTemplatePrompt)

        val clampedSec = durationSec.coerceIn(MIN_DURATION_SEC, MAX_DURATION_SEC)
        val targetFrames = clampedSec * bundle.frameRate
        val numCodebooks = bundle.numCodebooks
        val totalGenSteps = targetFrames + numCodebooks
        val useCfg = effectiveCfg > 1.01f
        val textBatch = if (useCfg) 2 else 1

        cancelled = false
        _state.value = State.Running(MusicGenProgress(0.02f, "loading", 0, totalGenSteps))
        keepAlive.begin()
        val startedMs = System.currentTimeMillis()

        try {
            withContext(Dispatchers.Default) {
                // Free the chat LLM first so MusicGen decoder has ample memory headroom.
                engineManager.unloadNow()
                val dir = bundleDirFor(bundle)
                val threads = CpuTopology.optimalImageGenThreads().coerceIn(2, 6)
                val env = OrtEnvironment.getEnvironment()

                // Stage 1: Tokenize & run T5 text encoder (then immediately close text encoder to free RAM).
                _state.value = State.Running(MusicGenProgress(0.06f, "encoding", 0, totalGenSteps))
                val tokenizer = T5UnigramTokenizer.fromTokenizerJson(File(dir, "tokenizer.json").readText())
                val promptIds = tokenizer.encode(conditionedPrompt)
                val encSeqLen = promptIds.size

                val encoderHiddenData: FloatArray
                val encoderHiddenDim: Int
                OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(threads)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }.use { opts ->
                    val encFile = File(dir, MusicBundles.safePath(bundle.textEncoderFile))
                    env.createSession(encFile.absolutePath, opts).use { encSession ->
                        val mask = LongArray(encSeqLen) { 1L }
                        val shape = longArrayOf(1L, encSeqLen.toLong())
                        OnnxTensor.createTensor(env, LongBuffer.wrap(promptIds), shape).use { idsT ->
                            OnnxTensor.createTensor(env, LongBuffer.wrap(mask), shape).use { maskT ->
                                val inputs = LinkedHashMap<String, OnnxTensor>()
                                inputs["input_ids"] = idsT
                                if ("attention_mask" in encSession.inputNames) {
                                    inputs["attention_mask"] = maskT
                                }
                                encSession.run(inputs).use { res ->
                                    val outT = res[0] as OnnxTensor
                                    val infoShape = outT.info.shape
                                    encoderHiddenDim = infoShape.last().toInt()
                                    val condFlat = FloatArray(encSeqLen * encoderHiddenDim)
                                    outT.floatBuffer.get(condFlat)
                                    encoderHiddenData = if (useCfg) {
                                        // Batch 0 = conditioned prompt hidden states; Batch 1 = all zeros (unconditioned).
                                        FloatArray(2 * condFlat.size).also {
                                            System.arraycopy(condFlat, 0, it, 0, condFlat.size)
                                        }
                                    } else {
                                        condFlat
                                    }
                                }
                            }
                        }
                    }
                }

                if (cancelled) throw CancellationException("Music generation cancelled")

                // Stage 2: Autoregressive 4-codebook delayed-pattern decoding with KV cache.
                val generated = Array(numCodebooks) { LongArray(totalGenSteps + 1) { PAD_TOKEN_ID.toLong() } }
                val rng = Random(seed)

                OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(threads)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }.use { opts ->
                    env.createSession(File(dir, MusicBundles.safePath(bundle.decoderFile)).absolutePath, opts).use { decSession ->
                        val inputNames = decSession.inputNames
                        val hasEncAttnMask = "encoder_attention_mask" in inputNames
                        val hasUseCache = "use_cache_branch" in inputNames
                        val numLayers = detectLayerCount(inputNames)
                        val (numHeads, headDim) = detectKvHeadsAndDim(decSession)

                        Timber.d(
                            "MusicGen(%s): quality=%s layers=%d heads=%d headDim=%d encSeq=%d steps=%d cfg=%.2f topK=%d topP=%.2f temp=%.2f",
                            bundle.id, effectiveQuality.key, numLayers, numHeads, headDim,
                            encSeqLen, totalGenSteps, effectiveCfg, effectiveTopK, effectiveTopP, effectiveTemp,
                        )

                        val encHiddenShape = longArrayOf(textBatch.toLong(), encSeqLen.toLong(), encoderHiddenDim.toLong())
                        val encMaskArr = LongArray(textBatch * encSeqLen) { idx ->
                            if (idx < encSeqLen) 1L else 0L
                        }
                        val encMaskShape = longArrayOf(textBatch.toLong(), encSeqLen.toLong())

                        var prevStepResult: OrtSession.Result? = null
                        val cachedEncoderKv = LinkedHashMap<String, OnnxTensor>()
                        val emptyKvShape = longArrayOf(textBatch.toLong(), numHeads.toLong(), 0L, headDim.toLong())

                        try {
                            OnnxTensor.createTensor(env, FloatBuffer.wrap(encoderHiddenData), encHiddenShape).use { encHiddenT ->
                                OnnxTensor.createTensor(env, LongBuffer.wrap(encMaskArr), encMaskShape).use { encMaskT ->
                                    OnnxTensor.createTensor(env, FloatBuffer.allocate(0), emptyKvShape).use { emptyKvT ->
                                        OnnxTensor.createTensor(env, booleanArrayOf(false)).use { falseFlagT ->
                                            OnnxTensor.createTensor(env, booleanArrayOf(true)).use { trueFlagT ->
                                                for (step in 0 until totalGenSteps) {
                                                    if (cancelled) throw CancellationException("Music generation cancelled")
                                                    val frac = 0.10f + 0.80f * (step.toFloat() / totalGenSteps)
                                                    _state.value = State.Running(
                                                        MusicGenProgress(frac, "composing", step + 1, totalGenSteps)
                                                    )

                                                    // Current input_ids: [textBatch * numCodebooks, 1]
                                                    val curIds = LongArray(textBatch * numCodebooks)
                                                    for (k in 0 until numCodebooks) {
                                                        val tok = generated[k][step]
                                                        curIds[k] = tok
                                                        if (useCfg) curIds[numCodebooks + k] = tok
                                                    }
                                                    val curIdsShape = longArrayOf((textBatch * numCodebooks).toLong(), 1L)

                                                    val stepResult = OnnxTensor.createTensor(env, LongBuffer.wrap(curIds), curIdsShape).use { idsT ->
                                                        val feed = LinkedHashMap<String, OnnxTensor>(numLayers * 4 + 4)
                                                        feed["input_ids"] = idsT
                                                        feed["encoder_hidden_states"] = encHiddenT
                                                        if (hasEncAttnMask) feed["encoder_attention_mask"] = encMaskT
                                                        if (hasUseCache) feed["use_cache_branch"] = if (step == 0) falseFlagT else trueFlagT

                                                        for (layer in 0 until numLayers) {
                                                            val decK = "past_key_values.$layer.decoder.key"
                                                            val decV = "past_key_values.$layer.decoder.value"
                                                            val encK = "past_key_values.$layer.encoder.key"
                                                            val encV = "past_key_values.$layer.encoder.value"
                                                            if (step == 0) {
                                                                if (decK in inputNames) feed[decK] = emptyKvT
                                                                if (decV in inputNames) feed[decV] = emptyKvT
                                                                if (encK in inputNames) feed[encK] = emptyKvT
                                                                if (encV in inputNames) feed[encV] = emptyKvT
                                                            } else {
                                                                val prev = requireNotNull(prevStepResult)
                                                                if (decK in inputNames) {
                                                                    feed[decK] = prev.get("present.$layer.decoder.key").get() as OnnxTensor
                                                                }
                                                                if (decV in inputNames) {
                                                                    feed[decV] = prev.get("present.$layer.decoder.value").get() as OnnxTensor
                                                                }
                                                                if (encK in inputNames) {
                                                                    feed[encK] = cachedEncoderKv.getValue(encK)
                                                                }
                                                                if (encV in inputNames) {
                                                                    feed[encV] = cachedEncoderKv.getValue(encV)
                                                                }
                                                            }
                                                        }
                                                        decSession.run(feed)
                                                    }

                                                    // On step 0, snapshot encoder cross-attention KV tensors so we can close step 0 result safely.
                                                    if (step == 0) {
                                                        for (layer in 0 until numLayers) {
                                                            val encKName = "past_key_values.$layer.encoder.key"
                                                            val encVName = "past_key_values.$layer.encoder.value"
                                                            if (encKName in inputNames) {
                                                                val src = stepResult.get("present.$layer.encoder.key").get() as OnnxTensor
                                                                cachedEncoderKv[encKName] = cloneFloatTensor(env, src)
                                                            }
                                                            if (encVName in inputNames) {
                                                                val src = stepResult.get("present.$layer.encoder.value").get() as OnnxTensor
                                                                cachedEncoderKv[encVName] = cloneFloatTensor(env, src)
                                                            }
                                                        }
                                                    }

                                                    // Read logits: [textBatch * numCodebooks, 1, VOCAB_SIZE]
                                                    val logitsTensor = stepResult.get("logits").get() as OnnxTensor
                                                    val logitsBuf = logitsTensor.floatBuffer
                                                    val vocab = logitsTensor.info.shape.last().toInt()
                                                    val logitsFlat = FloatArray(textBatch * numCodebooks * vocab)
                                                    logitsBuf.get(logitsFlat)

                                                    val nextCol = step + 1
                                                    val combined = FloatArray(vocab)
                                                    for (k in 0 until numCodebooks) {
                                                        // Delay pattern: codebook k stays PAD until column k + 1.
                                                        if (k >= nextCol) {
                                                            generated[k][nextCol] = PAD_TOKEN_ID.toLong()
                                                            continue
                                                        }
                                                        val condOff = k * vocab
                                                        if (useCfg) {
                                                            val uncondOff = (numCodebooks + k) * vocab
                                                            for (v in 0 until vocab) {
                                                                val c = logitsFlat[condOff + v]
                                                                val u = logitsFlat[uncondOff + v]
                                                                combined[v] = u + effectiveCfg * (c - u)
                                                            }
                                                        } else {
                                                            System.arraycopy(logitsFlat, condOff, combined, 0, vocab)
                                                        }
                                                        val sampled = sampleTopKTopP(
                                                            logits = combined,
                                                            topK = effectiveTopK,
                                                            topP = effectiveTopP,
                                                            temperature = effectiveTemp,
                                                            rng = rng,
                                                        )
                                                        generated[k][nextCol] = sampled.toLong()
                                                    }

                                                    prevStepResult?.close()
                                                    prevStepResult = stepResult
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } finally {
                            runCatching { prevStepResult?.close() }
                            cachedEncoderKv.values.forEach { runCatching { it.close() } }
                            cachedEncoderKv.clear()
                        }
                    }
                }

                if (cancelled) throw CancellationException("Music generation cancelled")

                // Stage 3: Remove delay pattern & decode EnCodec tokens -> 32 kHz audio waveform.
                _state.value = State.Running(MusicGenProgress(0.92f, "decoding", totalGenSteps, totalGenSteps))
                val (codesFlat, validFrames) = stripDelayPattern(generated, numCodebooks, PAD_TOKEN_ID.toLong())
                require(validFrames > 0) { "MusicGen produced zero valid audio frames" }

                val audioSamples: FloatArray
                OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(threads)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }.use { opts ->
                    val codecFile = File(dir, MusicBundles.safePath(bundle.encodecFile))
                    env.createSession(codecFile.absolutePath, opts).use { codecSession ->
                        val shape = longArrayOf(1L, 1L, numCodebooks.toLong(), validFrames.toLong())
                        OnnxTensor.createTensor(env, LongBuffer.wrap(codesFlat), shape).use { codesT ->
                            val inputName = codecSession.inputNames.firstOrNull() ?: "audio_codes"
                            codecSession.run(mapOf(inputName to codesT)).use { res ->
                                val outT = res[0] as OnnxTensor
                                val fb = outT.floatBuffer
                                audioSamples = FloatArray(fb.remaining()).also { fb.get(it) }
                            }
                        }
                    }
                }

                // Stage 4: Studio mastering (DC removal, -14 dBFS target loudness, soft-knee
                // peak limiting at -0.8 dBFS, smooth fade-in and musical 280 ms fade-out).
                val mastered = AudioMastering.masterMusic(audioSamples, bundle.sampleRate)

                val outFile = File(outputDir, "music_${System.currentTimeMillis()}_$seed.wav")
                val durationMs = WavWriter.writePcm16(
                    file = outFile,
                    samples = mastered,
                    sampleRate = bundle.sampleRate,
                    channels = 1,
                    normalizePeak = false,
                )
                pruneOldOutputs()

                val elapsedMs = System.currentTimeMillis() - startedMs
                Timber.d(
                    "MusicGen(%s): %d ms -> %.2f s audio (%d Hz, %d frames, quality=%s)",
                    bundle.id, elapsedMs, durationMs / 1000.0, bundle.sampleRate, validFrames, effectiveQuality.key,
                )
                MusicGenerationResult(
                    file = outFile,
                    durationMs = durationMs,
                    sampleRate = bundle.sampleRate,
                    bundle = bundle,
                    prompt = cleanPrompt,
                    seed = seed,
                    elapsedMs = elapsedMs,
                    quality = effectiveQuality,
                )
            }
        } finally {
            keepAlive.end()
            _state.value = State.Idle
        }
    }

    private fun cloneFloatTensor(env: OrtEnvironment, src: OnnxTensor): OnnxTensor {
        val shape = src.info.shape
        val fb = src.floatBuffer
        val copy = FloatArray(fb.remaining()).also { fb.get(it) }
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(copy), shape)
    }

    private fun detectLayerCount(inputNames: Set<String>): Int {
        var maxLayer = -1
        for (name in inputNames) {
            if (name.startsWith("past_key_values.")) {
                val idx = name.removePrefix("past_key_values.").substringBefore('.').toIntOrNull()
                if (idx != null && idx > maxLayer) maxLayer = idx
            }
        }
        return if (maxLayer >= 0) maxLayer + 1 else 24
    }

    private fun detectKvHeadsAndDim(session: OrtSession): Pair<Int, Int> {
        val info = session.inputInfo["past_key_values.0.decoder.key"]?.info as? ai.onnxruntime.TensorInfo
        val shape = info?.shape
        if (shape != null && shape.size == 4) {
            val heads = shape[1].toInt().takeIf { it > 0 } ?: 16
            val dim = shape[3].toInt().takeIf { it > 0 } ?: 64
            return heads to dim
        }
        return 16 to 64
    }

    private fun pruneOldOutputs(maxFiles: Int = MAX_SAVED_OUTPUTS) {
        val files = outputDir.listFiles()?.filter { it.isFile && it.name.endsWith(".wav") } ?: return
        if (files.size <= maxFiles) return
        files.sortedByDescending { it.lastModified() }
            .drop(maxFiles)
            .forEach { runCatching { it.delete() } }
    }

    companion object {
        const val PAD_TOKEN_ID = 2048
        const val CODEBOOK_VOCAB = 2048
        const val DEFAULT_DURATION_SEC = 6
        const val MIN_DURATION_SEC = 2
        const val MAX_DURATION_SEC = 15
        const val DEFAULT_GUIDANCE_SCALE = 3.5f
        const val DEFAULT_TOP_K = 250
        const val DEFAULT_TOP_P = 0.90f
        private const val MAX_SAVED_OUTPUTS = 40

        /**
         * Strips the MusicGen delay pattern from `[numCodebooks][seqLen]` into a
         * contiguous `[numCodebooks, validFrames]` flat LongArray ready for EnCodec.
         */
        fun stripDelayPattern(
            generated: Array<LongArray>,
            numCodebooks: Int = 4,
            padTokenId: Long = PAD_TOKEN_ID.toLong(),
        ): Pair<LongArray, Int> {
            val seqLen = generated.firstOrNull()?.size ?: return LongArray(0) to 0
            val validFrames = (seqLen - numCodebooks - 1).coerceAtLeast(0)
            if (validFrames == 0) return LongArray(0) to 0
            val out = LongArray(numCodebooks * validFrames)
            for (k in 0 until numCodebooks) {
                val base = k * validFrames
                for (f in 0 until validFrames) {
                    val col = f + k + 1
                    val raw = generated[k][col]
                    out[base + f] = if (raw == padTokenId || raw !in 0L until CODEBOOK_VOCAB.toLong()) 0L else raw
                }
            }
            return out to validFrames
        }

        /** Top-k temperature sampling over [logits], restricted to valid codebook IDs `0..2047`. */
        fun sampleTopK(
            logits: FloatArray,
            topK: Int,
            temperature: Float,
            rng: Random,
        ): Int = sampleTopKTopP(
            logits = logits,
            topK = topK,
            topP = 1.0f,
            temperature = temperature,
            rng = rng,
        )

        /**
         * Combined Top-K + Top-P (nucleus) temperature sampling restricted to valid
         * EnCodec codebook IDs `0..2047`. Truncating low-probability tail tokens
         * prevents EnCodec clicks and discordant bursts while preserving musical variety.
         */
        fun sampleTopKTopP(
            logits: FloatArray,
            topK: Int,
            topP: Float,
            temperature: Float,
            rng: Random,
        ): Int {
            val limit = minOf(logits.size, CODEBOOK_VOCAB)
            val k = topK.coerceIn(1, limit)
            val nucleus = topP.coerceIn(0.05f, 1.0f).toDouble()
            val invTemp = 1.0f / temperature.coerceAtLeast(0.05f)

            val topIdx = IntArray(k)
            val topVal = FloatArray(k) { Float.NEGATIVE_INFINITY }
            var minPos = 0
            var minVal = Float.NEGATIVE_INFINITY

            for (i in 0 until limit) {
                val v = logits[i]
                if (!v.isFinite()) continue
                if (v > minVal) {
                    topIdx[minPos] = i
                    topVal[minPos] = v
                    minPos = 0
                    minVal = topVal[0]
                    for (j in 1 until k) {
                        if (topVal[j] < minVal) {
                            minVal = topVal[j]
                            minPos = j
                        }
                    }
                }
            }

            // Sort the k candidates descending by logit so nucleus truncation keeps the highest-mass tokens.
            for (i in 1 until k) {
                val keyV = topVal[i]
                val keyI = topIdx[i]
                var j = i - 1
                while (j >= 0 && topVal[j] < keyV) {
                    topVal[j + 1] = topVal[j]
                    topIdx[j + 1] = topIdx[j]
                    j--
                }
                topVal[j + 1] = keyV
                topIdx[j + 1] = keyI
            }

            val maxLogit = topVal[0]
            if (!maxLogit.isFinite()) return 0

            val probs = DoubleArray(k)
            var totalMass = 0.0
            for (j in 0 until k) {
                if (topVal[j].isFinite()) {
                    val p = exp(((topVal[j] - maxLogit) * invTemp).toDouble())
                    probs[j] = p
                    totalMass += p
                }
            }
            if (totalMass <= 0.0) return topIdx[0]

            // Retain the smallest prefix covering at least `nucleus` of probability mass.
            val targetMass = totalMass * nucleus
            var keptCount = 0
            var keptMass = 0.0
            for (j in 0 until k) {
                if (probs[j] <= 0.0) break
                keptMass += probs[j]
                keptCount++
                if (keptMass >= targetMass) break
            }
            if (keptCount <= 1) return topIdx[0]

            val r = rng.nextDouble() * keptMass
            var acc = 0.0
            for (j in 0 until keptCount) {
                acc += probs[j]
                if (acc >= r) return topIdx[j]
            }
            return topIdx[keptCount - 1]
        }
    }
}
