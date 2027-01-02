package com.multiai.feature.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownMathSyntaxTest {
    @Test
    fun convertsParenthesisDelimiterToInlineMathWithoutChangingItsDisplayMode() {
        assertEquals(
            "Hasil \$\$x+1\$\$\n",
            MarkdownMathSyntax.normalizeInlineLatex("Hasil \\(x+1\\)\n"),
        )
    }

    @Test
    fun convertsBracketDelimiterToDisplayMath() {
        assertEquals(
            "\n\$\$\n\\frac{1}{2}\n\$\$\n",
            MarkdownMathSyntax.normalizeInlineLatex("\\[\n\\frac{1}{2}\n\\]"),
        )
    }

    @Test
    fun keepsExistingSingleDollarMathInline() {
        val input = "Nilai \$x^2 + 1\$ dan \$2x+1\$"
        assertEquals(
            "Nilai \$\$x^2 + 1\$\$ dan \$\$2x+1\$\$",
            MarkdownMathSyntax.normalizeInlineLatex(input),
        )
    }

    @Test
    fun escapesCurrencyRangesInsteadOfTreatingThemAsMath() {
        assertEquals(
            "Harga \\\$100 dan \\\$200",
            MarkdownMathSyntax.normalizeInlineLatex("Harga \$100 dan \$200"),
        )
        assertEquals(
            "Rentang \\\$100 - \\\$200",
            MarkdownMathSyntax.normalizeInlineLatex("Rentang \$100 - \$200"),
        )
    }

    @Test
    fun keepsCompactNumericMathAndExistingDisplayMath() {
        val input = "Rumus \$2x+1\$ dan blok \$\$\n\\frac{1}{2}\n\$\$"
        assertEquals(
            "Rumus \$\$2x+1\$\$ dan blok \$\$\n\\frac{1}{2}\n\$\$",
            MarkdownMathSyntax.normalizeInlineLatex(input),
        )
    }

    @Test
    fun preservesInlineCodeEscapedDollarsAndUnclosedMath() {
        val input = "Kode `\$x\$`, harga \\$5, belum selesai \$x"
        assertEquals(input, MarkdownMathSyntax.normalizeInlineLatex(input))
    }

    @Test
    fun leavesUnclosedParenthesisDelimiterUntouched() {
        val input = "Belum selesai \\(x+1"
        assertEquals(input, MarkdownMathSyntax.normalizeInlineLatex(input))
    }
    // Simulate Markwon's rendered formula span positions; source tokens stay scoped to this prose block.
    private fun restore(source: String, rendered: String, ranges: List<Pair<Int, Int>>): String {
        val tokens = MarkdownMathSyntax.normalize(source).tokens
        val formulas = ranges.mapIndexed { index, range ->
            MarkdownMathSyntax.FormulaRange(range.first, range.second, tokens[index].body)
        }
        return MarkdownMathSyntax.restoreSelection(rendered, 0, rendered.length, formulas, tokens)
    }

    @Test
    fun restoresInlineAndDisplayDelimitersBySpanPosition() {
        val source = "Rumus \\(x+1\\) dan \\[\\\\frac{1}{2}\\]"
        val rendered = "Rumus x+1 dan \\\\frac{1}{2}"
        assertEquals(source, restore(source, rendered, listOf(6 to 9, 14 to rendered.length)))
    }

    @Test
    fun doesNotReplaceIdenticalPlainTextOutsideFormulaSpan() {
        val source = "x+1 lalu \\(x+1\\)"
        assertEquals(source, restore(source, "x+1 lalu x+1", listOf(9 to 12)))
    }

    @Test
    fun failsSafeWhenTokenAndRenderedSpanCountsDiffer() {
        val tokens = MarkdownMathSyntax.normalize("\\(x\\)").tokens
        assertEquals("x", MarkdownMathSyntax.restoreSelection("x", 0, 1, emptyList(), tokens))
    }
}
