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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Inline visual rendering of a formula with editable slots.
 * Tapping a structural part selects and focuses its corresponding value field.
 */
@Composable
fun MathFormulaInput(
    node: MathFormulaNode,
    onNodeChange: (MathFormulaNode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val slots = remember(node) { node.slots() }
    val focusRequesters = remember(slots) { slots.map { FocusRequester() } }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MathFormulaPreview(label = "Rumus visual") {
            FormulaVisual(
                node = node,
                path = emptyList(),
                slots = slots,
                onSlotSelected = { index -> focusRequesters.getOrNull(index)?.requestFocus() },
            )
        }

        if (slots.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                slots.forEachIndexed { index, slot ->
                    OutlinedTextField(
                        value = slot.value,
                        onValueChange = { changed ->
                            onNodeChange(
                                node.replaceSlot(
                                    slot.path,
                                    MathLatexParser.parse(changed).asNode(),
                                ),
                            )
                        },
                        label = { Text(slot.label) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequesters[index])
                            .testTag("math_slot_$index"),
                    )
                }
            }
        }
    }
}

@Composable
fun MathFormulaDisplay(
    node: MathFormulaNode,
    modifier: Modifier = Modifier,
) {
    FormulaVisual(
        node = node,
        path = emptyList(),
        slots = emptyList(),
        onSlotSelected = {},
    )
}

@Composable
private fun FormulaVisual(
    node: MathFormulaNode,
    path: List<Int>,
    slots: List<FormulaSlot>,
    onSlotSelected: (Int) -> Unit,
) {
    val slotIndex = slots.indexOfFirst { it.path == path }
    Box(
        modifier = Modifier.clickable(enabled = slotIndex >= 0) {
            if (slotIndex >= 0) onSlotSelected(slotIndex)
        },
    ) {
        when (node) {
            is MathFormulaNode.Text -> {
                Text(
                    node.value.ifEmpty { "□" },
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
            is MathFormulaNode.Sequence -> Row(verticalAlignment = Alignment.CenterVertically) {
                node.children.forEachIndexed { index, child ->
                    FormulaVisual(child, path + index, slots, onSlotSelected)
                }
            }
            is MathFormulaNode.Fraction -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                FormulaVisual(node.numerator, path + 0, slots, onSlotSelected)
                Box(
                    Modifier
                        .padding(vertical = 2.dp)
                        .fillMaxWidth(0.8f)
                        .background(MaterialTheme.colorScheme.onSurface),
                )
                FormulaVisual(node.denominator, path + 1, slots, onSlotSelected)
            }
            is MathFormulaNode.Root -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("√", style = MaterialTheme.typography.headlineSmall)
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Box(Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
                        FormulaVisual(node.radicand, path + 0, slots, onSlotSelected)
                    }
                }
            }
            is MathFormulaNode.Power -> Row(verticalAlignment = Alignment.Top) {
                FormulaVisual(node.base, path + 0, slots, onSlotSelected)
                Box(Modifier.padding(start = 1.dp)) {
                    FormulaVisual(node.exponent, path + 1, slots, onSlotSelected)
                }
            }
            is MathFormulaNode.Subscript -> Row(verticalAlignment = Alignment.Bottom) {
                FormulaVisual(node.base, path + 0, slots, onSlotSelected)
                Box(Modifier.padding(start = 1.dp, bottom = 1.dp)) {
                    FormulaVisual(node.index, path + 1, slots, onSlotSelected)
                }
            }
            is MathFormulaNode.Scripts -> Row(verticalAlignment = Alignment.CenterVertically) {
                FormulaVisual(node.base, path + 0, slots, onSlotSelected)
                Column(
                    modifier = Modifier.padding(start = 1.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                ) {
                    node.superscript?.let {
                        FormulaVisual(it, path + 1, slots, onSlotSelected)
                    }
                    node.subscript?.let {
                        FormulaVisual(it, path + 2, slots, onSlotSelected)
                    }
                }
            }
            is MathFormulaNode.Integral -> OperatorVisual(
                symbol = "∫",
                lower = node.lower,
                upper = node.upper,
                body = node.body,
                path = path,
                slots = slots,
                onSlotSelected = onSlotSelected,
            )
            is MathFormulaNode.Sigma -> OperatorVisual(
                symbol = "∑",
                lower = node.lower,
                upper = node.upper,
                body = node.body,
                path = path,
                slots = slots,
                onSlotSelected = onSlotSelected,
            )
        }
    }
}

@Composable
private fun OperatorVisual(
    symbol: String,
    lower: MathFormulaNode?,
    upper: MathFormulaNode?,
    body: MathFormulaNode,
    path: List<Int>,
    slots: List<FormulaSlot>,
    onSlotSelected: (Int) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            upper?.let {
                FormulaVisual(it, path + 1, slots, onSlotSelected)
            }
            Text(symbol, style = MaterialTheme.typography.headlineMedium)
            lower?.let {
                FormulaVisual(it, path + 0, slots, onSlotSelected)
            }
        }
        FormulaVisual(body, path + 2, slots, onSlotSelected)
    }
}

private fun MathFormulaNode.replaceSlot(
    path: List<Int>,
    replacement: MathFormulaNode,
): MathFormulaNode {
    if (path.isEmpty()) return replacement
    val head = path.first()
    val tail = path.drop(1)
    return when (this) {
        is MathFormulaNode.Text -> replacement
        is MathFormulaNode.Sequence -> copy(
            children = children.mapIndexed { index, child ->
                if (index == head) child.replaceSlot(tail, replacement) else child
            },
        )
        is MathFormulaNode.Fraction -> when (head) {
            0 -> copy(numerator = numerator.replaceSlot(tail, replacement))
            1 -> copy(denominator = denominator.replaceSlot(tail, replacement))
            else -> this
        }
        is MathFormulaNode.Root -> if (head == 0) {
            copy(radicand = radicand.replaceSlot(tail, replacement))
        } else {
            this
        }
        is MathFormulaNode.Power -> when (head) {
            0 -> copy(base = base.replaceSlot(tail, replacement))
            1 -> copy(exponent = exponent.replaceSlot(tail, replacement))
            else -> this
        }
        is MathFormulaNode.Subscript -> when (head) {
            0 -> copy(base = base.replaceSlot(tail, replacement))
            1 -> copy(index = index.replaceSlot(tail, replacement))
            else -> this
        }
        is MathFormulaNode.Scripts -> when (head) {
            0 -> copy(base = base.replaceSlot(tail, replacement))
            1 -> copy(superscript = superscript?.replaceSlot(tail, replacement))
            2 -> copy(subscript = subscript?.replaceSlot(tail, replacement))
            else -> this
        }
        is MathFormulaNode.Integral -> copy(
            lower = if (head == 0) lower?.replaceSlot(tail, replacement) else lower,
            upper = if (head == 1) upper?.replaceSlot(tail, replacement) else upper,
            body = if (head == 2) body.replaceSlot(tail, replacement) else body,
        )
        is MathFormulaNode.Sigma -> copy(
            lower = if (head == 0) lower?.replaceSlot(tail, replacement) else lower,
            upper = if (head == 1) upper?.replaceSlot(tail, replacement) else upper,
            body = if (head == 2) body.replaceSlot(tail, replacement) else body,
        )
    }
}
