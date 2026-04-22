package ru.whstock.app.core.common

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URL
import java.util.UUID
import kotlin.math.max

object ImagePayloads {
    private const val MAX_DIMENSION = 1600
    private const val JPEG_QUALITY = 72
    private const val PHOTOS_DIR = "photos"

    /**
     * Save bitmap to internal storage, return "file://..." path.
     * Use this instead of bitmapToDataUrl — avoids storing MB of base64 in DB.
     */
    suspend fun saveToFile(context: Context, bitmap: Bitmap, cropSquare: Boolean = false): String =
        withContext(Dispatchers.IO) {
            val dir = File(context.filesDir, PHOTOS_DIR).also { it.mkdirs() }
            val file = File(dir, "${UUID.randomUUID()}.jpg")
            val processed = prepareBitmap(bitmap, cropSquare)
            file.outputStream().use { out ->
                processed.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
            "file://${file.absolutePath}"
        }

    /**
     * Save URI image to internal storage, return "file://..." path.
     */
    suspend fun saveToFile(context: Context, uri: Uri, cropSquare: Boolean = false): String =
        withContext(Dispatchers.IO) {
            val bitmap = decodeBitmapFromUri(context, uri) ?: error("Не удалось открыть изображение")
            saveToFile(context, bitmap, cropSquare)
        }

    /**
     * Read a file:// photo and encode it as base64 for API upload.
     * Falls back to parsing data: URLs for backward compatibility.
     */
    suspend fun toBase64ForUpload(source: String): String? = withContext(Dispatchers.IO) {
        when {
            source.startsWith("file://") -> {
                val file = File(source.removePrefix("file://"))
                if (file.exists()) Base64.encodeToString(file.readBytes(), Base64.NO_WRAP) else null
            }
            source.startsWith("data:image", ignoreCase = true) ->
                source.substringAfter(',').ifBlank { null }
            else -> null
        }
    }

    /**
     * Delete a locally stored photo file (call after successful upload).
     */
    fun deleteLocalFile(source: String) {
        if (source.startsWith("file://")) {
            File(source.removePrefix("file://")).delete()
        }
    }

    /** Load bitmap for display from any source: file://, http://, https://, data: */
    suspend fun loadPreviewBitmap(source: String): Bitmap? = withContext(Dispatchers.IO) {
        when {
            source.startsWith("file://") -> {
                val file = File(source.removePrefix("file://"))
                if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
            }
            source.startsWith("data:image", ignoreCase = true) -> decodeDataUrlBitmap(source)
            source.startsWith("http://", ignoreCase = true) || source.startsWith("https://", ignoreCase = true) ->
                runCatching { URL(source).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
            else -> null
        }
    }

    // Keep for backward compatibility (used by backup/restore and legacy paths)
    suspend fun bitmapToDataUrl(bitmap: Bitmap, cropSquare: Boolean = false): String =
        withContext(Dispatchers.Default) {
            val processed = prepareBitmap(bitmap, cropSquare)
            val output = ByteArrayOutputStream()
            processed.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
            val payload = Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
            "data:image/jpeg;base64,$payload"
        }

    suspend fun uriToDataUrl(context: Context, uri: Uri, cropSquare: Boolean = false): String =
        withContext(Dispatchers.IO) {
            val bitmap = decodeBitmapFromUri(context, uri) ?: error("Не удалось открыть изображение")
            bitmapToDataUrl(bitmap, cropSquare)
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
