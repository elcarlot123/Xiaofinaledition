package com.multiai.feature.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownMathSyntaxTest {
    @Test
    fun convertsSingleDollarInlineMath() {
        assertEquals(
            "Nilai \$\$x^2 + 1\$\$",
            MarkdownMathSyntax.normalizeInlineLatex("Nilai \$x^2 + 1\$"),
        )
    }

    @Test
    fun preservesDisplayMathEscapedDollarsAndInlineCode() {
        val input = "Blok \$\$\n\\frac{1}{2}\n\$\$, kode `\$x\$`, dan harga \\$5"
        assertEquals(input, MarkdownMathSyntax.normalizeInlineLatex(input))
    }

    @Test
    fun convertsParenthesisAndBracketLatexDelimiters() {
        assertEquals(
            "Hasil \$\$x+1\$\$\n",
            MarkdownMathSyntax.normalizeInlineLatex("Hasil \\(x+1\\)\n"),
        )
        assertEquals(
            "\n\$\$\n\\frac{1}{2}\n\$\$\n",
            MarkdownMathSyntax.normalizeInlineLatex("\\[\n\\frac{1}{2}\n\\]"),
        )
    }

    @Test
    fun leavesUnclosedInlineMathAsPlainText() {
        assertEquals("Belum selesai \$x", MarkdownMathSyntax.normalizeInlineLatex("Belum selesai \$x"))
    }
}
