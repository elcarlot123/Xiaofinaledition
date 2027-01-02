package com.multiai.feature.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * A visually stacked fraction with independently editable numerator and denominator.
 *
 * The editor keeps the two slots as plain text. [MathEditor] serializes the complete
 * structure to LaTeX when the user inserts the formula into the composer.
 */
@Composable
fun MathFraction(
    numerator: String,
    denominator: String,
    onNumeratorChange: (String) -> Unit,
    onDenominatorChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = numerator.ifBlank { " " },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )

        Spacer(
            modifier = Modifier
                .width(144.dp)
                .height(1.dp)
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)),
        )

        Text(
            text = denominator.ifBlank { " " },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )

        OutlinedTextField(
            value = numerator,
            onValueChange = onNumeratorChange,
            label = { Text("Pembilang") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = denominator,
            onValueChange = onDenominatorChange,
            label = { Text("Penyebut") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
