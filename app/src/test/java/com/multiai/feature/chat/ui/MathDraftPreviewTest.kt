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
    fun recognizesDoubleDollarInlineAndDisplayMath() {
        val inline = parseMathDraftSegments("Result: \$\$x^2\$\$")
        assertEquals(2, inline.size)
        assertEquals(MathDraftSegment.Text("Result: "), inline[0])
        assertTrue(inline[1] is MathDraftSegment.Formula)

        val display = parseMathDraftSegments("Before\n\$\$\na+b\n\$\$\nAfter")
        assertEquals(3, display.size)
        assertEquals(MathDraftSegment.Text("Before\n"), display[0])
        assertTrue(display[1] is MathDraftSegment.Formula)
        assertEquals(MathDraftSegment.Text("\nAfter"), display[2])
    }

    @Test
    fun preservesTexStyleDelimitersAsPlainText() {
        assertEquals(listOf(MathDraftSegment.Text("A \\(x+1\\) B")), parseMathDraftSegments("A \\(x+1\\) B"))
        assertEquals(listOf(MathDraftSegment.Text("Top\n\\[x^2\\]\nBottom")), parseMathDraftSegments("Top\n\\[x^2\\]\nBottom"))
    }

    @Test
    fun doesNotTreatCommandsOrScriptsInProseAsOneFormula() {
        assertEquals(listOf(MathDraftSegment.Text("Area = \\frac{w}{h}")), parseMathDraftSegments("Area = \\frac{w}{h}"))
        assertEquals(listOf(MathDraftSegment.Text("A note about x_i and y^2")), parseMathDraftSegments("A note about x_i and y^2"))
    }

    @Test
    fun recognizesStandaloneUnwrappedLatex() {
        val segments = parseMathDraftSegments("\\frac{w}{h}")
        assertEquals(1, segments.size)
        assertTrue(segments.single() is MathDraftSegment.Formula)
        val padded = parseMathDraftSegments("  \\frac{w}{h}  ")
        assertEquals(3, padded.size)
        assertEquals(MathDraftSegment.Text("  "), padded.first())
        assertTrue(padded[1] is MathDraftSegment.Formula)
        assertEquals(MathDraftSegment.Text("  "), padded.last())
    }

    @Test
    fun recognizesStandaloneLatexCommandsWithWhitespaceInsideArguments() {
        val fraction = parseMathDraftSegments("\\frac{a + b}{c}")
        assertEquals(1, fraction.size)
        assertTrue(fraction.single() is MathDraftSegment.Formula)

        val root = parseMathDraftSegments("\\sqrt{x + y}")
        assertEquals(1, root.size)
        assertTrue(root.single() is MathDraftSegment.Formula)

        assertEquals(
            listOf(MathDraftSegment.Text("A note about x_i and y^2")),
            parseMathDraftSegments("A note about x_i and y^2"),
        )

        assertEquals(
            listOf(MathDraftSegment.Text("\\fraction")),
            parseMathDraftSegments("\\fraction"),
        )
        assertEquals(
            listOf(MathDraftSegment.Text("\\sqrtx")),
            parseMathDraftSegments("\\sqrtx"),
        )
    }

    @Test
    fun ignoresEscapedDollarAndMathInsideCodeSpans() {
        val escapedDollar = "\\\\" + "\$"
        val escaped = parseMathDraftSegments("Price: " + escapedDollar + "5 and literal " + escapedDollar + "x^2" + escapedDollar)
        assertEquals(listOf(MathDraftSegment.Text("Price: " + escapedDollar + "5 and literal " + escapedDollar + "x^2" + escapedDollar)), escaped)
        val code = parseMathDraftSegments("Use `" + "\$" + "x^2" + "\$" + "` and ```\n" + "\$\$" + "y" + "\$\$" + "\n```")
        assertEquals(listOf(MathDraftSegment.Text("Use `" + "\$" + "x^2" + "\$" + "` and ```\n" + "\$\$" + "y" + "\$\$" + "\n```")), code)
    }
    @Test
    fun leavesCurrencyRangesAsPlainText() {
        assertEquals(listOf(MathDraftSegment.Text("Cost: \$100 and \$200")), parseMathDraftSegments("Cost: \$100 and \$200"))
        assertEquals(listOf(MathDraftSegment.Text("Range: \$100 - \$200")), parseMathDraftSegments("Range: \$100 - \$200"))
    }

    @Test
    fun leavesUnclosedFormulaDelimitersAsPlainText() {
        assertEquals(listOf(MathDraftSegment.Text("formula \$unfinished")), parseMathDraftSegments("formula \$unfinished"))
    }

    @Test
    fun serializesEditedFormulaBackIntoInlineDraft() {
        val segments = listOf(
            MathDraftSegment.Text("x = "),
            MathDraftSegment.Formula(MathLatexParser.parse("x_{i}").asNode()),
        )
        assertEquals("x = \$" + "{x}_{i}" + "\$", serializeMathDraftSegments(segments))
    }

    @Test
    fun recognizesDisplayDelimiterBeforeInlineDelimiter() {
        val segments = parseMathDraftSegments("Before \$\$x + y\$\$ after")
        assertEquals(3, segments.size)
        assertEquals(MathDraftSegment.Text("Before "), segments[0])
        assertTrue(segments[1] is MathDraftSegment.Formula)
        assertEquals(MathDraftSegment.Text(" after"), segments[2])
    }

    @Test
    fun replacesOnlySelectedFormulaAndPreservesOtherDraftBytes() {
        val original = "prefix  \$x+1\$ middle \$\\frac{a}{b}\$  suffix"
        val expected = "prefix  \$x+1\$ middle \$y^2\$  suffix"
        assertEquals(expected, replaceMathDraftFormula(original, 3, "y^2"))
    }

    @Test
    fun doesNotReplaceWhenFormulaIndexIsInvalidOrReplacementBlank() {
        val original = "text \$x\$"
        assertEquals(original, replaceMathDraftFormula(original, -1, "y"))
        assertEquals(original, replaceMathDraftFormula(original, 0, "  "))
        assertEquals(original, replaceMathDraftFormula(original, 2, "y"))
    }

    @Test
    fun replacesFormulaAfterCodeSpanWithoutCountingCodeMath() {
        val source = "code `\$ignored\$` then \$x\$ plus \$y\$"
        val expected = "code `\$ignored\$` then \$x\$ plus \$z\$"
        assertEquals(expected, replaceMathDraftFormula(source, 3, "z"))
    }

    @Test
    fun replacesDisplayFormulaByOriginalRange() {
        val source = "before \$x\$ and \$\$a+b\$\$ end"
        val expected = "before \$x\$ and \$\$result\$\$ end"
        assertEquals(expected, replaceMathDraftFormula(source, 3, "result"))
    }

    @Test
    fun recognizesFormulaWithUnitAsMathInsteadOfCurrency() {
        val segments = parseMathDraftSegments("Mass: \$10kg\$")
        assertEquals(2, segments.size)
        assertEquals(MathDraftSegment.Text("Mass: "), segments.first())
        assertTrue(segments.last() is MathDraftSegment.Formula)
    }

    @Test
    fun ignoresMathInsideTildeFencedCodeBlock() {
        val source = "Before\n  ~~~kotlin\n\$x^2\$\n  ~~~~\nAfter"
        assertEquals(listOf(MathDraftSegment.Text(source)), parseMathDraftSegments(source))
    }

    @Test
    fun ignoresMathInsideBacktickFenceWithLongerClosingRun() {
        val source = "Before\n```kotlin\n\$x^2\$\n````\nAfter"
        assertEquals(listOf(MathDraftSegment.Text(source)), parseMathDraftSegments(source))
    }

    @Test
    fun unclosedFenceProtectsTheRemainderOfTheDraft() {
        val source = "Before\n~~~\n\$x^2\$"
        assertEquals(listOf(MathDraftSegment.Text(source)), parseMathDraftSegments(source))
    }

    @Test
    fun replacementUsesPreviewSegmentIndexNotFormulaOrdinal() {
        val delimiter = "\$"
        val source = "first text " + delimiter + "a" + delimiter + " middle text " + delimiter + "b" + delimiter + " ending " + delimiter + "c" + delimiter
        val expected = "first text " + delimiter + "a" + delimiter + " middle text " + delimiter + "b" + delimiter + " ending " + delimiter + "updated" + delimiter
        val segments = parseMathDraftSegments(source)
        assertEquals(6, segments.size)
        assertEquals(expected, replaceMathDraftFormula(source, 5, "updated"))
    }

    @Test
    fun textSegmentIndexCannotAccidentallyReplaceAFormula() {
        val delimiter = "\$"
        val source = "leading " + delimiter + "a" + delimiter + " trailing"
        assertEquals(source, replaceMathDraftFormula(source, 0, "changed"))
        assertEquals(source, replaceMathDraftFormula(source, 2, "changed"))
    }
    @Test
    fun replacesStandaloneUnwrappedLatexUsingItsPreviewSegmentIndex() {
        val source = "  \\frac{a}{b}  "
        assertEquals("  " + "$" + "z" + "$" + "  ", replaceMathDraftFormula(source, 1, "z"))
    }

    @Test
    fun emptyDraftHasNoSegments() {
        assertTrue(parseMathDraftSegments("").isEmpty())
    }
}
