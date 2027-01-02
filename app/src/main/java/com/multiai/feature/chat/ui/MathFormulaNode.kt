package com.multiai.feature.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp

/**
 * Renders a formula as visual structure and exposes its parts as directly
 * editable fields. Updating a slot preserves the surrounding formula structure.
 */
@Composable
fun MathFormulaNode(
    formula: MathFormula,
    onFormulaChange: (MathFormula) -> Unit,
    modifier: Modifier = Modifier
) {
    val slotStyle = MaterialTheme.typography.bodyLarge
    when (formula) {
        is MathFormula.Fraction -> Column(
            modifier = modifier.padding(horizontal = 4.dp),
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            FormulaSlot(formula.numerator, { onFormulaChange(formula.copy(numerator = it)) }, slotStyle)
            Text("────────", style = MaterialTheme.typography.bodySmall)
            FormulaSlot(formula.denominator, { onFormulaChange(formula.copy(denominator = it)) }, slotStyle)
        }
        is MathFormula.Root -> Row(modifier = modifier, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("√(", style = slotStyle)
            FormulaSlot(formula.radicand, { onFormulaChange(formula.copy(radicand = it)) }, slotStyle)
            Text(")", style = slotStyle)
        }
        is MathFormula.Script -> Row(modifier = modifier, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            FormulaSlot(formula.base, { onFormulaChange(formula.copy(base = it)) }, slotStyle)
            formula.subscript?.let {
                FormulaSlot(it, { onFormulaChange(formula.copy(subscript = it)) }, MaterialTheme.typography.labelSmall)
            }
            formula.exponent?.let {
                FormulaSlot(it, { onFormulaChange(formula.copy(exponent = it)) }, MaterialTheme.typography.labelSmall)
            }
        }
        is MathFormula.Integral -> Row(modifier = modifier, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("∫", style = slotStyle)
            formula.lower?.let { FormulaSlot(it, { onFormulaChange(formula.copy(lower = it)) }, MaterialTheme.typography.labelSmall) }
            formula.upper?.let { FormulaSlot(it, { onFormulaChange(formula.copy(upper = it)) }, MaterialTheme.typography.labelSmall) }
            FormulaSlot(formula.integrand, { onFormulaChange(formula.copy(integrand = it)) }, slotStyle)
            Text(" dx", style = slotStyle)
        }
        is MathFormula.Summation -> Row(modifier = modifier, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Σ", style = slotStyle)
            formula.lower?.let { FormulaSlot(it, { onFormulaChange(formula.copy(lower = it)) }, MaterialTheme.typography.labelSmall) }
            formula.upper?.let { FormulaSlot(it, { onFormulaChange(formula.copy(upper = it)) }, MaterialTheme.typography.labelSmall) }
            FormulaSlot(formula.term, { onFormulaChange(formula.copy(term = it)) }, slotStyle)
        }
        is MathFormula.Raw -> FormulaSlot(formula.latex, { onFormulaChange(MathFormula.Raw(it)) }, slotStyle)
    }
}

@Composable
private fun FormulaSlot(
    value: String,
    onValueChange: (String) -> Unit,
    textStyle: TextStyle
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        textStyle = textStyle.copy(color = MaterialTheme.colorScheme.onSurface),
        singleLine = true,
        modifier = Modifier.padding(horizontal = 2.dp, vertical = 1.dp)
    )
}
