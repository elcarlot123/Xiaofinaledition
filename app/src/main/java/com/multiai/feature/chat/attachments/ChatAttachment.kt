package com.multiai.feature.chat.attachments

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Xml
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipInputStream

data class ChatAttachment(val id: String, val name: String, val mimeType: String, val previewUri: Uri?, val apiPart: Map<String, Any>)

object ChatAttachmentReader {
    private const val MAX_IMAGE_BYTES = 5 * 1024 * 1024
    private const val MAX_DOCUMENT_BYTES = 10 * 1024 * 1024
    private const val MAX_EXTRACTED_CHARS = 60_000
    private const val MAX_PDF_PAGES = 30
    private const val MAX_DOCX_XML_BYTES = 2 * 1024 * 1024

    fun fromUri(context: Context, uri: Uri): ChatAttachment {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri)?.lowercase().orEmpty()
        val name = queryName(context, uri)
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            val limit = if (mime.startsWith("image/") || isImageName(name)) MAX_IMAGE_BYTES else MAX_DOCUMENT_BYTES
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= limit) { "File melebihi batas ukuran ${limit / (1024 * 1024)} MB." }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("Tidak dapat membaca file.")

        return when {
            mime.startsWith("image/") || isImageName(name) -> imageAttachment(name, uri, bytes)
            mime == "application/pdf" || name.endsWith(".pdf", true) ->
                textAttachment(uri, name, "application/pdf", extractPdfText(context, bytes))
            mime == DOCX_MIME || name.endsWith(".docx", true) ->
                textAttachment(uri, name, DOCX_MIME, extractDocxText(bytes))
            mime in setOf("text/plain", "text/csv", "application/json", "text/markdown") ||
                name.endsWith(".txt", true) || name.endsWith(".csv", true) ||
                name.endsWith(".json", true) || name.endsWith(".md", true) ->
                textAttachment(uri, name, mime.ifBlank { "text/plain" }, bytes.toString(Charsets.UTF_8))
            else -> error("Format belum didukung. Gunakan gambar, PDF, DOCX, TXT, CSV, JSON, atau Markdown.")
        }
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

    internal fun extractPdfText(context: Context, bytes: ByteArray): String {
        PDFBoxResourceLoader.init(context.applicationContext)
        val document = try {
            PDDocument.load(bytes)
        } catch (error: Exception) {
            throw IllegalArgumentException("PDF tidak dapat dibuka. Jika PDF dilindungi kata sandi, buka kuncinya terlebih dahulu.", error)
        }
        document.use { pdf ->
            require(!pdf.isEncrypted) { "PDF terenkripsi belum dapat dibaca. Buka kunci PDF terlebih dahulu." }
            require(pdf.numberOfPages > 0) { "PDF tidak memiliki halaman." }
            val pagesToRead = minOf(pdf.numberOfPages, MAX_PDF_PAGES)
            val stripper = PDFTextStripper().apply {
                startPage = 1
                endPage = pagesToRead
                sortByPosition = true
            }
            val extracted = stripper.getText(pdf).trim()
            require(extracted.isNotBlank()) {
                "PDF tidak memiliki teks yang dapat diekstrak. PDF hasil scan/foto memerlukan OCR dan belum didukung."
            }
            val pageNote = if (pdf.numberOfPages > pagesToRead) "\n\n[Catatan: hanya ${pagesToRead} dari ${pdf.numberOfPages} halaman pertama yang diekstrak.] " else ""
            return extracted.take(MAX_EXTRACTED_CHARS) + pageNote +
                if (extracted.length > MAX_EXTRACTED_CHARS) "\n[Isi dipotong karena batas panjang dokumen.]" else ""
        }
    }

    internal fun extractDocxText(bytes: ByteArray): String {
        val documentXml = ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var found: ByteArray? = null
            var entries = 0
            while (true) {
                val entry = zip.nextEntry ?: break
                entries++
                require(entries <= 256) { "Struktur DOCX tidak valid (terlalu banyak entri)." }
                if (entry.name == "word/document.xml") {
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    var total = 0
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_DOCX_XML_BYTES) { "Konten DOCX terlalu besar untuk diekstrak." }
                        output.write(buffer, 0, count)
                    }
                    found = output.toByteArray()
                    break
                }
                zip.closeEntry()
            }
            found ?: throw IllegalArgumentException("DOCX tidak valid atau tidak memiliki word/document.xml.")
        }

        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        parser.setInput(ByteArrayInputStream(documentXml), "UTF-8")
        val result = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT && result.length <= MAX_EXTRACTED_CHARS) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "t" -> result.append(parser.nextText())
                    "tab" -> result.append('\t')
                    "br", "cr" -> result.append('\n')
                }
                XmlPullParser.END_TAG -> if (parser.name == "p") result.append('\n')
            }
            event = parser.next()
        }
        val extracted = result.toString().trim()
        require(extracted.isNotBlank()) { "DOCX tidak berisi teks yang dapat diekstrak." }
        return extracted.take(MAX_EXTRACTED_CHARS) +
            if (extracted.length > MAX_EXTRACTED_CHARS) "\n[Isi dipotong karena batas panjang dokumen.]" else ""
    }

    private fun textAttachment(uri: Uri, name: String, mime: String, extractedText: String): ChatAttachment {
        require(extractedText.isNotBlank()) { "Dokumen tidak memiliki teks yang dapat dikirim." }
        return ChatAttachment(
            id = uri.toString(),
            name = name,
            mimeType = mime,
            previewUri = null,
            apiPart = mapOf("type" to "text", "text" to "[Dokumen: $name]\n$extractedText"),
        )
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

    private fun isImageName(name: String) = listOf(".jpg", ".jpeg", ".png", ".webp").any { name.endsWith(it, true) }

    private const val DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
}
