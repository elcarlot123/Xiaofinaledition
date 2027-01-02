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
    fun emptyDraftHasNoSegments() {
        assertTrue(parseMathDraftSegments("").isEmpty())
    }
}
