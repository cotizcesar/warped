package com.warped.data.local.imagegen

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import androidx.core.graphics.scale
import com.warped.data.local.generation.GenerationKeepAlive
import com.warped.data.local.inference.CpuTopology
import com.warped.data.local.inference.EngineManager
import com.warped.data.local.inference.LowRamDevice
import com.warped.data.local.inference.ThermalMonitor
import com.warped.data.local.preferences.AdvancedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import timber.log.Timber
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Unified on-device text-to-image / image-to-image engine supporting BOTH:
 * - **LiteRT** portable `word-image-litert-v1` bundles (`SD-Turbo INT8`)
 * - **GGML (`stable-diffusion.cpp`)** single-file quantized GGUF checkpoints
 *   (`SDXS-512 Tiny`, `DreamShaper 8 LCM`, `Anything V5 Anime`, `Realistic Vision V6`)
 *
 * Memory policy: image generation and the chat LLM never coexist — the LLM
 * engine is unloaded before generating (it reloads on the next chat send).
 */
@Singleton
class ImageGenerationEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val engineManager: EngineManager,
    private val keepAlive: GenerationKeepAlive,
    private val thermal: ThermalMonitor,
    private val advancedPreferences: AdvancedPreferences,
) {
    /**
     * Outlives any screen: an image started in a chat finishes and is saved
     * even if the user backs out (Stop still cancels it via [cancel]).
     */
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    sealed interface State {
        data object Idle : State
        data class Running(val progress: ImageGenProgress?) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val lock = Mutex()
    @Volatile private var runner: WordImageRunner? = null
    @Volatile private var activeEngineKind: ImageBundles.Engine? = null
    private val tokenizerCache = ConcurrentHashMap<String, ClipBpeTokenizer>()

    /** Default LiteRT bundle directory (kept for backward compatibility). */
    val bundleDir: File get() = bundleDirFor(ImageBundles.SD_TURBO)
    val outputDir: File get() = File(context.filesDir, "imagegen/out").apply { mkdirs() }

    fun bundleDirFor(bundle: ImageBundles.Bundle): File =
        File(context.filesDir, "imagegen/${bundle.id}")

    /** 6 GB-class phones and up (reported totalMem ≥ 5.2 GiB), arm64, not low-RAM. */
    fun isDeviceSupported(): Boolean {
        val am = context.getSystemService(ActivityManager::class.java) ?: return false
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val arm64 = Build.SUPPORTED_ABIS.any { it == "arm64-v8a" } ||
            Build.SUPPORTED_ABIS.any { it == "x86_64" } // emulator development
        return arm64 && !LowRamDevice.isLowRam(context) && info.totalMem >= MIN_TOTAL_MEM_BYTES
    }

    fun isBundleInstalled(bundle: ImageBundles.Bundle): Boolean =
        ImageBundles.isComplete(bundle, bundleDirFor(bundle))

    fun installedBundles(): List<ImageBundles.Bundle> =
        ImageBundles.ALL.filter { isBundleInstalled(it) }

    /** True if AT LEAST ONE image model is installed on disk. */
    fun isInstalled(): Boolean = ImageBundles.ALL.any { isBundleInstalled(it) }

    /** Returns the user's preferred active bundle if installed, else the first installed bundle. */
    suspend fun activeBundle(): ImageBundles.Bundle {
        val preferredId = runCatching { advancedPreferences.activeImageBundleId.first() }
            .getOrDefault(ImageBundles.SD_TURBO.id)
        val preferred = ImageBundles.byId(preferredId)
        if (preferred != null && isBundleInstalled(preferred)) return preferred
        return installedBundles().firstOrNull() ?: preferred ?: ImageBundles.SD_TURBO
    }

    fun deleteBundle(bundle: ImageBundles.Bundle): Boolean {
        val dir = bundleDirFor(bundle)
        tokenizerCache.keys.filter { it.startsWith(dir.absolutePath) }.forEach { tokenizerCache.remove(it) }
        return dir.deleteRecursively()
    }

    fun cancel() {
        runner?.cancel()
        if (activeEngineKind == ImageBundles.Engine.GGML) {
            StableDiffusionNative.cancel()
        }
    }

    suspend fun preferredQuality(): ImageQuality =
        runCatching { advancedPreferences.imageQuality.first() }.getOrDefault(ImageQuality.DEFAULT)

    suspend fun preferredAspectRatio(): ImageAspectRatio =
        runCatching { advancedPreferences.imageAspectRatio.first() }.getOrDefault(ImageAspectRatio.DEFAULT)

    /**
     * Generates one image with the active (or specified) image bundle and returns
     * the saved PNG. Supports both LiteRT and GGML (`stable-diffusion.cpp`) engines.
     */
    suspend fun generate(
        prompt: String,
        seed: Long,
        source: Bitmap? = null,
        strength: Float = 0.8f,
        quality: ImageQuality? = null,
        isTemplatePrompt: Boolean = false,
        bundleOverride: ImageBundles.Bundle? = null,
        aspectRatio: ImageAspectRatio? = null,
        onBeforeUnload: (() -> Unit)? = null,
    ): File = lock.withLock {
        check(!PromptSafety.isBlocked(prompt)) { "UNSAFE_PROMPT" }
        val bundle = bundleOverride ?: activeBundle()
        check(isBundleInstalled(bundle)) { "Image model not installed" }
        check(thermal.level.value < ThermalMonitor.Level.HOT) { "THERMAL" }
        check(!engineManager.isApiGenerationActive()) { "LOCAL_API_BUSY" }
        val effectiveQuality = quality ?: preferredQuality()
        val effectiveRatio = if (bundle.supportsAspectRatio) {
            aspectRatio ?: preferredAspectRatio()
        } else {
            ImageAspectRatio.SQUARE
        }
        val effectivePrompt = ImagePromptEnhancer.enhance(
            prompt = prompt,
            isTemplate = isTemplatePrompt,
            isImg2Img = source != null,
            styleFamily = bundle.styleFamily,
        )
        _state.value = State.Running(null)
        activeEngineKind = bundle.engine
        keepAlive.begin()
        try {
            withContext(Dispatchers.Default) {
                // Free the chat model first: the two never fit together on 6–8 GB phones.
                onBeforeUnload?.invoke()
                engineManager.unloadNow()
                val threads = CpuTopology.optimalImageGenThreads()
                val started = System.nanoTime()

                val bitmap = when (bundle.engine) {
                    ImageBundles.Engine.LITERT -> generateLiteRt(
                        bundle = bundle,
                        prompt = effectivePrompt,
                        seed = seed,
                        source = source,
                        strength = strength,
                        quality = effectiveQuality,
                        threads = threads,
                        startedNanos = started,
                    )
                    ImageBundles.Engine.GGML -> generateGgml(
                        bundle = bundle,
                        prompt = effectivePrompt,
                        seed = seed,
                        source = source,
                        strength = strength,
                        quality = effectiveQuality,
                        aspectRatio = effectiveRatio,
                        threads = threads,
                        startedNanos = started,
                    )
                }

                val file = File(outputDir, "img_${System.currentTimeMillis()}_$seed.png")
                try {
                    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } catch (e: Exception) {
                    runCatching { file.delete() }
                    throw e
                } finally {
                    bitmap.recycle()
                }
                pruneOldOutputs()
                file
            }
        } finally {
            runner = null
            activeEngineKind = null
            keepAlive.end()
            _state.value = State.Idle
        }
    }

    private fun generateLiteRt(
        bundle: ImageBundles.Bundle,
        prompt: String,
        seed: Long,
        source: Bitmap?,
        strength: Float,
        quality: ImageQuality,
        threads: Int,
        startedNanos: Long,
    ): Bitmap {
        val dir = bundleDirFor(bundle)
        val manifest = ImageBundleManifest.parse(File(dir, "manifest.json").readText())
        val r = WordImageRunner(
            manifest,
            loader = { path -> LiteRtGraph(File(dir, ImageBundles.safePath(path)), threads) },
            tokenize = { tokPath, text ->
                val cacheKey = "${dir.absolutePath}/$tokPath"
                tokenizerCache.getOrPut(cacheKey) {
                    val spec = ClipTokenizerSpec.parse(File(dir, ImageBundles.safePath(tokPath)).readText())
                    ClipBpeTokenizer(spec).also { check(it.verifyFixtures()) { "Tokenizer parity failed" } }
                }.encode(text)
            },
            readConstant = { p -> File(dir, ImageBundles.safePath(p)).readBytes() },
        )
        runner = r
        val img2img = source?.let { Img2Img(encodePhoto(it, threads), strength) }
        val rawChw = r.generate(
            prompt = prompt,
            seed = seed,
            img2img = img2img,
            steps = quality.steps,
        ) { p -> _state.value = State.Running(p) }
        val chw = if (quality.enhanceOutput) {
            ImagePostProcessor.enhance(rawChw, manifest.width, manifest.height)
        } else {
            rawChw
        }
        Timber.d(
            "ImageGen(LiteRT/%s): %d ms for %dx%d (%d steps, %d threads, enhanced=%b)",
            bundle.id,
            (System.nanoTime() - startedNanos) / 1_000_000,
            manifest.width,
            manifest.height,
            quality.steps,
            threads,
            quality.enhanceOutput,
        )
        val pixels = WordImageRunner.toArgb(chw, manifest.width, manifest.height)
        return Bitmap.createBitmap(pixels, manifest.width, manifest.height, Bitmap.Config.ARGB_8888)
    }

    private fun generateGgml(
        bundle: ImageBundles.Bundle,
        prompt: String,
        seed: Long,
        source: Bitmap?,
        strength: Float,
        quality: ImageQuality,
        aspectRatio: ImageAspectRatio,
        threads: Int,
        startedNanos: Long,
    ): Bitmap {
        val dir = bundleDirFor(bundle)
        val modelFile = requireNotNull(ImageBundles.ggufFileIn(bundle, dir)) { "Missing GGUF path" }
        val steps = stepsForGgml(bundle, quality)
        val width = if (bundle.supportsAspectRatio) aspectRatio.width else bundle.resolution
        val height = if (bundle.supportsAspectRatio) aspectRatio.height else bundle.resolution
        _state.value = State.Running(ImageGenProgress(0, steps + 2, "encode", 0))
        val bitmap = StableDiffusionNative.generateBitmap(
            modelFile = modelFile,
            prompt = prompt,
            negativePrompt = bundle.negativePrompt,
            width = width,
            height = height,
            steps = steps,
            cfgScale = bundle.defaultCfg,
            sampleMethod = bundle.sampleMethod,
            sampleScheduler = bundle.sampleScheduler,
            clipSkip = bundle.clipSkip,
            seed = seed,
            threads = threads,
            initBitmap = source,
            strength = strength,
            enhanceOutput = bundle.applyPostProcess && quality.enhanceOutput,
            onProgress = { step, total ->
                val phase = if (step >= total) "decode" else "denoise"
                _state.value = State.Running(ImageGenProgress(step, total + 1, phase, step))
            },
        ) ?: throw java.util.concurrent.CancellationException("GGML image generation cancelled or failed")
        Timber.d(
            "ImageGen(GGML/%s): %d ms for %dx%d (%d steps, %s/%s, cfg=%.1f, clipSkip=%d, %d threads)",
            bundle.id,
            (System.nanoTime() - startedNanos) / 1_000_000,
            width,
            height,
            steps,
            bundle.sampleMethod,
            bundle.sampleScheduler,
            bundle.defaultCfg,
            bundle.clipSkip,
            threads,
        )
        return bitmap
    }

    private fun pruneOldOutputs(maxFiles: Int = MAX_SAVED_OUTPUTS) {
        val files = outputDir.listFiles()?.filter { it.isFile && it.name.endsWith(".png") } ?: return
        if (files.size <= maxFiles) return
        files.sortedByDescending { it.lastModified() }
            .drop(maxFiles)
            .forEach { runCatching { it.delete() } }
    }

    /**
     * Photo → SD latents ([1,4,64,64]) with TAESD's encoder (MIT, 4.9 MB,
     * shipped in assets; converted with litert-torch, max |Δ| vs PyTorch
     * 1e-5). Center-crops to a square and scales to 512 like the reference.
     */
    private fun encodePhoto(photo: Bitmap, threads: Int): FloatArray {
        val size = 512
        val side = minOf(photo.width, photo.height)
        val square = Bitmap.createBitmap(photo, (photo.width - side) / 2, (photo.height - side) / 2, side, side)
        var scaled: Bitmap? = null
        val px = try {
            scaled = square.scale(size, size)
            IntArray(size * size).also { scaled.getPixels(it, 0, size, 0, 0, size, size) }
        } finally {
            if (scaled != null && scaled !== square) scaled.recycle()
            if (square !== photo) square.recycle()
        }
        val plane = size * size
        val input = ByteBuffer.allocateDirect(3 * plane * 4).order(java.nio.ByteOrder.nativeOrder())
        val fb = input.asFloatBuffer()
        for (i in 0 until plane) {
            val c = px[i]
            fb.put(i, ((c shr 16) and 0xFF) / 255f)
            fb.put(plane + i, ((c shr 8) and 0xFF) / 255f)
            fb.put(2 * plane + i, (c and 0xFF) / 255f)
        }
        val output = ByteBuffer.allocateDirect(4 * 64 * 64 * 4).order(java.nio.ByteOrder.nativeOrder())
        LiteRtGraph(encoderFile(), threads).use { it.run("serving_default", mapOf("args_0" to input), mapOf("output_0" to output)) }
        output.rewind()
        return FloatArray(4 * 64 * 64).also { output.asFloatBuffer().get(it) }
    }

    /** Copies the encoder out of the APK once (Interpreter needs a file or mapped buffer). */
    private fun encoderFile(): File {
        val f = File(context.filesDir, "imagegen/taesd_encoder_v1.tflite")
        if (!f.exists() || f.length() == 0L) {
            f.parentFile?.mkdirs()
            val tmp = File(f.path + ".tmp")
            context.assets.open("imagegen/taesd_encoder.tflite").use { input -> tmp.outputStream().use { input.copyTo(it) } }
            check(tmp.renameTo(f)) { "encoder copy failed" }
        }
        return f
    }

    /** One LiteRT CPU graph, memory-mapped from disk. */
    private class LiteRtGraph(file: File, threads: Int) : GraphRunner {
        private val interpreter = Interpreter(
            file,
            Interpreter.Options().setNumThreads(threads).setUseXNNPACK(true).setCancellable(true)
        )

        override fun run(signature: String, inputs: Map<String, ByteBuffer>, outputs: Map<String, ByteBuffer>) {
            @Suppress("UNCHECKED_CAST")
            interpreter.runSignature(inputs as Map<String, Any>, outputs as Map<String, Any>, signature)
        }

        override fun cancel() {
            runCatching { interpreter.setCancelled(true) }
        }

        override fun close() = interpreter.close()
    }

    companion object {
        /** "6 GB" phones report ~5.3–5.6 GiB. */
        const val MIN_TOTAL_MEM_BYTES = 5_583_457_485L // 5.2 GiB
        private const val MAX_SAVED_OUTPUTS = 50

        /** Returns the exact calibrated step count for [bundle] under [quality]. */
        fun stepsForGgml(bundle: ImageBundles.Bundle, quality: ImageQuality): Int = when (quality) {
            ImageQuality.FAST -> bundle.fastSteps.coerceAtLeast(1)
            ImageQuality.BALANCED -> bundle.balancedSteps.coerceAtLeast(1)
            ImageQuality.HIGH -> bundle.highSteps.coerceAtLeast(1)
        }
    }
}
