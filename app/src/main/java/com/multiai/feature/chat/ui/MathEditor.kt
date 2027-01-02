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
 * Standalone visual math editor.
 *
 * The user edits visual math slots only. LaTeX is generated internally when
 * [onInsertFormula] is invoked; the LaTeX source is never shown in this UI.
 *
 * The callback is intended to be connected to the Chat Composer in a later
 * integration change. This component does not modify or depend on Composer.
 */
@Composable
fun MathEditor(
    onInsertFormula: (latex: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var structure by remember { mutableStateOf(MathStructure.FRACTION) }
    var base by remember { mutableStateOf("x") }
    var numerator by remember { mutableStateOf("a+b") }
    var denominator by remember { mutableStateOf("c") }
    var exponent by remember { mutableStateOf("2") }
    var subscript by remember { mutableStateOf("i") }
    var rootContent by remember { mutableStateOf("x+1") }
    var lowerBound by remember { mutableStateOf("i=1") }
    var upperBound by remember { mutableStateOf("n") }

    val formulaLatex = remember(
        structure, base, numerator, denominator, exponent,
        subscript, rootContent, lowerBound, upperBound,
    ) {
        structure.toLatex(
            base = base,
            numerator = numerator,
            denominator = denominator,
            exponent = exponent,
            subscript = subscript,
            rootContent = rootContent,
            lowerBound = lowerBound,
            upperBound = upperBound,
        )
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

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            StructureButton("Pecahan", structure == MathStructure.FRACTION) {
                structure = MathStructure.FRACTION
            }
            StructureButton("Pangkat", structure == MathStructure.POWER) {
                structure = MathStructure.POWER
            }
            StructureButton("Indeks", structure == MathStructure.SUBSCRIPT) {
                structure = MathStructure.SUBSCRIPT
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            StructureButton("Akar", structure == MathStructure.ROOT) {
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
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Pratinjau rumus",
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
                        Text(exponent, style = MaterialTheme.typography.labelSmall)
                    }

                    MathStructure.SUBSCRIPT -> Row(verticalAlignment = Alignment.Bottom) {
                        Text(base, style = MaterialTheme.typography.headlineSmall)
                        Text(subscript, style = MaterialTheme.typography.labelSmall)
                    }

                    MathStructure.ROOT -> Text(
                        text = "√($rootContent)",
                        style = MaterialTheme.typography.headlineSmall,
                    )

                    MathStructure.INTEGRAL -> Text(
                        text = "∫ $base dx",
                        style = MaterialTheme.typography.headlineSmall,
                    )

                    MathStructure.SIGMA -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(upperBound, style = MaterialTheme.typography.labelSmall)
                        Text("∑ $base", style = MaterialTheme.typography.headlineSmall)
                        Text(lowerBound, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        when (structure) {
            MathStructure.FRACTION -> Unit

            MathStructure.POWER -> {
                MathSlotField("Basis", base) { base = it }
                MathSlotField("Pangkat", exponent) { exponent = it }
            }

            MathStructure.SUBSCRIPT -> {
                MathSlotField("Basis", base) { base = it }
                MathSlotField("Indeks bawah", subscript) { subscript = it }
            }

            MathStructure.ROOT -> MathSlotField("Isi akar", rootContent) {
                rootContent = it
            }

            MathStructure.INTEGRAL -> MathSlotField("Fungsi yang diintegralkan", base) {
                base = it
            }

            MathStructure.SIGMA -> {
                MathSlotField("Suku", base) { base = it }
                MathSlotField("Batas bawah", lowerBound) { lowerBound = it }
                MathSlotField("Batas atas", upperBound) { upperBound = it }
            }
        }

        Button(
            onClick = { onInsertFormula(formulaLatex) },
            modifier = Modifier.align(Alignment.End),
        ) {
            Text("Masukkan rumus")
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
        Button(onClick = onClick, modifier = Modifier.weight(1f)) {
            Text(label)
        }
    } else {
        TextButton(onClick = onClick, modifier = Modifier.weight(1f)) {
            Text(label)
        }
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
    SIGMA;

    fun toLatex(
        base: String,
        numerator: String,
        denominator: String,
        exponent: String,
        subscript: String,
        rootContent: String,
        lowerBound: String,
        upperBound: String,
    ): String = when (this) {
        FRACTION -> "\\frac{$numerator}{$denominator}"
        POWER -> "{$base}^{$exponent}"
        SUBSCRIPT -> "{$base}_{$subscript}"
        ROOT -> "\\sqrt{$rootContent}"
        INTEGRAL -> "\\int {$base} \\, dx"
        SIGMA -> "\\sum_{$lowerBound}^{$upperBound} {$base}"
    }
}
