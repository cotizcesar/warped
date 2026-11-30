package com.warped.util

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream

/**
 * Shrinks a picked image before it is base64-encoded, persisted in Room and
 * handed to the model. Uses API 28+ [ImageDecoder] first so camera EXIF
 * orientation and WebP/HEIC/HEIF photos decode right-side-up automatically,
 * falling back to [BitmapFactory] when needed.
 */
object ImageDownscaler {
    const val MAX_EDGE_PX = 1024
    private const val JPEG_QUALITY = 85

    /** Returns JPEG bytes with the long edge ≤ [maxEdge], or null if undecodable. */
    fun downscaleToJpeg(resolver: ContentResolver, uri: Uri, maxEdge: Int = MAX_EDGE_PX): ByteArray? {
        val decoded = decodeWithImageDecoder(resolver, uri, maxEdge)
            ?: decodeWithBitmapFactory(resolver, uri, maxEdge)
            ?: return null

        val longEdge = maxOf(decoded.width, decoded.height)
        val scaled = if (longEdge > maxEdge) {
            val ratio = maxEdge.toFloat() / longEdge
            decoded.scale(
                (decoded.width * ratio).toInt().coerceAtLeast(1),
                (decoded.height * ratio).toInt().coerceAtLeast(1),
                filter = true,
            ).also { if (it !== decoded) decoded.recycle() }
        } else decoded

        return try {
            ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                out.toByteArray()
            }
        } finally {
            scaled.recycle()
        }
    }

    private fun decodeWithImageDecoder(
        resolver: ContentResolver,
        uri: Uri,
        maxEdge: Int,
    ): Bitmap? = runCatching {
        val source = ImageDecoder.createSource(resolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            if (w > 0 && h > 0) {
                val longEdge = maxOf(w, h)
                if (longEdge > maxEdge) {
                    val ratio = maxEdge.toFloat() / longEdge
                    decoder.setTargetSize(
                        (w * ratio).toInt().coerceAtLeast(1),
                        (h * ratio).toInt().coerceAtLeast(1),
                    )
                }
            }
        }
    }.getOrNull()

    private fun decodeWithBitmapFactory(
        resolver: ContentResolver,
        uri: Uri,
        maxEdge: Int,
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxEdge)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    /** Largest power-of-two sample size keeping the long edge ≥ [maxEdge]. Pure. */
    internal fun sampleSizeFor(width: Int, height: Int, maxEdge: Int): Int {
        var sample = 1
        val longEdge = maxOf(width, height)
        while (longEdge / (sample * 2) >= maxEdge) sample *= 2
        return sample
    }
}
