package com.multiai.feature.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MathLatexParserTest {
    @Test
    fun parsesFractionBetweenOrdinaryText() {
        val nodes = MathLatexParser.parse("hasil: \\(\\frac{a+b}{c}\\) selesai")
        assertEquals(3, nodes.size)
        assertEquals(MathComposerNode.Text("hasil: "), nodes[0])
        assertEquals(MathFormula.Fraction("a+b", "c"), (nodes[1] as MathComposerNode.Formula).value)
        assertEquals(MathComposerNode.Text(" selesai"), nodes[2])
    }

    @Test
    fun parsesRootAndScript() {
        assertEquals(MathFormula.Root("x+1"), MathLatexParser.parseFormula("\\sqrt{x+1}"))
        assertEquals(
            MathFormula.Script("x", subscript = "i", exponent = "2"),
            MathLatexParser.parseFormula("{x}_{i}^{2}"),
        )
    }

    @Test
    fun leavesUnsupportedLatexAsText() {
        val nodes = MathLatexParser.parse("teks \\(\\unknown{x}\\)")
        assertTrue(nodes.all { it is MathComposerNode.Text })
    }

    @Test
    fun serializationPreservesFormulaStructure() {
        val formula = MathFormula.Fraction("a+b", "c")
        assertEquals("\\frac{a+b}{c}", MathLatexParser.serialize(formula))
    }
}
