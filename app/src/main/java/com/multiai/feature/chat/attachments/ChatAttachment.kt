package com.multiai.feature.chat.attachments

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import java.io.ByteArrayOutputStream

data class ChatAttachment(val id: String, val name: String, val mimeType: String, val previewUri: Uri?, val apiPart: Map<String, Any>)

object ChatAttachmentReader {
    private const val MAX_IMAGE_BYTES = 5 * 1024 * 1024
    private const val MAX_DOCUMENT_BYTES = 512 * 1024

    fun fromUri(context: Context, uri: Uri): ChatAttachment {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        val name = queryName(context, uri)
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                val limit = if (mime.startsWith("image/")) MAX_IMAGE_BYTES else MAX_DOCUMENT_BYTES
                require(total <= limit) { "File melebihi batas ukuran." }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("Tidak dapat membaca file.")
        return if (mime.startsWith("image/")) {
            imageAttachment(name, uri, bytes)
        } else if (mime in setOf("text/plain", "text/csv", "application/json", "text/markdown") ||
            name.endsWith(".txt", true) || name.endsWith(".csv", true) || name.endsWith(".json", true) || name.endsWith(".md", true)) {
            ChatAttachment(uri.toString(), name, mime, null, mapOf("type" to "text", "text" to "[Dokumen: $name]\n${bytes.toString(Charsets.UTF_8)}"))
        } else error("Format dokumen belum didukung. Gunakan TXT, CSV, JSON, atau Markdown.")
    }

    fun fromCameraBitmap(bitmap: Bitmap): ChatAttachment {
        val ratio = minOf(1f, 1600f / maxOf(bitmap.width, bitmap.height))
        val scaled = if (ratio < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt(), (bitmap.height * ratio).toInt(), true) else bitmap
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        val bytes = out.toByteArray()
        require(bytes.size <= MAX_IMAGE_BYTES) { "Foto terlalu besar." }
        return imagePart("camera.jpg", "camera:${System.nanoTime()}", null, bytes)
    }

    private fun imageAttachment(name: String, uri: Uri, bytes: ByteArray) = imagePart(name, uri.toString(), uri, bytes)

    private fun imagePart(name: String, id: String, uri: Uri?, bytes: ByteArray): ChatAttachment {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("Gambar tidak dapat dibuka.")
        val ratio = minOf(1f, 1600f / maxOf(bitmap.width, bitmap.height))
        val scaled = if (ratio < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt(), (bitmap.height * ratio).toInt(), true) else bitmap
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        val encoded = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        return ChatAttachment(id, name, "image/jpeg", uri, mapOf("type" to "image_url", "image_url" to mapOf("url" to "data:image/jpeg;base64,$encoded")))
    }

    private fun queryName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) return it.getString(0) ?: "attachment"
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "attachment"
    }
}
