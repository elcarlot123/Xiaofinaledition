package com.multiai.feature.chat.ui

/**
 * Immutable state for mixed plain-text and formula content in the chat composer.
 * The public composer value remains a String for compatibility with the existing
 * send pipeline; nodes are the editable in-memory representation.
 */
data class MathComposerState(
    val nodes: List<MathComposerNode> = emptyList(),
    val selection: Int = 0
) {
    val serializedText: String
        get() = MathLatexParser.serialize(nodes)

    fun replaceText(value: String): MathComposerState =
        copy(nodes = MathLatexParser.parse(value), selection = value.length)

    fun updateTextNode(index: Int, value: String): MathComposerState {
        if (index !in nodes.indices || nodes[index] !is MathComposerNode.Text) return this
        return copy(nodes = nodes.toMutableList().also {
            it[index] = MathComposerNode.Text(value)
        })
    }

    fun updateFormula(index: Int, formula: MathFormula): MathComposerState {
        if (index !in nodes.indices || nodes[index] !is MathComposerNode.Formula) return this
        return copy(nodes = nodes.toMutableList().also {
            it[index] = MathComposerNode.Formula(formula)
        })
    }

    companion object {
        fun fromText(value: String): MathComposerState =
            MathComposerState(nodes = MathLatexParser.parse(value), selection = value.length)
    }
}
