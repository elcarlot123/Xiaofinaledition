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
    data class Scripts(
        val base: MathFormulaNode,
        val superscript: MathFormulaNode?,
        val subscript: MathFormulaNode?,
    ) : MathFormulaNode
    data class Integral(val lower: MathFormulaNode?, val upper: MathFormulaNode?, val body: MathFormulaNode) : MathFormulaNode
    data class Sigma(val lower: MathFormulaNode?, val upper: MathFormulaNode?, val body: MathFormulaNode) : MathFormulaNode

    fun toLatex(): String = when (this) {
        is Text -> value
        is Sequence -> children.joinToString(separator = "") { it.toLatex() }
        is Fraction -> "\\frac{${numerator.toLatex()}}{${denominator.toLatex()}}"
        is Root -> "\\sqrt{${radicand.toLatex()}}"
        is Power -> "{${base.toLatex()}}^{${exponent.toLatex()}}"
        is Subscript -> "{${base.toLatex()}}_{${index.toLatex()}}"
        is Scripts -> buildString {
            append("{").append(base.toLatex()).append("}")
            superscript?.let { append("^{").append(it.toLatex()).append("}") }
            subscript?.let { append("_{").append(it.toLatex()).append("}") }
        }
        is Integral -> operatorLatex("\\int", lower, upper, body)
        is Sigma -> operatorLatex("\\sum", lower, upper, body)
    }

    fun slots(): List<FormulaSlot> = when (this) {
        is Text -> listOf(FormulaSlot("Variabel / teks", emptyList(), value))
        is Sequence -> children.flatMapIndexed { index, child ->
            child.slots().map { it.copy(path = listOf(index) + it.path) }
        }
        is Fraction -> nestedSlots(numerator, 0, "Pembilang") +
            nestedSlots(denominator, 1, "Penyebut")
        is Root -> nestedSlots(radicand, 0, "Isi akar")
        is Power -> nestedSlots(base, 0, "Basis") +
            nestedSlots(exponent, 1, "Pangkat")
        is Subscript -> nestedSlots(base, 0, "Basis") +
            nestedSlots(index, 1, "Indeks bawah")
        is Scripts -> nestedSlots(base, 0, "Basis") +
            (superscript?.let { nestedSlots(it, 1, "Pangkat") } ?: emptyList()) +
            (subscript?.let { nestedSlots(it, 2, "Indeks bawah") } ?: emptyList())
        is Integral -> operatorSlots("integral", lower, upper, body)
        is Sigma -> operatorSlots("sigma", lower, upper, body)
    }

    private fun operatorSlots(
        name: String,
        lower: MathFormulaNode?,
        upper: MathFormulaNode?,
        body: MathFormulaNode,
    ): List<FormulaSlot> = buildList {
        lower?.let { addAll(nestedSlots(it, 0, "Batas bawah $name")) }
        upper?.let { addAll(nestedSlots(it, 1, "Batas atas $name")) }
        addAll(nestedSlots(body, 2, if (name == "integral") "Integran" else "Suku sigma"))
    }

    private fun nestedSlots(
        node: MathFormulaNode,
        childIndex: Int,
        label: String,
    ): List<FormulaSlot> = node.slots().map { slot ->
        slot.copy(
            label = if (slot.path.isEmpty()) label else "$label / ${slot.label}",
            path = listOf(childIndex) + slot.path,
        )
    }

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
