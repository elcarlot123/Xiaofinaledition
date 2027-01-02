package com.multiai.feature.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/**
 * Standalone structured math editor prototype.
 *
 * This component is intentionally not connected to CapsuleComposer yet.
 * It edits a mathematical structure and reports its LaTeX source through
 * [onLatexChange], for composer integration in a later step.
 */
@Composable
fun MathEditor(
    onLatexChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var structure by remember { mutableStateOf(MathStructure.FRACTION) }
    var base by remember { mutableStateOf("x") }
    var numerator by remember { mutableStateOf("a+b") }
    var denominator by remember { mutableStateOf("c") }
    var upper by remember { mutableStateOf("2") }
    var lower by remember { mutableStateOf("i=1") }
    var rootContent by remember { mutableStateOf("x+1") }

    val latex = remember(structure, base, numerator, denominator, upper, lower, rootContent) {
        when (structure) {
            MathStructure.FRACTION -> "\\frac{$numerator}{$denominator}"
            MathStructure.POWER -> "{$base}^{$upper}"
            MathStructure.SUBSCRIPT -> "{$base}_{$lower}"
            MathStructure.ROOT -> "\\sqrt{$rootContent}"
            MathStructure.INTEGRAL -> "\\int {$base} \\, d x"
            MathStructure.SIGMA -> "\\sum_{$lower}^{$upper} {$base}"
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Math editor",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            StructureButton("Fraction", structure == MathStructure.FRACTION) {
                structure = MathStructure.FRACTION
            }
            StructureButton("Power", structure == MathStructure.POWER) {
                structure = MathStructure.POWER
            }
            StructureButton("Index", structure == MathStructure.SUBSCRIPT) {
                structure = MathStructure.SUBSCRIPT
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            StructureButton("Root", structure == MathStructure.ROOT) {
                structure = MathStructure.ROOT
            }
            StructureButton("Integral", structure == MathStructure.INTEGRAL) {
                structure = MathStructure.INTEGRAL
            }
            StructureButton("Sigma", structure == MathStructure.SIGMA) {
                structure = MathStructure.SIGMA
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            shape = MaterialTheme.shapes.medium,
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "Visual structure preview",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                when (structure) {
                    MathStructure.FRACTION -> MathFraction(
                        numerator = numerator,
                        denominator = denominator,
                        onNumeratorChange = { numerator = it },
                        onDenominatorChange = { denominator = it },
                    )
                    MathStructure.POWER -> Row(verticalAlignment = Alignment.Top) {
                        Text(base, style = MaterialTheme.typography.headlineSmall)
                        Text(upper, style = MaterialTheme.typography.labelSmall)
                    }
                    MathStructure.SUBSCRIPT -> Row(verticalAlignment = Alignment.Bottom) {
                        Text(base, style = MaterialTheme.typography.headlineSmall)
                        Text(lower, style = MaterialTheme.typography.labelSmall)
                    }
                    MathStructure.ROOT -> Text("√($rootContent)", style = MaterialTheme.typography.headlineSmall)
                    MathStructure.INTEGRAL -> Text("∫ $base dx", style = MaterialTheme.typography.headlineSmall)
                    MathStructure.SIGMA -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(upper, style = MaterialTheme.typography.labelSmall)
                        Text("∑ $base", style = MaterialTheme.typography.headlineSmall)
                        Text(lower, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        when (structure) {
            MathStructure.FRACTION -> Unit
            MathStructure.POWER -> {
                MathSlotField("Base", base, { base = it })
                MathSlotField("Exponent", upper, { upper = it })
            }
            MathStructure.SUBSCRIPT -> {
                MathSlotField("Base", base, { base = it })
                MathSlotField("Subscript", lower, { lower = it })
            }
            MathStructure.ROOT -> MathSlotField("Expression inside root", rootContent, { rootContent = it })
            MathStructure.INTEGRAL -> MathSlotField("Integrand", base, { base = it })
            MathStructure.SIGMA -> {
                MathSlotField("Summand", base, { base = it })
                MathSlotField("Lower bound", lower, { lower = it })
                MathSlotField("Upper bound", upper, { upper = it })
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.small,
        ) {
            Text(
                text = latex,
                modifier = Modifier.fillMaxWidth().padding(10.dp),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        Button(
            onClick = { onLatexChange(latex) },
            modifier = Modifier.align(Alignment.End),
        ) {
            Text("Insert formula")
        }
    }
}

@Composable
private fun RowScope.StructureButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    if (selected) {
        Button(onClick = onClick, modifier = Modifier.weight(1f)) { Text(label) }
    } else {
        TextButton(onClick = onClick, modifier = Modifier.weight(1f)) { Text(label) }
    }
}

@Composable
private fun MathSlotField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

private enum class MathStructure {
    FRACTION,
    POWER,
    SUBSCRIPT,
    ROOT,
    INTEGRAL,
    SIGMA,
}
