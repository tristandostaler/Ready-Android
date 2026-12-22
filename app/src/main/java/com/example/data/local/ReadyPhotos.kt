package com.example.data.local

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Reads photos in every format the phone can open (JPEG, PNG, WebP, GIF, BMP, HEIC, AVIF on recent Android) and turns
 * them into JPEG, the one format every AI model accepts.
 */
object ReadyPhotos {
    /** The photo upright and at most [maxDim] pixels on its long side, or null when the phone cannot read it. */
    fun load(resolver: ContentResolver, uri: Uri, maxDim: Int): Bitmap? {
        // Android's newer decoder reads the most formats and turns the photo upright by itself.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val scale = max(info.size.width, info.size.height).toFloat() / maxDim
                    if (scale > 1f) {
                        decoder.setTargetSize(
                            (info.size.width / scale).roundToInt().coerceAtLeast(1),
                            (info.size.height / scale).roundToInt().coerceAtLeast(1)
                        )
                    }
                }
            }.getOrNull()?.let { return it }
        }
        return runCatching { loadWithBitmapFactory(resolver, uri, maxDim) }.getOrNull()
    }

    private fun loadWithBitmapFactory(resolver: ContentResolver, uri: Uri, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        // Read large photos at a reduced size: at full size they can use up the app's memory.
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDim) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val orientation = runCatching {
            resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        }.getOrNull()
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
    }

    /** [bitmap] as JPEG, at most [maxDim] pixels on its long side, with transparent parts white instead of black. */
    fun toJpeg(bitmap: Bitmap, maxDim: Int, quality: Int = 80): ByteArray {
        val scale = max(1f, max(bitmap.width, bitmap.height).toFloat() / maxDim)
        val scaled = if (scale > 1f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width / scale).roundToInt().coerceAtLeast(1),
                (bitmap.height / scale).roundToInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }
        val opaque = if (scaled.hasAlpha()) {
            Bitmap.createBitmap(scaled.width, scaled.height, Bitmap.Config.ARGB_8888).also {
                it.eraseColor(Color.WHITE)
                Canvas(it).drawBitmap(scaled, 0f, 0f, null)
            }
        } else {
            scaled
        }
        return ByteArrayOutputStream().also { opaque.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
    }
}
