package com.multiai.feature.chat.ui

/**
 * Immutable syntax tree for the formula subset supported by the composer.
 *
 * Text nodes are intentionally retained as-is. [toLatex] is the canonical
 * serialization used by the existing string-based SendMessage flow.
 */
sealed interface MathFormulaNode {
    data class Text(val value: String) : MathFormulaNode
    data class Sequence(val children: List<MathFormulaNode>) : MathFormulaNode
    data class Fraction(val numerator: MathFormulaNode, val denominator: MathFormulaNode) : MathFormulaNode
    data class Root(val radicand: MathFormulaNode) : MathFormulaNode
    data class Power(val base: MathFormulaNode, val exponent: MathFormulaNode) : MathFormulaNode
    data class Integral(val lower: MathFormulaNode?, val upper: MathFormulaNode?, val body: MathFormulaNode) : MathFormulaNode
    data class Sigma(val lower: MathFormulaNode?, val upper: MathFormulaNode?, val body: MathFormulaNode) : MathFormulaNode

    fun toLatex(): String = when (this) {
        is Text -> value
        is Sequence -> children.joinToString(separator = "") { it.toLatex() }
        is Fraction -> "\\frac{${numerator.toLatex()}}{${denominator.toLatex()}}"
        is Root -> "\\sqrt{${radicand.toLatex()}}"
        is Power -> "{${base.toLatex()}}^{${exponent.toLatex()}}"
        is Integral -> buildString {
            append("\\int")
            lower?.let { append("_{").append(it.toLatex()).append('}') }
            upper?.let { append("^{").append(it.toLatex()).append('}') }
            append(" ").append(body.toLatex())
        }
        is Sigma -> buildString {
            append("\\sum")
            lower?.let { append("_{").append(it.toLatex()).append('}') }
            upper?.let { append("^{").append(it.toLatex()).append('}') }
            append(" ").append(body.toLatex())
        }
    }

    fun slots(): List<FormulaSlot> = when (this) {
        is Text -> emptyList()
        is Sequence -> children.flatMapIndexed { index, child ->
            child.slots().map { it.copy(path = listOf(index) + it.path) }
        }
        is Fraction -> listOf(
            FormulaSlot("numerator", listOf(0), numerator.toLatex()),
            FormulaSlot("denominator", listOf(1), denominator.toLatex()),
        )
        is Root -> listOf(FormulaSlot("radicand", listOf(0), radicand.toLatex()))
        is Power -> listOf(
            FormulaSlot("base", listOf(0), base.toLatex()),
            FormulaSlot("exponent", listOf(1), exponent.toLatex()),
        )
        is Integral -> listOfNotNull(
            lower?.let { FormulaSlot("lower bound", listOf(0), it.toLatex()) },
            upper?.let { FormulaSlot("upper bound", listOf(1), it.toLatex()) },
            FormulaSlot("integrand", listOf(2), body.toLatex()),
        )
        is Sigma -> listOfNotNull(
            lower?.let { FormulaSlot("lower bound", listOf(0), it.toLatex()) },
            upper?.let { FormulaSlot("upper bound", listOf(1), it.toLatex()) },
            FormulaSlot("summand", listOf(2), body.toLatex()),
        )
    }
}

data class FormulaSlot(
    val label: String,
    val path: List<Int>,
    val value: String,
)
