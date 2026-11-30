package com.warped.data.local.imagegen

import android.graphics.Bitmap
import androidx.core.graphics.scale
import timber.log.Timber
import java.io.File

/**
 * JNI bridge to `libwarped_sd.so` (stable-diffusion.cpp compiled against our
 * shared GGML CPU backend with 16 KB ELF page alignment).
 *
 * Safe to reference in JVM unit tests: [isAvailable] returns false without
 * throwing when the native `.so` is absent.
 */
object StableDiffusionNative {

    interface ProgressCallback {
        fun onProgress(step: Int, steps: Int)
    }

    @Volatile
    private var loadAttempted = false

    @Volatile
    private var loaded = false

    fun isAvailable(): Boolean {
        if (!loadAttempted) {
            synchronized(this) {
                if (!loadAttempted) {
                    loadAttempted = true
                    loaded = try {
                        System.loadLibrary("warped_sd")
                        nativeInit()
                        true
                    } catch (t: Throwable) {
                        Timber.w(t, "StableDiffusionNative: libwarped_sd unavailable")
                        false
                    }
                }
            }
        }
        return loaded
    }

    fun cancel() {
        if (loaded) {
            runCatching { nativeCancel() }
        }
    }

    /**
     * Runs text-to-image or image-to-image on a single-file GGUF checkpoint and
     * returns an ARGB_8888 [Bitmap], or null if cancelled / failed.
     */
    fun generateBitmap(
        modelFile: File,
        prompt: String,
        negativePrompt: String,
        width: Int,
        height: Int,
        steps: Int,
        cfgScale: Float,
        sampleMethod: String,
        sampleScheduler: String = "auto",
        clipSkip: Int = 0,
        seed: Long,
        threads: Int,
        initBitmap: Bitmap? = null,
        strength: Float = 0.78f,
        enhanceOutput: Boolean = false,
        onProgress: ((step: Int, steps: Int) -> Unit)? = null,
    ): Bitmap? {
        check(isAvailable()) { "Native stable-diffusion.cpp library not loaded" }
        val initRgb = initBitmap?.let { bitmapToRgbBytes(it, width, height) }
        val callback = onProgress?.let { cb ->
            object : ProgressCallback {
                override fun onProgress(step: Int, steps: Int) {
                    cb(step, steps)
                }
            }
        }
        val rgb = nativeGenerateImage(
            modelPath = modelFile.absolutePath,
            prompt = prompt,
            negativePrompt = negativePrompt,
            width = width,
            height = height,
            steps = steps,
            cfgScale = cfgScale,
            sampleMethod = sampleMethod,
            sampleScheduler = sampleScheduler,
            clipSkip = clipSkip,
            seed = seed,
            nThreads = threads,
            initRgb = initRgb,
            strength = strength,
            progressCallback = callback,
        ) ?: return null

        val expectedBytes = width * height * 3
        if (rgb.size < expectedBytes) {
            Timber.e("StableDiffusionNative: short RGB buffer %d < %d", rgb.size, expectedBytes)
            return null
        }
        val pixels = if (enhanceOutput) {
            val chw = rgbBytesToChw(rgb, width, height)
            val enhanced = ImagePostProcessor.enhance(chw, width, height)
            WordImageRunner.toArgb(enhanced, width, height)
        } else {
            rgbBytesToArgb(rgb, width, height)
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    /** Converts interleaved RGB uint8 [W*H*3] into ARGB_8888 ints. */
    fun rgbBytesToArgb(rgb: ByteArray, width: Int, height: Int): IntArray {
        val count = width * height
        require(rgb.size >= count * 3) { "RGB buffer too small: ${rgb.size} < ${count * 3}" }
        return IntArray(count) { i ->
            val o = i * 3
            val r = rgb[o].toInt() and 0xFF
            val g = rgb[o + 1].toInt() and 0xFF
            val b = rgb[o + 2].toInt() and 0xFF
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    /** Converts interleaved RGB uint8 [W*H*3] into CHW float `[0, 1]` for [ImagePostProcessor]. */
    fun rgbBytesToChw(rgb: ByteArray, width: Int, height: Int): FloatArray {
        val plane = width * height
        require(rgb.size >= plane * 3) { "RGB buffer too small: ${rgb.size} < ${plane * 3}" }
        val chw = FloatArray(plane * 3)
        for (i in 0 until plane) {
            val o = i * 3
            chw[i] = (rgb[o].toInt() and 0xFF) / 255f
            chw[plane + i] = (rgb[o + 1].toInt() and 0xFF) / 255f
            chw[2 * plane + i] = (rgb[o + 2].toInt() and 0xFF) / 255f
        }
        return chw
    }

    private fun bitmapToRgbBytes(bitmap: Bitmap, width: Int, height: Int): ByteArray {
        val targetRatio = width.toFloat() / height.toFloat()
        val srcRatio = bitmap.width.toFloat() / bitmap.height.toFloat()
        val cropW: Int
        val cropH: Int
        if (srcRatio > targetRatio) {
            cropH = bitmap.height
            cropW = (bitmap.height * targetRatio).toInt().coerceIn(1, bitmap.width)
        } else {
            cropW = bitmap.width
            cropH = (bitmap.width / targetRatio).toInt().coerceIn(1, bitmap.height)
        }
        val cropped = Bitmap.createBitmap(
            bitmap,
            (bitmap.width - cropW) / 2,
            (bitmap.height - cropH) / 2,
            cropW,
            cropH,
        )
        var scaled: Bitmap? = null
        val pixels = try {
            scaled = cropped.scale(width, height)
            IntArray(width * height).also { scaled.getPixels(it, 0, width, 0, 0, width, height) }
        } finally {
            if (scaled != null && scaled !== cropped) scaled.recycle()
            if (cropped !== bitmap) cropped.recycle()
        }
        val out = ByteArray(width * height * 3)
        for (i in pixels.indices) {
            val c = pixels[i]
            val o = i * 3
            out[o] = ((c shr 16) and 0xFF).toByte()
            out[o + 1] = ((c shr 8) and 0xFF).toByte()
            out[o + 2] = (c and 0xFF).toByte()
        }
        return out
    }

    private external fun nativeInit()
    private external fun nativeCancel()
    private external fun nativeGenerateImage(
        modelPath: String,
        prompt: String,
        negativePrompt: String,
        width: Int,
        height: Int,
        steps: Int,
        cfgScale: Float,
        sampleMethod: String,
        sampleScheduler: String,
        clipSkip: Int,
        seed: Long,
        nThreads: Int,
        initRgb: ByteArray?,
        strength: Float,
        progressCallback: ProgressCallback?,
    ): ByteArray?
}
