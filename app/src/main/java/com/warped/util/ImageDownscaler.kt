package com.warped.util

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream

/**
 * Shrinks a picked image before it is base64-encoded, persisted in Room and
 * handed to the model. A raw 12 MP camera JPEG (4–8 MB) became 11–21 MB of
 * UTF-16 heap, overflowed SQLite's 2 MB cursor window on reload, and was
 * decoded again at full size for the engine — fatal on 2 GB phones. Vision
 * encoders downsample to well under 1024 px anyway, so nothing is lost.
 */
object ImageDownscaler {
    const val MAX_EDGE_PX = 1024
    private const val JPEG_QUALITY = 85

    /** Returns JPEG bytes with the long edge ≤ [maxEdge], or null if undecodable. */
    fun downscaleToJpeg(resolver: ContentResolver, uri: Uri, maxEdge: Int = MAX_EDGE_PX): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxEdge)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val sampled = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: return null

        val longEdge = maxOf(sampled.width, sampled.height)
        val scaled = if (longEdge > maxEdge) {
            val ratio = maxEdge.toFloat() / longEdge
            sampled.scale(
                (sampled.width * ratio).toInt().coerceAtLeast(1),
                (sampled.height * ratio).toInt().coerceAtLeast(1),
                filter = true
            ).also { if (it !== sampled) sampled.recycle() }
        } else sampled

        return try {
            ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                out.toByteArray()
            }
        } finally {
            scaled.recycle()
        }
    }

    /** Largest power-of-two sample size keeping the long edge ≥ [maxEdge]. Pure. */
    internal fun sampleSizeFor(width: Int, height: Int, maxEdge: Int): Int {
        var sample = 1
        val longEdge = maxOf(width, height)
        while (longEdge / (sample * 2) >= maxEdge) sample *= 2
        return sample
    }
}
