package com.multiai.feature.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Inline mixed-content input. Pasted LaTeX is parsed immediately and displayed
 * as editable formula slots while ordinary text remains editable in place.
 *
 * [value] and [onValueChange] deliberately keep the existing String contract so
 * ChatScreen and the current message-send serialization do not need to change.
 */
@Composable
fun MathFormulaInput(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = ""
) {
    val state = remember(value) { MathComposerState.fromText(value) }
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (state.nodes.isEmpty()) {
            BasicTextField(
                value = value,
                onValueChange = { onValueChange(MathLatexParser.serialize(MathLatexParser.parse(it))) },
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                decorationBox = { inner ->
                    if (value.isEmpty() && placeholder.isNotEmpty()) {
                        androidx.compose.material3.Text(
                            text = placeholder,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    inner()
                }
            )
        } else {
            state.nodes.forEachIndexed { index, node ->
                when (node) {
                    is MathComposerNode.Text -> BasicTextField(
                        value = node.value,
                        onValueChange = { edited ->
                            val updated = state.updateTextNode(index, edited)
                            onValueChange(updated.serializedText)
                        },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                    is MathComposerNode.Formula -> MathFormulaNode(
                        formula = node.value,
                        onFormulaChange = { formula ->
                            onValueChange(state.updateFormula(index, formula).serializedText)
                        }
                    )
                }
            }
        }
    }
}
