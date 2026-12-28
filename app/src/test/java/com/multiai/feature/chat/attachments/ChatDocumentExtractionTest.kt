package com.multiai.feature.chat.attachments

import org.junit.Assert.assertTrue
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import java.io.ByteArrayOutputStream
import org.junit.Test
import org.junit.runner.RunWith
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatDocumentExtractionTest {
    @Test
    fun `DOCX body paragraphs and tabs are extracted as readable text`() {
        val bytes = createDocx(
            """<?xml version="1.0" encoding="UTF-8"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>
                    <w:p><w:r><w:t>Judul Dokumen</w:t></w:r></w:p>
                    <w:p><w:r><w:t>Baris pertama</w:t></w:r><w:r><w:tab/><w:t>kolom kedua</w:t></w:r></w:p>
                  </w:body>
                </w:document>""".trimIndent(),
        )
        val extracted = ChatAttachmentReader.extractDocxText(bytes)
        assertTrue(extracted.contains("Judul Dokumen"))
        assertTrue(extracted.contains("Baris pertama"))
        assertTrue(extracted.contains("kolom kedua"))
        assertTrue(extracted.contains("\n"))
    }

    @Test
    fun `PDF selectable text is extracted from its pages`() {
        val context = RuntimeEnvironment.getApplication()
        PDFBoxResourceLoader.init(context)
        val output = ByteArrayOutputStream()
        PDDocument().use { pdf ->
            val page = PDPage()
            pdf.addPage(page)
            PDPageContentStream(pdf, page).use { stream ->
                stream.beginText()
                stream.setFont(PDType1Font.HELVETICA, 12f)
                stream.newLineAtOffset(50f, 700f)
                stream.showText("Xiao PDF extraction test")
                stream.endText()
            }
            pdf.save(output)
        }
        val extracted = ChatAttachmentReader.extractPdfText(context, output.toByteArray())
        assertTrue(extracted.contains("Xiao PDF extraction test"))
    }

    @Test
    fun `invalid DOCX archive is rejected with a clear error`() {
        try {
            ChatAttachmentReader.extractDocxText("not-a-docx".toByteArray())
            throw AssertionError("Expected invalid DOCX to be rejected")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message.orEmpty().contains("DOCX tidak valid"))
        }
    }

    private fun createDocx(documentXml: String): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("[Content_Types].xml"))
            zip.write("""<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"/>""".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write(documentXml.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return output.toByteArray()
    }
}
