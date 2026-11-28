package com.warped.ui.chat.imagegen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Take photo" path for photo templates without a real camera: the camera
 * app receives our FileProvider URI and writes a JPEG through the content
 * resolver; we then decode it bounded. Exercises the cache-path provider
 * config, the URI grant target and PhotoDecoder exactly as TakePicture does.
 */
class PhotoCaptureTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun camera_uri_is_writable_and_decodes_bounded() {
        val uri = PhotoDecoder.newCameraUri(context)
        assertEquals("${context.packageName}.fileprovider", uri.authority)

        // What the camera app does with EXTRA_OUTPUT: a 4000x3000 photo.
        val photo = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        Canvas(photo).drawColor(Color.rgb(200, 120, 40))
        context.contentResolver.openOutputStream(uri).use { out ->
            assertNotNull("provider must accept writes to the capture URI", out)
            photo.compress(Bitmap.CompressFormat.JPEG, 90, out!!)
        }
        photo.recycle()

        val decoded = PhotoDecoder.decode(context, uri, maxEdge = 1024)
        assertNotNull(decoded)
        decoded!!
        assertTrue("bounded to 1024 px, got ${decoded.width}x${decoded.height}", maxOf(decoded.width, decoded.height) <= 1024)
        assertEquals(4f / 3f, decoded.width.toFloat() / decoded.height, 0.01f)
        assertEquals(Bitmap.Config.ARGB_8888, decoded.config) // software bitmap: getPixels() works for the encoder
    }

    @Test
    fun new_capture_replaces_the_previous_one() {
        val first = PhotoDecoder.newCameraUri(context)
        context.contentResolver.openOutputStream(first).use { it!!.write(byteArrayOf(1, 2, 3)) }
        PhotoDecoder.newCameraUri(context)
        val dir = java.io.File(context.cacheDir, "camera")
        assertTrue("old captures are cleaned up", (dir.listFiles()?.size ?: 0) <= 1)
    }

    @Test
    fun unreadable_photo_returns_null_instead_of_crashing() {
        val uri = PhotoDecoder.newCameraUri(context)
        context.contentResolver.openOutputStream(uri).use { it!!.write("not an image".toByteArray()) }
        assertEquals(null, PhotoDecoder.decode(context, uri, maxEdge = 1024))
    }
}
