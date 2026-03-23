package ru.whstock.app.core.common

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.URL
import kotlin.math.max

object ImagePayloads {
    private const val MAX_DIMENSION = 1600
    private const val JPEG_QUALITY = 85

    suspend fun uriToDataUrl(context: Context, uri: Uri, cropSquare: Boolean = false): String = withContext(Dispatchers.IO) {
        val bitmap = decodeBitmapFromUri(context, uri) ?: error("Не удалось открыть изображение")
        bitmapToDataUrl(bitmap, cropSquare)
    }

    suspend fun bitmapToDataUrl(bitmap: Bitmap, cropSquare: Boolean = false): String = withContext(Dispatchers.Default) {
        val processed = prepareBitmap(bitmap, cropSquare)
        val output = ByteArrayOutputStream()
        processed.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
        val payload = Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
        "data:image/jpeg;base64,$payload"
    }

    suspend fun loadPreviewBitmap(source: String): Bitmap? = withContext(Dispatchers.IO) {
        when {
            source.startsWith("data:image", ignoreCase = true) -> decodeDataUrlBitmap(source)
            source.startsWith("http://", ignoreCase = true) || source.startsWith("https://", ignoreCase = true) ->
                runCatching { URL(source).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()

            else -> null
        }
    }

    private fun decodeBitmapFromUri(context: Context, uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val sampleSize = calculateSampleSize(bounds.outWidth, bounds.outHeight)
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
    }

    private fun decodeDataUrlBitmap(source: String): Bitmap? {
        val payload = source.substringAfter(',', missingDelimiterValue = "")
        if (payload.isBlank()) return null
        val bytes = runCatching { Base64.decode(payload, Base64.DEFAULT) }.getOrNull() ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    private fun calculateSampleSize(width: Int, height: Int): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        var scaledWidth = width
        var scaledHeight = height
        while (scaledWidth > MAX_DIMENSION || scaledHeight > MAX_DIMENSION) {
            sample *= 2
            scaledWidth = width / sample
            scaledHeight = height / sample
        }
        return max(sample, 1)
    }

    private fun prepareBitmap(bitmap: Bitmap, cropSquare: Boolean): Bitmap {
        val cropped = if (cropSquare) cropSquare(bitmap) else bitmap
        return scaleBitmap(cropped)
    }

    private fun cropSquare(bitmap: Bitmap): Bitmap {
        val size = minOf(bitmap.width, bitmap.height)
        if (size <= 0) return bitmap
        val x = (bitmap.width - size) / 2
        val y = (bitmap.height - size) / 2
        return Bitmap.createBitmap(bitmap, x, y, size, size)
    }

    private fun scaleBitmap(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return bitmap
        val largest = max(width, height)
        if (largest <= MAX_DIMENSION) return bitmap
        val ratio = MAX_DIMENSION.toFloat() / largest.toFloat()
        val scaledWidth = (width * ratio).toInt().coerceAtLeast(1)
        val scaledHeight = (height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, scaledWidth, scaledHeight, true)
    }
}
