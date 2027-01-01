package com.multiai.feature.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.multiai.core.network.model.TenantModelMappingDto
import com.multiai.core.network.model.TenantModelResponseDto
import com.multiai.core.network.model.TenantProviderDto
import com.multiai.feature.settings.domain.TenantModelMappingRules

/** Saved model mappings: set default/fallback, enable, disable, remove, or add by hand. */
@Composable
internal fun TenantModelManagementSection(
    providers: List<TenantProviderDto>,
    models: List<TenantModelResponseDto>,
    isBusy: Boolean,
    onSave: (TenantModelMappingDto) -> Unit,
    onDelete: (String) -> Unit,
) {
    var publicId by remember { mutableStateOf("") }
    var upstreamId by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var providerId by remember { mutableStateOf<String?>(null) }
    var providerMenu by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Model tenant", style = MaterialTheme.typography.titleSmall)
        models.forEach { model ->
            val mapping = TenantModelMappingRules.toMapping(model)
            val providerName = providers.firstOrNull { it.providerId == model.providerId }?.providerName ?: "?"
            val markers = buildList {
                if (mapping.isDefault) add("Default")
                if (mapping.isFallback) add("Fallback")
                if (!mapping.isActive) add("Nonaktif")
            }
            Text(
                "${model.displayName} (${model.publicModelId}) · $providerName" +
                    if (markers.isEmpty()) "" else " · ${markers.joinToString()}",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = { onSave(mapping.copy(isDefault = true, isFallback = false, isActive = true)) },
                    enabled = !isBusy && !mapping.isDefault,
                ) { Text("Utama") }
                TextButton(
                    onClick = { onSave(mapping.copy(isFallback = true, isDefault = false, isActive = true)) },
                    enabled = !isBusy && !mapping.isFallback,
                ) { Text("Cadangan") }
                TextButton(
                    onClick = {
                        onSave(
                            if (mapping.isActive) mapping.copy(isActive = false, isDefault = false, isFallback = false)
                            else mapping.copy(isActive = true),
                        )
                    },
                    enabled = !isBusy,
                ) { Text(if (mapping.isActive) "Matikan" else "Aktifkan") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = {
                        publicId = model.publicModelId
                        upstreamId = model.upstreamModelId
                        displayName = model.displayName
                        providerId = model.providerId
                    },
                    enabled = !isBusy,
                ) { Text("Ubah") }
                TextButton(onClick = { onDelete(model.publicModelId) }, enabled = !isBusy) { Text("Hapus") }
            }
        }

        Text("Tambah / ubah model", style = MaterialTheme.typography.titleSmall)
        Box(modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { providerMenu = true }, modifier = Modifier.fillMaxWidth()) {
                Text(providers.firstOrNull { it.providerId == providerId }?.providerName ?: "Pilih provider model")
            }
            DropdownMenu(expanded = providerMenu, onDismissRequest = { providerMenu = false }) {
                providers.forEach { provider ->
                    DropdownMenuItem(
                        text = { Text(provider.providerName) },
                        onClick = {
                            providerId = provider.providerId
                            providerMenu = false
                        },
                    )
                }
            }
        }
        OutlinedTextField(
            value = publicId,
            onValueChange = { publicId = it.trim() },
            label = { Text("Public Model ID") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = upstreamId,
            onValueChange = { upstreamId = it.trim() },
            label = { Text("Upstream Model ID") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = displayName,
            onValueChange = { displayName = it },
            label = { Text("Nama tampilan") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            onClick = {
                val existing = models.firstOrNull { it.publicModelId == publicId }
                onSave(
                    TenantModelMappingDto(
                        publicModelId = publicId,
                        providerId = providerId.orEmpty(),
                        upstreamModelId = upstreamId,
                        displayName = displayName.trim(),
                        isDefault = existing?.isDefault == 1,
                        isFallback = existing?.isFallback == 1,
                        isActive = existing == null || existing.isActive == 1,
                        sortOrder = existing?.sortOrder ?: TenantModelMappingRules.nextSortOrder(models),
                    ),
                )
            },
            enabled = !isBusy && providerId != null && upstreamId.isNotBlank() && displayName.isNotBlank() &&
                publicId.matches(Regex("^[A-Za-z0-9._-]{1,80}$")),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Simpan Model") }
    }
}
