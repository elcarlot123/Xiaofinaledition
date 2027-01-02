package com.multiai.feature.chat.ui

/**
 * A draft is an ordered sequence of plain text and structured formulas.
 * The serialized form stays compatible with the app's existing String composer.
 */
data class MathComposerState(
    val blocks: List<MathComposerBlock> = emptyList(),
    val selectedFormulaId: String? = null,
) {
    val plainText: String
        get() = blocks.joinToString(separator = "") { it.toSerializedText() }

    fun insertText(text: String): MathComposerState =
        if (text.isEmpty()) this else copy(blocks = blocks + MathComposerBlock.Text(text))

    fun insertFormula(formula: MathFormulaNode): MathComposerState =
        copy(blocks = blocks + MathComposerBlock.Formula(formula))

    fun selectFormula(id: String?): MathComposerState =
        copy(selectedFormulaId = id)

    fun updateFormula(id: String, transform: (MathFormulaNode) -> MathFormulaNode): MathComposerState =
        copy(blocks = blocks.map { block ->
            if (block is MathComposerBlock.Formula && block.id == id) {
                block.copy(node = transform(block.node))
            } else block
        })

    fun serialize(): String = plainText

    companion object {
        fun fromPlainText(text: String): MathComposerState =
            if (text.isEmpty()) MathComposerState()
            else MathComposerState(listOf(MathComposerBlock.Text(text)))
    }
}

sealed interface MathComposerBlock {
    fun toSerializedText(): String

    data class Text(val value: String) : MathComposerBlock {
        override fun toSerializedText(): String = value
    }

    data class Formula(
        val node: MathFormulaNode,
        val id: String = "formula-${nextFormulaId()}",
    ) : MathComposerBlock {
        override fun toSerializedText(): String = "$${node.toLatex()}$"
    }
}

private var formulaCounter: Long = 0L

@Synchronized
private fun nextFormulaId(): Long = ++formulaCounter


/**
 * Appends one inline formula to the existing draft without discarding typed text.
 * The app's current send contract remains a single Markdown-compatible String.
 */
fun appendFormulaToComposerText(currentText: String, formulaLatex: String): String {
    if (formulaLatex.isBlank()) return currentText
    val inlineFormula = "\$" + formulaLatex + "\$"
    if (currentText.isBlank()) return inlineFormula
    val separator = if (currentText.last().isWhitespace()) "" else " "
    return currentText + separator + inlineFormula
}
