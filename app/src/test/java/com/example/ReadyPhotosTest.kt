package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ReadyPhotos
import com.example.data.model.AiImageAttachment
import com.example.data.remote.hubImages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

/** Photos for the assistant: read whatever the format, sent as JPEG in the shape the Hub accepts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReadyPhotosTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    // 64x32, left half red, right half blue, with EXIF orientation 6 (turn 90 degrees clockwise to view).
    private val sidewaysJpeg = Base64.decode(
        "/9j/4AAQSkZJRgABAQAAAQABAAD/4QAiRXhpZgAATU0AKgAAAAgAAQESAAMAAAABAAYAAAAAAAD/2wBDAAUDBAQEAwUEBAQFBQUGBwwIBwcHBw" +
        "8LCwkMEQ8SEhEPERETFhwXExQaFRERGCEYGh0dHx8fExciJCIeJBweHx7/2wBDAQUFBQcGBw4ICA4eFBEUHh4eHh4eHh4eHh4eHh4eHh4eHh4e" +
        "Hh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh7/wAARCAAgAEADASIAAhEBAxEB/8QAFQABAQAAAAAAAAAAAAAAAAAAAAf/xAAUEAEAAAAAAA" +
        "AAAAAAAAAAAAAA/8QAFwEBAQEBAAAAAAAAAAAAAAAAAAgJB//EABQRAQAAAAAAAAAAAAAAAAAAAAD/2gAMAwEAAhEDEQA/AJYA50ssABNAGiCE" +
        "gAFLAZ3rtAATQBoghIAB/9k=",
        Base64.DEFAULT
    )

    private fun load(bytes: ByteArray, maxDim: Int = 1024): Bitmap? {
        val file = File.createTempFile("photo", ".bin", context.cacheDir).apply { writeBytes(bytes) }
        return ReadyPhotos.load(context.contentResolver, Uri.fromFile(file), maxDim)
    }

    private fun encoded(format: Bitmap.CompressFormat, w: Int, h: Int, color: Int): ByteArray =
        ByteArrayOutputStream().also {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(format, 90, it)
        }.toByteArray()

    @Test
    fun readsCommonFormatsAndShrinksThem() {
        listOf(Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.WEBP_LOSSY).forEach { format ->
            val bitmap = load(encoded(format, 2000, 1000, Color.GREEN), maxDim = 500)!!
            assertEquals("$format", 500 to 250, bitmap.width to bitmap.height)
        }
        assertNull(load("not a picture".toByteArray()))
    }

    @Test
    @Config(sdk = [27, 36])
    fun turnsSidewaysPhotosUpright() {
        val bitmap = load(sidewaysJpeg)!!
        assertEquals(32 to 64, bitmap.width to bitmap.height)
        val top = bitmap.getPixel(16, 8)
        val bottom = bitmap.getPixel(16, 56)
        assertTrue(Color.red(top) > 200 && Color.blue(top) < 60)
        assertTrue(Color.blue(bottom) > 200 && Color.red(bottom) < 60)
    }

    @Test
    fun transparentPicturesGetAWhiteBackground() {
        val jpeg = ReadyPhotos.toJpeg(load(encoded(Bitmap.CompressFormat.PNG, 20, 20, Color.TRANSPARENT))!!, 1024)
        assertEquals(0xFF.toByte(), jpeg[0])
        assertEquals(0xD8.toByte(), jpeg[1])
        assertTrue(Color.green(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size).getPixel(10, 10)) > 250)
    }

    @Test
    fun theHubGetsPlainDataUrls() {
        val images = hubImages(listOf(AiImageAttachment(id = "a", base64Data = "/9j/")))
        assertEquals("data:image/jpeg;base64,/9j/", images.get(0))
    }
}
