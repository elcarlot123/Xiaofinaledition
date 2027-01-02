package com.multiai.feature.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Inline visual rendering of a formula with editable slots.
 * Empty slots remain editable; tapping a slot focuses its corresponding value field.
 */
@Composable
fun MathFormulaInput(
    node: MathFormulaNode,
    onNodeChange: (MathFormulaNode) -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeSlot by remember(node) { mutableStateOf(0) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MathFormulaPreview(label = "Rumus visual") {
            FormulaVisual(node = node, onSlotSelected = { activeSlot = it })
        }
        val slots = node.slots()
        if (slots.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                slots.forEachIndexed { index, slot ->
                    OutlinedTextField(
                        value = slot.value,
                        onValueChange = { changed ->
                            onNodeChange(node.replaceSlot(slot.path, MathLatexParser.parse(changed).asNode()))
                        },
                        label = { Text(slot.label) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("math_slot_${index}"),
                    )
                }
            }
        }
    }
}

@Composable
private fun FormulaVisual(
    node: MathFormulaNode,
    onSlotSelected: (Int) -> Unit,
) {
    when (node) {
        is MathFormulaNode.Text -> Text(node.value.ifEmpty { "□" }, style = MaterialTheme.typography.headlineSmall)
        is MathFormulaNode.Sequence -> Row(verticalAlignment = Alignment.CenterVertically) {
            node.children.forEach { FormulaVisual(it, onSlotSelected) }
        }
        is MathFormulaNode.Fraction -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            FormulaVisual(node.numerator, onSlotSelected)
            Box(Modifier.padding(vertical = 2.dp).fillMaxWidth(0.8f).background(MaterialTheme.colorScheme.onSurface))
            FormulaVisual(node.denominator, onSlotSelected)
        }
        is MathFormulaNode.Root -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text("√", style = MaterialTheme.typography.headlineSmall)
            Surface(shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Box(Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
                    FormulaVisual(node.radicand, onSlotSelected)
                }
            }
        }
        is MathFormulaNode.Power -> Row(verticalAlignment = Alignment.Top) {
            FormulaVisual(node.base, onSlotSelected)
            Box(Modifier.padding(start = 1.dp)) {
                Text(node.exponent.toLatex(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            }
        }
        is MathFormulaNode.Integral -> OperatorVisual("∫", node.lower, node.upper, node.body, onSlotSelected)
        is MathFormulaNode.Sigma -> OperatorVisual("∑", node.lower, node.upper, node.body, onSlotSelected)
    }
}

@Composable
private fun OperatorVisual(
    symbol: String,
    lower: MathFormulaNode?,
    upper: MathFormulaNode?,
    body: MathFormulaNode,
    onSlotSelected: (Int) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            upper?.let { Text(it.toLatex(), style = MaterialTheme.typography.labelSmall) }
            Text(symbol, style = MaterialTheme.typography.headlineMedium)
            lower?.let { Text(it.toLatex(), style = MaterialTheme.typography.labelSmall) }
        }
        FormulaVisual(body, onSlotSelected)
    }
}

private fun MathFormulaNode.replaceSlot(path: List<Int>, replacement: MathFormulaNode): MathFormulaNode {
    if (path.isEmpty()) return replacement
    val head = path.first()
    val tail = path.drop(1)
    return when (this) {
        is MathFormulaNode.Text -> replacement
        is MathFormulaNode.Sequence -> copy(children = children.mapIndexed { i, child ->
            if (i == head) child.replaceSlot(tail, replacement) else child
        })
        is MathFormulaNode.Fraction -> if (head == 0) copy(numerator = numerator.replaceSlot(tail, replacement))
            else copy(denominator = denominator.replaceSlot(tail, replacement))
        is MathFormulaNode.Root -> copy(radicand = radicand.replaceSlot(tail, replacement))
        is MathFormulaNode.Power -> if (head == 0) copy(base = base.replaceSlot(tail, replacement))
            else copy(exponent = exponent.replaceSlot(tail, replacement))
        is MathFormulaNode.Integral -> copy(
            lower = if (head == 0) replacement else lower,
            upper = if (head == 1) replacement else upper,
            body = if (head == 2) body.replaceSlot(tail, replacement) else body,
        )
        is MathFormulaNode.Sigma -> copy(
            lower = if (head == 0) replacement else lower,
            upper = if (head == 1) replacement else upper,
            body = if (head == 2) body.replaceSlot(tail, replacement) else body,
        )
    }
}
