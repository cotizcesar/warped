package com.warped.ui.chat.imagegen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.core.content.FileProvider
import timber.log.Timber
import java.io.File

/** Photo input for photo templates: decode (EXIF-rotated, bounded size) and camera capture targets. */
object PhotoDecoder {
    /**
     * Decodes [uri] into a software ARGB bitmap no larger than [maxEdge]
     * (bounded memory even for 50 MP photos). ImageDecoder applies the EXIF
     * orientation. Null when the image cannot be read.
     */
    fun decode(context: Context, uri: Uri, maxEdge: Int): Bitmap? = try {
        val src = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            val (w, h) = info.size.width to info.size.height
            val scale = minOf(1f, maxEdge.toFloat() / maxOf(w, h))
            if (scale < 1f) decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } catch (e: Exception) {
        Timber.w(e, "PhotoDecoder: decode failed")
        null
    }

    /** A fresh cache file exposed through the FileProvider for the camera app to write into. */
    fun newCameraUri(context: Context): Uri {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // keep only the latest capture
        val file = File(dir, "capture_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }
}
