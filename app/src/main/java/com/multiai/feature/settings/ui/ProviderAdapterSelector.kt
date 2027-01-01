package com.multiai.feature.settings.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

internal const val DEFAULT_ADAPTER_TYPE = "openai_compatible"

private val ADAPTER_LABELS = listOf(
    DEFAULT_ADAPTER_TYPE to "OpenAI-compatible (…/v1)",
    "gemini_native" to "Gemini native (…/v1beta)",
    "claude_native" to "Claude native (…/v1)",
)

@Composable
internal fun ProviderAdapterSelector(
    selected: String,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Adapter: " + (ADAPTER_LABELS.firstOrNull { it.first == selected }?.second ?: selected))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            ADAPTER_LABELS.forEach { (type, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        onSelected(type)
                        expanded = false
                    },
                )
            }
        }
    }
}
