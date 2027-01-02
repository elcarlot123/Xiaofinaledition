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
    @Test
    fun restoresOriginalInlineLatexDelimiterWhenCopyingSelection() {
        assertEquals(
            "Rumus \\(x+1\\)",
            MarkdownMathSyntax.restoreLatexSourceForCopy("Rumus x+1", "Rumus \\(x+1\\)"),
        )
    }

    @Test
    fun restoresOriginalDisplayLatexDelimiterWhenCopyingSelection() {
        assertEquals(
            "Hasil \\[\\frac{1}{2}\\]",
            MarkdownMathSyntax.restoreLatexSourceForCopy("Hasil \\frac{1}{2}", "Hasil \\[\\frac{1}{2}\\]"),
        )
    }

}
