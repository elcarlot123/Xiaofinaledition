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

    @Test
    fun attachesPowerToImmediateAtomAfterAddition() {
        val parsed = MathLatexParser.parse("a+b^2")
        val sequence = parsed.asNode() as MathFormulaNode.Sequence
        assertEquals(2, sequence.children.size)
        assertEquals("a+", sequence.children[0].toLatex())
        assertEquals(MathFormulaNode.Power(MathFormulaNode.Text("b"), MathFormulaNode.Text("2")), sequence.children[1])
    }

    @Test
    fun attachesSubscriptToImmediateAtomAfterAddition() {
        val parsed = MathLatexParser.parse("a+x_i")
        val sequence = parsed.asNode() as MathFormulaNode.Sequence
        assertEquals(2, sequence.children.size)
        assertEquals("a+", sequence.children[0].toLatex())
        assertEquals(MathFormulaNode.Subscript(MathFormulaNode.Text("x"), MathFormulaNode.Text("i")), sequence.children[1])
    }


    @Test
    fun parsesSuperscriptAndSubscriptInEitherOrderAsOneBase() {
        val superscriptThenSubscript = MathLatexParser.parse("x^2_i").asNode()
        val subscriptThenSuperscript = MathLatexParser.parse("x_i^2").asNode()
        assertEquals(
            MathFormulaNode.Scripts(
                base = MathFormulaNode.Text("x"),
                superscript = MathFormulaNode.Text("2"),
                subscript = MathFormulaNode.Text("i"),
            ),
            superscriptThenSubscript,
        )
        assertEquals(superscriptThenSubscript, subscriptThenSuperscript)
        assertEquals("{x}^{2}_{i}", superscriptThenSubscript.toLatex())
        val paths = superscriptThenSubscript.slots().map { it.path }
        assertEquals(listOf(listOf(0), listOf(1), listOf(2)), paths)

    }

    @Test
    fun keepsDuplicateScriptMarkersVisibleInsteadOfSilentlyOverwriting() {
        val duplicateSuperscript = MathLatexParser.parse("x^2^3").asNode().toLatex()
        val duplicateSubscript = MathLatexParser.parse("x_i_j").asNode().toLatex()
        assertEquals("{x}^{2}^3", duplicateSuperscript)
        assertEquals("{x}_{i}_j", duplicateSubscript)
    }

    @Test
    fun pairedScriptsExposeEditableBaseAndBothScriptSlots() {
        val parsed = MathLatexParser.parse("x_i^2").asNode()
        val scripts = parsed as MathFormulaNode.Scripts
        val baseEdited = scripts.replaceSlotForTest(listOf(0), MathFormulaNode.Text("y"))
        val superscriptEdited = scripts.replaceSlotForTest(listOf(1), MathFormulaNode.Text("3"))
        val subscriptEdited = scripts.replaceSlotForTest(listOf(2), MathFormulaNode.Text("j"))

        assertEquals("{y}^{2}_{i}", baseEdited.toLatex())
        assertEquals("{x}^{3}_{i}", superscriptEdited.toLatex())
        assertEquals("{x}^{2}_{j}", subscriptEdited.toLatex())
    }

    private fun MathFormulaNode.replaceSlotForTest(
        path: List<Int>,
        replacement: MathFormulaNode,
    ): MathFormulaNode {
        if (path.isEmpty()) return replacement
        val head = path.first()
        val tail = path.drop(1)
        return when (this) {
            is MathFormulaNode.Text -> replacement
            is MathFormulaNode.Scripts -> when (head) {
                0 -> copy(base = base.replaceSlotForTest(tail, replacement))
                1 -> copy(superscript = superscript?.replaceSlotForTest(tail, replacement))
                2 -> copy(subscript = subscript?.replaceSlotForTest(tail, replacement))
                else -> this
            }
            else -> this
        }
    }

    @Test
    fun scriptsBindToLastCharacterOfLongPlainTextAtom() {
        val parsed = MathLatexParser.parse("ab^2").asNode() as MathFormulaNode.Sequence
        assertEquals(2, parsed.children.size)
        assertEquals(MathFormulaNode.Text("a"), parsed.children[0])
        assertEquals(
            MathFormulaNode.Power(MathFormulaNode.Text("b"), MathFormulaNode.Text("2")),
            parsed.children[1],
        )
    }

    @Test
    fun scriptsBindToStructuredCommandAfterAddition() {
        val parsed = MathLatexParser.parse("a+\\frac{p}{l}^2").asNode() as MathFormulaNode.Sequence
        assertEquals(2, parsed.children.size)
        assertEquals(MathFormulaNode.Text("a+"), parsed.children[0])
        assertTrue(parsed.children[1] is MathFormulaNode.Power)
        assertEquals(
            MathFormulaNode.Fraction(MathFormulaNode.Sequence(listOf(MathFormulaNode.Text("p"))), MathFormulaNode.Sequence(listOf(MathFormulaNode.Text("l")))),
            (parsed.children[1] as MathFormulaNode.Power).base,
        )
    }

    @Test
    fun scriptsBindToNestedGroupedExpressionAfterAddition() {
        val parsed = MathLatexParser.parse("a+{b+c}^2").asNode() as MathFormulaNode.Sequence
        assertEquals(2, parsed.children.size)
        assertEquals(MathFormulaNode.Text("a+"), parsed.children[0])
        val power = parsed.children[1] as MathFormulaNode.Power
        assertTrue(power.base is MathFormulaNode.Sequence)
        assertEquals("b+c", power.base.toLatex())
        assertEquals("2", power.exponent.toLatex())
    }

    @Test
    fun parenthesizedExpressionCanBeScriptedAsOneAtom() {
        val parsed = MathLatexParser.parse("(a+b)^2").asNode()
        assertEquals("{(a+b)}^{2}", parsed.toLatex())
        assertTrue(parsed is MathFormulaNode.Power)
    }

    @Test
    fun parenthesizedExpressionAfterTextCanBeScriptedAsOneAtom() {
        val parsed = MathLatexParser.parse("prefix+(a+b)^2").asNode()
        assertEquals("prefix+{(a+b)}^{2}", parsed.toLatex())
    }

    @Test
    fun preservesPlainTextRunAsOneEditableNode() {
        val parsed = MathLatexParser.parse("Kalimat biasa (dengan tanda) tanpa rumus").asNode()
        assertEquals(MathFormulaNode.Text("Kalimat biasa (dengan tanda) tanpa rumus"), parsed)
        assertEquals(1, parsed.slots().size)
    }

    @Test
    fun groupedExpressionCanBeScriptedAsOneAtom() {
        val parsed = MathLatexParser.parse("{a+b}^2").asNode()
        assertEquals("{a+b}^{2}", parsed.toLatex())
    }

    @Test
    fun nestedFormulaSlotsHaveUniquePaths() {
        val formula = MathLatexParser.parse("\\frac{\\sqrt{x}}{y^2}").asNode()
        val paths = formula.slots().map { it.path }
        assertEquals(paths.size, paths.distinct().size)
        assertTrue(paths.contains(listOf(0, 0, 0, 0)))
        assertTrue(paths.contains(listOf(1, 0, 1)))
    }

    @Test
    fun combinedScriptsExposeDistinctEditablePaths() {
        val formula = MathLatexParser.parse("x_i^2").asNode()
        val paths = formula.slots().map { it.path }
        assertEquals(paths.size, paths.distinct().size)
    }

}
