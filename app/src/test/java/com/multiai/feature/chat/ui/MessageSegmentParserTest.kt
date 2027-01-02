package com.multiai.feature.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageSegmentParserTest {
    @Test
    fun nestedListFenceIsRenderedAsCodeBlock() {
        val segments = splitIntoSegments("- item\n    ```sh\n    ls -la\n    ```\n- next", false)
        val code = segments.filterIsInstance<MessageSegment.CodeBlock>()
        assertEquals(1, code.size)
        assertEquals("sh", code.single().language)
        assertTrue(code.single().code.contains("ls -la"))
    }

    @Test
    fun sameLineTripleBackticksRemainInlineCode() {
        val source = "Run ```ls -la``` now"
        val segments = splitIntoSegments(source, false)
        assertEquals(1, segments.size)
        assertTrue(segments.single() is MessageSegment.Prose)
        assertEquals(source, (segments.single() as MessageSegment.Prose).text)
    }

    @Test
    fun crlfFencedBlockIsRecognized() {
        val segments = splitIntoSegments("Before\r\n```bash\r\necho ok\r\n```\r\nAfter", false)
        val code = segments.filterIsInstance<MessageSegment.CodeBlock>()
        assertEquals(1, code.size)
        assertEquals("bash", code.single().language)
        assertEquals("echo ok", code.single().code)
        assertTrue(segments.first() is MessageSegment.Prose)
        assertTrue(segments.last() is MessageSegment.Prose)
    }

    @Test
    fun indentedListContentIsNotACodeBlock() {
        for (source in listOf("1. Buka\n    - pilih menu\n2. Selesai", "1. Satu\n\n    lanjutan\n2. Dua")) {
            assertTrue(splitIntoSegments(source, false).all { it is MessageSegment.Prose })
        }
    }

    @Test
    fun oneLineBackticksAtLineStartDoNotSwallowText() {
        val segments = splitIntoSegments("```ls -la``` lalu enter.\nBaris dua.", false)
        assertTrue(segments.single() is MessageSegment.Prose)
    }
}
