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
    fun recognizesTexInlineAndDisplayDelimiters() {
        val inline = parseMathDraftSegments("A \\(x+1\\) B")
        assertEquals(3, inline.size)
        assertTrue(inline[1] is MathDraftSegment.Formula)

        val display = parseMathDraftSegments("Top\n\\[x^2\\]\nBottom")
        assertEquals(3, display.size)
        assertTrue(display[1] is MathDraftSegment.Formula)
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
    fun ignoresEscapedDollarAndMathInsideCodeSpans() {
        val escaped = parseMathDraftSegments("Price: \\\$5 and literal \\\$x^2\\\$")
        assertEquals(listOf(MathDraftSegment.Text("Price: \\\$5 and literal \\\$x^2\\\$")), escaped)

        val code = parseMathDraftSegments("Use `\$x^2\$` and ```\n\$\$y\$\$\n```")
        assertEquals(listOf(MathDraftSegment.Text("Use `\$x^2\$` and ```\n\$\$y\$\$\n```")), code)
    }

    @Test
    fun leavesCurrencyRangesAsPlainText() {
        assertEquals(listOf(MathDraftSegment.Text("Cost: \$100 and \$200")), parseMathDraftSegments("Cost: \$100 and \$200"))
        assertEquals(listOf(MathDraftSegment.Text("Range: \$100 - \$200")), parseMathDraftSegments("Range: \$100 - \$200"))
    }

    @Test
    fun leavesUnclosedFormulaDelimitersAsPlainText() {
        assertEquals(listOf(MathDraftSegment.Text("formula \$unfinished")), parseMathDraftSegments("formula \$unfinished"))
        assertEquals(listOf(MathDraftSegment.Text("formula \\(unfinished")), parseMathDraftSegments("formula \\(unfinished"))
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
    fun emptyDraftHasNoSegments() {
        assertTrue(parseMathDraftSegments("").isEmpty())
    }

    @Test
    fun recognizesOnlyDollarDelimitersAndPreservesTexStyleAsText() {
        assertEquals(
            listOf(MathDraftSegment.Text("A \\(x+1\\) B")),
            parseMathDraftSegments("A \\(x+1\\) B"),
        )
        assertEquals(
            listOf(MathDraftSegment.Text("Top\\n\\[x^2\\]\\nBottom")),
            parseMathDraftSegments("Top\\n\\[x^2\\]\\nBottom"),
        )
    }

    @Test
    fun ignoresMathDelimitersInsideMatchedBacktickRuns() {
        assertEquals(
            listOf(MathDraftSegment.Text("code: `$xpackage com.multiai.feature.chat.ui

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
    fun recognizesTexInlineAndDisplayDelimiters() {
        val inline = parseMathDraftSegments("A \\(x+1\\) B")
        assertEquals(3, inline.size)
        assertTrue(inline[1] is MathDraftSegment.Formula)

        val display = parseMathDraftSegments("Top\n\\[x^2\\]\nBottom")
        assertEquals(3, display.size)
        assertTrue(display[1] is MathDraftSegment.Formula)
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
    fun ignoresEscapedDollarAndMathInsideCodeSpans() {
        val escaped = parseMathDraftSegments("Price: \\\$5 and literal \\\$x^2\\\$")
        assertEquals(listOf(MathDraftSegment.Text("Price: \\\$5 and literal \\\$x^2\\\$")), escaped)

        val code = parseMathDraftSegments("Use `\$x^2\$` and ```\n\$\$y\$\$\n```")
        assertEquals(listOf(MathDraftSegment.Text("Use `\$x^2\$` and ```\n\$\$y\$\$\n```")), code)
    }

    @Test
    fun leavesCurrencyRangesAsPlainText() {
        assertEquals(listOf(MathDraftSegment.Text("Cost: \$100 and \$200")), parseMathDraftSegments("Cost: \$100 and \$200"))
        assertEquals(listOf(MathDraftSegment.Text("Range: \$100 - \$200")), parseMathDraftSegments("Range: \$100 - \$200"))
    }

    @Test
    fun leavesUnclosedFormulaDelimitersAsPlainText() {
        assertEquals(listOf(MathDraftSegment.Text("formula \$unfinished")), parseMathDraftSegments("formula \$unfinished"))
        assertEquals(listOf(MathDraftSegment.Text("formula \\(unfinished")), parseMathDraftSegments("formula \\(unfinished"))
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
    fun emptyDraftHasNoSegments() {
        assertTrue(parseMathDraftSegments("").isEmpty())
    }")),
            parseMathDraftSegments("code: `$xpackage com.multiai.feature.chat.ui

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
    fun recognizesTexInlineAndDisplayDelimiters() {
        val inline = parseMathDraftSegments("A \\(x+1\\) B")
        assertEquals(3, inline.size)
        assertTrue(inline[1] is MathDraftSegment.Formula)

        val display = parseMathDraftSegments("Top\n\\[x^2\\]\nBottom")
        assertEquals(3, display.size)
        assertTrue(display[1] is MathDraftSegment.Formula)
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
    fun ignoresEscapedDollarAndMathInsideCodeSpans() {
        val escaped = parseMathDraftSegments("Price: \\\$5 and literal \\\$x^2\\\$")
        assertEquals(listOf(MathDraftSegment.Text("Price: \\\$5 and literal \\\$x^2\\\$")), escaped)

        val code = parseMathDraftSegments("Use `\$x^2\$` and ```\n\$\$y\$\$\n```")
        assertEquals(listOf(MathDraftSegment.Text("Use `\$x^2\$` and ```\n\$\$y\$\$\n```")), code)
    }

    @Test
    fun leavesCurrencyRangesAsPlainText() {
        assertEquals(listOf(MathDraftSegment.Text("Cost: \$100 and \$200")), parseMathDraftSegments("Cost: \$100 and \$200"))
        assertEquals(listOf(MathDraftSegment.Text("Range: \$100 - \$200")), parseMathDraftSegments("Range: \$100 - \$200"))
    }

    @Test
    fun leavesUnclosedFormulaDelimitersAsPlainText() {
        assertEquals(listOf(MathDraftSegment.Text("formula \$unfinished")), parseMathDraftSegments("formula \$unfinished"))
        assertEquals(listOf(MathDraftSegment.Text("formula \\(unfinished")), parseMathDraftSegments("formula \\(unfinished"))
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
    fun emptyDraftHasNoSegments() {
        assertTrue(parseMathDraftSegments("").isEmpty())
    }"),
        )
        assertEquals(
            listOf(MathDraftSegment.Text("code: ``$xpackage com.multiai.feature.chat.ui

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
    fun recognizesTexInlineAndDisplayDelimiters() {
        val inline = parseMathDraftSegments("A \\(x+1\\) B")
        assertEquals(3, inline.size)
        assertTrue(inline[1] is MathDraftSegment.Formula)

        val display = parseMathDraftSegments("Top\n\\[x^2\\]\nBottom")
        assertEquals(3, display.size)
        assertTrue(display[1] is MathDraftSegment.Formula)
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
    fun ignoresEscapedDollarAndMathInsideCodeSpans() {
        val escaped = parseMathDraftSegments("Price: \\\$5 and literal \\\$x^2\\\$")
        assertEquals(listOf(MathDraftSegment.Text("Price: \\\$5 and literal \\\$x^2\\\$")), escaped)

        val code = parseMathDraftSegments("Use `\$x^2\$` and ```\n\$\$y\$\$\n```")
        assertEquals(listOf(MathDraftSegment.Text("Use `\$x^2\$` and ```\n\$\$y\$\$\n```")), code)
    }

    @Test
    fun leavesCurrencyRangesAsPlainText() {
        assertEquals(listOf(MathDraftSegment.Text("Cost: \$100 and \$200")), parseMathDraftSegments("Cost: \$100 and \$200"))
        assertEquals(listOf(MathDraftSegment.Text("Range: \$100 - \$200")), parseMathDraftSegments("Range: \$100 - \$200"))
    }

    @Test
    fun leavesUnclosedFormulaDelimitersAsPlainText() {
        assertEquals(listOf(MathDraftSegment.Text("formula \$unfinished")), parseMathDraftSegments("formula \$unfinished"))
        assertEquals(listOf(MathDraftSegment.Text("formula \\(unfinished")), parseMathDraftSegments("formula \\(unfinished"))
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
    fun emptyDraftHasNoSegments() {
        assertTrue(parseMathDraftSegments("").isEmpty())
    }`")),
            parseMathDraftSegments("code: ``$xpackage com.multiai.feature.chat.ui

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
    fun recognizesTexInlineAndDisplayDelimiters() {
        val inline = parseMathDraftSegments("A \\(x+1\\) B")
        assertEquals(3, inline.size)
        assertTrue(inline[1] is MathDraftSegment.Formula)

        val display = parseMathDraftSegments("Top\n\\[x^2\\]\nBottom")
        assertEquals(3, display.size)
        assertTrue(display[1] is MathDraftSegment.Formula)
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
    fun ignoresEscapedDollarAndMathInsideCodeSpans() {
        val escaped = parseMathDraftSegments("Price: \\\$5 and literal \\\$x^2\\\$")
        assertEquals(listOf(MathDraftSegment.Text("Price: \\\$5 and literal \\\$x^2\\\$")), escaped)

        val code = parseMathDraftSegments("Use `\$x^2\$` and ```\n\$\$y\$\$\n```")
        assertEquals(listOf(MathDraftSegment.Text("Use `\$x^2\$` and ```\n\$\$y\$\$\n```")), code)
    }

    @Test
    fun leavesCurrencyRangesAsPlainText() {
        assertEquals(listOf(MathDraftSegment.Text("Cost: \$100 and \$200")), parseMathDraftSegments("Cost: \$100 and \$200"))
        assertEquals(listOf(MathDraftSegment.Text("Range: \$100 - \$200")), parseMathDraftSegments("Range: \$100 - \$200"))
    }

    @Test
    fun leavesUnclosedFormulaDelimitersAsPlainText() {
        assertEquals(listOf(MathDraftSegment.Text("formula \$unfinished")), parseMathDraftSegments("formula \$unfinished"))
        assertEquals(listOf(MathDraftSegment.Text("formula \\(unfinished")), parseMathDraftSegments("formula \\(unfinished"))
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
    fun emptyDraftHasNoSegments() {
        assertTrue(parseMathDraftSegments("").isEmpty())
    }`"),
        )
    }

    @Test
    fun recognizesDisplayDelimiterBeforeInlineDelimiter() {
        val segments = parseMathDraftSegments("Before $x + y$ after")
        assertEquals(3, segments.size)
        assertEquals(MathDraftSegment.Text("Before "), segments[0])
        assertTrue(segments[1] is MathDraftSegment.Formula)
        assertEquals(MathDraftSegment.Text(" after"), segments[2])
    }
}
