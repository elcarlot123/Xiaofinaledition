package com.multiai.feature.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MathLatexParserTest {

    @Test
    fun parsesFractionAndRoot() {
        val parsed = MathLatexParser.parse("\\frac{a+b}{c}+\\sqrt{x}")
        assertEquals("\\frac{a+b}{c}+\\sqrt{x}", parsed.asNode().toLatex())
        assertTrue(parsed.consumedAll)
    }

    @Test
    fun parsesPower() {
        val parsed = MathLatexParser.parse("x^{2}")
        assertEquals("{x}^{2}", parsed.asNode().toLatex())
        assertTrue(parsed.consumedAll)
    }

    @Test
    fun parsesIntegralAndSigma() {
        val integral = MathLatexParser.parse("\\int_{0}^{1}x")
        assertEquals("\\int_{0}^{1} x", integral.asNode().toLatex())
        val sigma = MathLatexParser.parse("\\sum_{i=1}^{n}i")
        assertEquals("\\sum_{i=1}^{n} i", sigma.asNode().toLatex())
    }

    @Test
    fun preservesUnknownCommands() {
        val parsed = MathLatexParser.parse("\\alpha+z")
        assertEquals("\\alpha+z", parsed.asNode().toLatex())
    }
    @Test
    fun parsesEmptyOperatorBody() {
        val parsed = MathLatexParser.parse("\\int")
        assertEquals("\\int ", parsed.asNode().toLatex())
        assertTrue(parsed.consumedAll)
    }

    @Test
    fun parsesUnbracedArgumentsAsSingleTokens() {
        val fraction = MathLatexParser.parse("\\frac ab")
        assertEquals("\\frac{a}{b}", fraction.asNode().toLatex())

        val root = MathLatexParser.parse("\\sqrt x")
        assertEquals("\\sqrt{x}", root.asNode().toLatex())
    }

    @Test
    fun parsesSubscriptAsEditableStructure() {
        val parsed = MathLatexParser.parse("x_{i}")
        assertEquals("{x}_{i}", parsed.asNode().toLatex())
        assertTrue(parsed.consumedAll)
        assertTrue(parsed.asNode() is MathFormulaNode.Subscript)
    }

    @Test
    fun parsesMixedTextAndStructuredFormula() {
        val parsed = MathLatexParser.parse("Luas = \\frac{p}{l}")
        assertEquals("Luas = \\frac{p}{l}", parsed.asNode().toLatex())
        assertTrue(parsed.asNode() is MathFormulaNode.Sequence)
    }
}
