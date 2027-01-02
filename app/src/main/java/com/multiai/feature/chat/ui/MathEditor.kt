package com.multiai.feature.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Visual formula editor. Users edit structural slots, never a raw LaTeX source field.
 * The resulting LaTeX is emitted only when the user inserts the formula.
 */
@Composable
fun MathEditor(
    onInsertFormula: (latex: String) -> Unit,
    initialNode: MathFormulaNode? = null,
    modifier: Modifier = Modifier,
) {
    var node by remember(initialNode) {
        mutableStateOf(initialNode ?: MathLatexParser.parse("\\frac{a+b}{c}").asNode())
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Editor Matematika",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "Pilih bentuk rumus, lalu ketuk bagian rumus untuk mengedit slotnya.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TemplateButton("Pecahan", node.toLatex() == "\\frac{a+b}{c}") {
                node = parseTemplate("\\frac{a+b}{c}")
            }
            TemplateButton("Pangkat", node is MathFormulaNode.Power) {
                node = parseTemplate("x^{2}")
            }
            TemplateButton("Subskrip", node is MathFormulaNode.Subscript) {
                node = parseTemplate("x_{i}")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TemplateButton("Akar", node is MathFormulaNode.Root) {
                node = parseTemplate("\\sqrt{x+1}")
            }
            TemplateButton("Integral", node is MathFormulaNode.Integral) {
                node = parseTemplate("\\int_{0}^{1}x")
            }
            TemplateButton("Sigma", node is MathFormulaNode.Sigma) {
                node = parseTemplate("\\sum_{i=1}^{n}i")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TemplateButton("Variabel", node is MathFormulaNode.Text) {
                node = parseTemplate("x")
            }
            TemplateButton("Teks + rumus", node is MathFormulaNode.Sequence) {
                node = parseTemplate("Luas = \\frac{p}{l}")
            }
        }

        MathFormulaInput(
            node = node,
            onNodeChange = { node = it },
        )

        Button(
            onClick = { onInsertFormula(node.toLatex()) },
            enabled = node.toLatex().isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Masukkan rumus ke pesan")
        }
    }
}

@Composable
private fun RowScope.TemplateButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    if (selected) {
        Button(onClick = onClick, modifier = Modifier.weight(1f)) {
            Text(label)
        }
    } else {
        TextButton(onClick = onClick, modifier = Modifier.weight(1f)) {
            Text(label)
        }
    }
}

private fun parseTemplate(latex: String): MathFormulaNode =
    MathLatexParser.parse(latex).asNode()
