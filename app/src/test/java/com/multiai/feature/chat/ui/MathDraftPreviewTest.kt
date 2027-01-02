package com.multiai.feature.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MathDraftPreviewTest {

    @Test
    fun splitsPlainTextAndInlineFormula() {
        val segments = parseMathDraftSegments("Area = \$\\frac{w}{h}\$ units")
        assertEquals(3, segments.size)
        assertEquals(MathDraftSegment.Text("Area = "), segments[0])
        assertTrue(segments[1] is MathDraftSegment.Formula)
        assertEquals(MathDraftSegment.Text(" units"), segments[2])
    }

    @Test
    fun leavesUnclosedFormulaDelimiterAsPlainText() {
        assertEquals(
            listOf(MathDraftSegment.Text("formula \$unfinished")),
            parseMathDraftSegments("formula \$unfinished"),
        )
    }

    @Test
    fun recognizesPastedUnwrappedLatex() {
        val segments = parseMathDraftSegments("Area = \\frac{w}{h}")
        assertEquals(1, segments.size)
        assertTrue(segments.single() is MathDraftSegment.Formula)
    }

    @Test
    fun serializesEditedFormulaBackIntoInlineDraft() {
        val segments = listOf(
            MathDraftSegment.Text("x = "),
            MathDraftSegment.Formula(MathLatexParser.parse("x_{i}").asNode()),
        )
        assertEquals("x = \\$" + "{x}_{i}" + "\\$", serializeMathDraftSegments(segments))
    }

    @Test
    fun emptyDraftHasNoSegments() {
        assertTrue(parseMathDraftSegments("").isEmpty())
    }
}
