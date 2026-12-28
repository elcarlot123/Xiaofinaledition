package com.multiai.feature.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownMathSyntaxTest {
    @Test
    fun preservesNativeInlineAndDisplayDelimiters() {
        assertEquals("$"+"$a^2+b^2=c^2$"+"$", MarkdownMathSyntax.normalize("$"+"$a^2+b^2=c^2$"+"$"))
        assertEquals("E = $"+"mc^2$", MarkdownMathSyntax.normalize("E = $"+"mc^2$"))
    }

    @Test
    fun convertsAlternativeDelimitersWithoutChangingLatexBody() {
        assertEquals("$"+"$\\frac{a+b}{c}$"+"$", MarkdownMathSyntax.normalize("\\[\\frac{a+b}{c}\\]"))
        assertEquals("$"+"x^2 + \\sqrt{y}$", MarkdownMathSyntax.normalize("\\(x^2 + \\sqrt{y}\\)"))
    }

    @Test
    fun protectsCodeSpansAndFences() {
        val source = "Inline `\\$x^2\\package com.multiai.feature.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownMathSyntaxTest {
    @Test
    fun preservesNativeInlineAndDisplayDelimiters() {
        assertEquals("$"+"$a^2+b^2=c^2$"+"$", MarkdownMathSyntax.normalize("$"+"$a^2+b^2=c^2$"+"$"))
        assertEquals("E = $"+"mc^2$", MarkdownMathSyntax.normalize("E = $"+"mc^2$"))
    }

    @Test
    fun convertsAlternativeDelimitersWithoutChangingLatexBody() {
        assertEquals("$"+"$\\frac{a+b}{c}$"+"$", MarkdownMathSyntax.normalize("\\[\\frac{a+b}{c}\\]"))
        assertEquals("$"+"x^2 + \\sqrt{y}$", MarkdownMathSyntax.normalize("\\(x^2 + \\sqrt{y}\\)"))
    }

    @Test
    fun protectsCodeSpansAndFences() {
        \n\u0060\u0060\u0060tex\n$\\frac{1}{2}$\n\u0060\u0060\u0060"
        assertEquals(source, MarkdownMathSyntax.normalize(source))
    }

    @Test
    fun preservesCurrencyAndNaturalLanguageRanges() {
        listOf("Harga produk adalah $100.", "Harga $100 dan $200 untuk produk.", "USD $1,200.00 saja")
            .forEach {
                assertEquals(it, MarkdownMathSyntax.normalize(it))
                assertEquals(it, MarkdownMathSyntax.normalize(it, isStreaming = true))
            }
    }

    @Test
    fun unmatchedDelimiterIsSafeAndStreamingSuffixIsWithheld() {
        assertEquals("Rumus $" + "x belum selesai", MarkdownMathSyntax.normalize("Rumus $" + "x belum selesai"))
        assertEquals("Sebelum ", MarkdownMathSyntax.normalize("Sebelum $" + "x^2", isStreaming = true))
        assertEquals("Sebelum $"+"$x^2$"+"$", MarkdownMathSyntax.normalize("Sebelum $"+"$x^2$"+"$", isStreaming = true))
    }

    @Test
    fun escapedDollarAndIdempotenceArePreserved() {
        val source = "Biaya \\$5; rumus $" + "x+1$."
        val once = MarkdownMathSyntax.normalize(source)
        assertEquals(once, MarkdownMathSyntax.normalize(once))
        assertTrue(once.contains("\\$5"))
    }

    @Test
    fun handlesAtLeastFiftyIndependentMathCases() {
        val expressions = listOf(
            "a^2+b^2=c^2", "c=\\sqrt{a^2+b^2}", "\\frac{a+b}{c}",
            "x=\\frac{-b\\pm\\sqrt{b^2-4ac}}{2a}", "\\int_0^1 x^2\\,dx=\\frac13",
            "\\sum_{i=1}^{n}i", "\\prod_{k=1}^{n}k", "\\alpha+\\beta",
            "\\pi r^2", "\\sin^2 x+\\cos^2 x=1", "\\lim_{x\\to0}\\frac{\\sin x}{x}",
            "\\begin{matrix}1&2\\\\3&4\\end{matrix}", "x_{n+1}=x_n+1",
            "\\sqrt[3]{8}=2", "\\log_a b=c", "\\theta=\\frac{\\pi}{2}",
            "\\oint_C F\\cdot dr", "\\nabla\\cdot E=\\rho", "e^{i\\pi}+1=0",
            "\\left(\\frac{x}{y}\\right)^2", "\\det(A)=ad-bc", "\\forall x\\in R",
            "\\exists n\\in N", "\\Delta=b^2-4ac", "\\pm\\sqrt{2}",
            "\\frac{1}{1+\\frac{1}{x}}", "\\int_a^b f(x)dx", "\\Gamma(n)",
            "\\binom{n}{k}", "\\mathbb{R}", "\\mathrm{d}x",
            "F=ma", "P=VI", "V=IR", "A=\\pi r^2", "C=2\\pi r",
            "s=ut+\\frac12at^2", "v=u+at", "p=mv", "W=Fd", "KE=\\frac12mv^2",
            "PE=mgh", "PV=nRT", "Q=mc\\Delta T", "H_2O", "CO_2",
            "\\frac{dy}{dx}", "\\partial_x f", "\\operatorname{rank}(A)",
            "\\begin{cases}x&x>0\\\\0&x=0\\end{cases}", "\\sqrt{x+y}",
            "\\log_2 8=3", "\\tan x=\\frac{\\sin x}{\\cos x}",
            "\\cosh x", "\\sinh x", "\\varepsilon>0", "\\mu_0",
        )
        assertTrue("Expected at least 50 expressions", expressions.size >= 50)
        expressions.forEach { expression ->
            val source = "$" + expression + "$"
            assertEquals(source, MarkdownMathSyntax.normalize(source))
        }
    }
}
