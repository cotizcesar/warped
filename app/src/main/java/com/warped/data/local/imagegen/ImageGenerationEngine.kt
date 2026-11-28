package com.warped.data.local.imagegen

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import com.warped.data.local.generation.GenerationKeepAlive
import com.warped.data.local.inference.EngineManager
import com.warped.data.local.inference.LowRamDevice
import com.warped.data.local.inference.ThermalMonitor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import timber.log.Timber
import java.io.File
import java.nio.ByteBuffer
import javax.inject.Inject
import javax.inject.Singleton

/**
 * On-device text-to-image with the LiteRT runtime that LiteRT-LM already
 * ships (no extra native code, no APK growth). Runs portable
 * word-image-litert-v1 bundles (SD-Turbo INT8, 512×512, 1 step) on CPU.
 *
 * Memory policy: image generation and the chat LLM never coexist — the LLM
 * engine is unloaded before generating (it reloads on the next chat send).
 * Hidden entirely on low-RAM phones (see [isDeviceSupported]).
 */
@Singleton
class ImageGenerationEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val engineManager: EngineManager,
    private val keepAlive: GenerationKeepAlive,
    private val thermal: ThermalMonitor,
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

    val bundleDir: File get() = File(context.filesDir, "imagegen/${ImageBundles.SD_TURBO.id}")
    val outputDir: File get() = File(context.filesDir, "imagegen/out").apply { mkdirs() }

    /** 6 GB-class phones and up (reported totalMem ≥ 5.2 GiB), arm64, not low-RAM. */
    fun isDeviceSupported(): Boolean {
        val am = context.getSystemService(ActivityManager::class.java) ?: return false
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val arm64 = Build.SUPPORTED_ABIS.any { it == "arm64-v8a" } ||
            Build.SUPPORTED_ABIS.any { it == "x86_64" } // emulator development
        return arm64 && !LowRamDevice.isLowRam(context) && info.totalMem >= MIN_TOTAL_MEM_BYTES
    }

    fun isInstalled(): Boolean = ImageBundles.isComplete(bundleDir)

    fun cancel() {
        runner?.cancel()
    }

    /** Generates one image and returns the saved PNG. Throws on failure/cancel. */
    suspend fun generate(prompt: String, seed: Long): File = lock.withLock {
        check(isInstalled()) { "Image model not installed" }
        check(thermal.level.value < ThermalMonitor.Level.HOT) { "THERMAL" }
        _state.value = State.Running(null)
        keepAlive.begin()
        try {
            withContext(Dispatchers.Default) {
                // Free the chat model first: the two never fit together on 6–8 GB phones.
                engineManager.unloadNow()
                val manifest = ImageBundleManifest.parse(File(bundleDir, "manifest.json").readText())
                val tokenizers = HashMap<String, ClipBpeTokenizer>()
                val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
                val r = WordImageRunner(
                    manifest,
                    loader = { path -> LiteRtGraph(File(bundleDir, ImageBundles.safePath(path)), threads) },
                    tokenize = { tokPath, text ->
                        tokenizers.getOrPut(tokPath) {
                            val spec = ClipTokenizerSpec.parse(File(bundleDir, ImageBundles.safePath(tokPath)).readText())
                            ClipBpeTokenizer(spec).also { check(it.verifyFixtures()) { "Tokenizer parity failed" } }
                        }.encode(text)
                    },
                    readConstant = { p -> File(bundleDir, ImageBundles.safePath(p)).readBytes() },
                )
                runner = r
                val started = System.nanoTime()
                val chw = r.generate(prompt, seed) { p -> _state.value = State.Running(p) }
                Timber.d("ImageGen: %d ms for %dx%d", (System.nanoTime() - started) / 1_000_000, manifest.width, manifest.height)
                val pixels = WordImageRunner.toArgb(chw, manifest.width, manifest.height)
                val bitmap = Bitmap.createBitmap(pixels, manifest.width, manifest.height, Bitmap.Config.ARGB_8888)
                val file = File(outputDir, "img_${System.currentTimeMillis()}_$seed.png")
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
                file
            }
        } finally {
            runner = null
            keepAlive.end()
            _state.value = State.Idle
        }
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
    }
}
