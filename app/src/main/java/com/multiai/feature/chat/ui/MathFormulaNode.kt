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
    data class Subscript(val base: MathFormulaNode, val index: MathFormulaNode) : MathFormulaNode
    data class Integral(val lower: MathFormulaNode?, val upper: MathFormulaNode?, val body: MathFormulaNode) : MathFormulaNode
    data class Sigma(val lower: MathFormulaNode?, val upper: MathFormulaNode?, val body: MathFormulaNode) : MathFormulaNode

    fun toLatex(): String = when (this) {
        is Text -> value
        is Sequence -> children.joinToString(separator = "") { it.toLatex() }
        is Fraction -> "\\frac{${numerator.toLatex()}}{${denominator.toLatex()}}"
        is Root -> "\\sqrt{${radicand.toLatex()}}"
        is Power -> "{${base.toLatex()}}^{${exponent.toLatex()}}"
        is Subscript -> "{${base.toLatex()}}_{${index.toLatex()}}"
        is Integral -> operatorLatex("\\int", lower, upper, body)
        is Sigma -> operatorLatex("\\sum", lower, upper, body)
    }

    fun slots(): List<FormulaSlot> = when (this) {
        is Text -> listOf(FormulaSlot("Variabel / teks", emptyList(), value))
        is Sequence -> children.flatMapIndexed { index, child ->
            child.slots().map { it.copy(path = listOf(index) + it.path) }
        }
        is Fraction -> listOf(
            FormulaSlot("Pembilang", listOf(0), numerator.toLatex()),
            FormulaSlot("Penyebut", listOf(1), denominator.toLatex()),
        ) + nestedSlots(numerator, 0) + nestedSlots(denominator, 1)
        is Root -> listOf(FormulaSlot("Isi akar", listOf(0), radicand.toLatex())) +
            nestedSlots(radicand, 0)
        is Power -> listOf(
            FormulaSlot("Basis", listOf(0), base.toLatex()),
            FormulaSlot("Pangkat", listOf(1), exponent.toLatex()),
        ) + nestedSlots(base, 0) + nestedSlots(exponent, 1)
        is Subscript -> listOf(
            FormulaSlot("Basis", listOf(0), base.toLatex()),
            FormulaSlot("Indeks bawah", listOf(1), index.toLatex()),
        ) + nestedSlots(base, 0) + nestedSlots(index, 1)
        is Integral -> operatorSlots("integral", lower, upper, body)
        is Sigma -> operatorSlots("sigma", lower, upper, body)
    }

    private fun operatorSlots(
        name: String,
        lower: MathFormulaNode?,
        upper: MathFormulaNode?,
        body: MathFormulaNode,
    ): List<FormulaSlot> = buildList {
        lower?.let { add(FormulaSlot("Batas bawah $name", listOf(0), it.toLatex())); addAll(nestedSlots(it, 0)) }
        upper?.let { add(FormulaSlot("Batas atas $name", listOf(1), it.toLatex())); addAll(nestedSlots(it, 1)) }
        add(FormulaSlot(if (name == "integral") "Integran" else "Suku sigma", listOf(2), body.toLatex()))
        addAll(nestedSlots(body, 2))
    }

    private fun nestedSlots(node: MathFormulaNode, childIndex: Int): List<FormulaSlot> =
        if (node is Text) emptyList()
        else node.slots().map { it.copy(path = listOf(childIndex) + it.path) }

    private fun operatorLatex(
        command: String,
        lower: MathFormulaNode?,
        upper: MathFormulaNode?,
        body: MathFormulaNode,
    ): String = buildString {
        append(command)
        lower?.let { append("_{").append(it.toLatex()).append('}') }
        upper?.let { append("^{").append(it.toLatex()).append('}') }
        append(' ').append(body.toLatex())
    }
}

data class FormulaSlot(
    val label: String,
    val path: List<Int>,
    val value: String,
)
