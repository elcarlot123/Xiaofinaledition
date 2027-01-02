package com.multiai.feature.settings.ui

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.multiai.core.common.result.AppResult
import com.multiai.core.designsystem.components.rainbowShimmerBorder
import com.multiai.core.network.model.TenantAdminChallengeResponse
import com.multiai.core.network.model.TenantDiscoveredModelDto
import com.multiai.core.network.model.TenantModelMappingDto
import com.multiai.core.network.model.TenantProviderDto
import com.multiai.feature.chat.presentation.TenantProviderAdminUiState
import kotlinx.coroutines.launch

@Composable
fun TenantProviderSettingsSection(
    adminTenantId: String?,
    adminProofToken: String?,
    state: TenantProviderAdminUiState,
    onRequestChallenge: suspend (tenantId: String, username: String) -> AppResult<TenantAdminChallengeResponse>,
    onVerifyChallenge: suspend (tenantId: String, challenge: TenantAdminChallengeResponse, signatureHex: String) -> AppResult<Unit>,
    onRefresh: () -> Unit,
    onCreateProvider: (providerName: String, baseUrl: String, apiToken: String, adapterType: String) -> Unit,
    onUpdateProvider: (providerId: String, providerName: String, baseUrl: String, replacementToken: String, adapterType: String) -> Unit,
    onDeleteProvider: (String) -> Unit,
    onTestProvider: (String) -> Unit,
    onDiscoverModels: (String) -> Unit,
    onSaveModel: (providerId: String, publicModelId: String, discovered: TenantDiscoveredModelDto, makeDefault: Boolean, makeFallback: Boolean) -> Unit,
    onSetProviderEnabled: (providerId: String, enabled: Boolean) -> Unit,
    onEditModel: (TenantModelMappingDto) -> Unit,
    onDeleteModel: (publicModelId: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    var tenantInput by remember(adminTenantId) { mutableStateOf(adminTenantId.orEmpty()) }
    var username by remember { mutableStateOf("") }
    var challenge by remember { mutableStateOf<TenantAdminChallengeResponse?>(null) }
    var signature by remember { mutableStateOf("") }
    var loginMessage by remember { mutableStateOf<String?>(null) }
    var loginBusy by remember { mutableStateOf(false) }

    var providerName by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("") }
    var apiToken by remember { mutableStateOf("") }
    var selectedProviderId by remember { mutableStateOf<String?>(null) }
    var providerMenuExpanded by remember { mutableStateOf(false) }
    var isEditing by remember { mutableStateOf(false) }
    var adapterType by remember { mutableStateOf(DEFAULT_ADAPTER_TYPE) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("AI Provider Tenant", style = MaterialTheme.typography.titleMedium)
            Text(
                "Provider dan model dikonfigurasi sendiri oleh Admin. Token provider hanya dikirim ke Worker dan tidak disimpan dalam APK.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (adminTenantId.isNullOrBlank() || adminProofToken.isNullOrBlank()) {
                OutlinedTextField(
                    value = tenantInput,
                    onValueChange = { tenantInput = it.trim() },
                    label = { Text("Tenant ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it.trim() },
                    label = { Text("Admin username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        scope.launch {
                            loginBusy = true
                            loginMessage = null
                            challenge = null
                            when (val result = onRequestChallenge(tenantInput, username)) {
                                is AppResult.Success -> {
                                    challenge = result.data
                                    loginMessage = "Challenge diterima. Di Xiao Generate HMAC, gunakan pesan persis: challenge HEX + tanda titik dua + nonce. Tanda tangan harus HMAC-SHA256."
                                }
                                is AppResult.Error -> loginMessage = result.message
                            }
                            loginBusy = false
                        }
                    },
                    enabled = !loginBusy && tenantInput.isNotBlank() && username.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (loginBusy) CircularProgressIndicator()
                    else Text("Minta Admin Challenge")
                }
                challenge?.let { active ->
                    Text("Challenge ID: ${active.challengeId}", style = MaterialTheme.typography.labelSmall)
                    Text("Challenge HEX", style = MaterialTheme.typography.labelSmall)
                    Text(active.challengeHex, style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                clipboard.setClipEntry(
                                    ClipEntry(
                                        ClipData.newPlainText(
                                            "Tenant admin challenge",
                                            "challenge_hex=${active.challengeHex}\nnonce=${active.nonce}",
                                        ),
                                    ),
                                )
                            }
                            loginMessage = "Pesan HMAC challenge_hex:nonce disalin."
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Salin Challenge + Nonce") }
                    Text("Nonce: ${active.nonce}", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = signature,
                        onValueChange = { signature = it.trim() },
                        label = { Text("HMAC-SHA256 signature HEX") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                loginBusy = true
                                loginMessage = null
                                when (val result = onVerifyChallenge(tenantInput, active, signature)) {
                                    is AppResult.Success -> {
                                        signature = ""
                                        challenge = null
                                        loginMessage = "Tenant Admin terverifikasi."
                                        onRefresh()
                                    }
                                    is AppResult.Error -> loginMessage = result.message
                                }
                                loginBusy = false
                            }
                        },
                        enabled = !loginBusy && signature.matches(Regex("^[0-9a-fA-F]{64}$")),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Verifikasi Tenant Admin") }
                }
                loginMessage?.let {
                    Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Tenant aktif", style = MaterialTheme.typography.labelSmall)
                        Text(adminTenantId, style = MaterialTheme.typography.titleSmall)
                    }
                    OutlinedButton(onClick = onRefresh, enabled = !state.isLoading && !state.isBusy) {
                        Text("Muat Ulang")
                    }
                }

                if (state.message != null) {
                    Text(
                        state.message,
                        color = if (state.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                Text("Provider", style = MaterialTheme.typography.titleSmall)
                var providerSelected by remember(state.providers, selectedProviderId) {
                    mutableStateOf(state.providers.firstOrNull { it.providerId == selectedProviderId })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { providerMenuExpanded = true },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(providerSelected?.providerName ?: "Pilih provider")
                    }
                    DropdownMenu(
                        expanded = providerMenuExpanded,
                        onDismissRequest = { providerMenuExpanded = false },
                    ) {
                        state.providers.forEach { provider ->
                            DropdownMenuItem(
                                text = { Text(provider.providerName) },
                                onClick = {
                                    selectedProviderId = provider.providerId
                                    providerName = provider.providerName
                                    baseUrl = provider.baseUrl
                                    adapterType = provider.adapterType
                                    apiToken = ""
                                    isEditing = true
                                    providerMenuExpanded = false
                                },
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            selectedProviderId = null
                            providerName = ""
                            baseUrl = ""
                            adapterType = DEFAULT_ADAPTER_TYPE
                            apiToken = ""
                            isEditing = false
                        },
                    ) { Text("Baru") }
                }

                OutlinedTextField(
                    value = providerName,
                    onValueChange = { providerName = it },
                    label = { Text("Provider Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                ProviderAdapterSelector(
                    selected = adapterType,
                    onSelected = { adapterType = it },
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Provider Base URL (HTTPS)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = apiToken,
                    onValueChange = { apiToken = it },
                    label = { Text(if (isEditing) "Replace API Token (kosong = pertahankan token)" else "API Token / API Key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        if (isEditing && selectedProviderId != null) {
                            onUpdateProvider(selectedProviderId!!, providerName, baseUrl, apiToken, adapterType)
                        } else {
                            onCreateProvider(providerName, baseUrl, apiToken, adapterType)
                        }
                        apiToken = ""
                    },
                    enabled = !state.isBusy && providerName.isNotBlank() && baseUrl.isNotBlank() &&
                        (isEditing || apiToken.length >= 8),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (isEditing) "Simpan Perubahan Provider" else "Simpan Provider")
                }

                if (providerSelected != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { onTestProvider(providerSelected!!.providerId) },
                            enabled = !state.isBusy,
                            modifier = Modifier
                                .weight(1f)
                                .rainbowShimmerBorder(
                                    shape = RoundedCornerShape(50),
                                    width = 1.dp,
                                    alpha = 0.62f,
                                    smokeEnabled = false,
                                ),
                        ) { Text("Test Connection") }
                        OutlinedButton(
                            onClick = { onDiscoverModels(providerSelected!!.providerId) },
                            enabled = !state.isBusy,
                            modifier = Modifier
                                .weight(1f)
                                .rainbowShimmerBorder(
                                    shape = RoundedCornerShape(50),
                                    width = 1.dp,
                                    alpha = 0.62f,
                                    smokeEnabled = false,
                                ),
                        ) { Text("Discover Models") }
                    }
                    val enabled = providerSelected!!.status == "active"
                    OutlinedButton(
                        onClick = { onSetProviderEnabled(providerSelected!!.providerId, !enabled) },
                        enabled = !state.isBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (enabled) "Nonaktifkan Provider" else "Aktifkan Provider") }
                    TextButton(
                        onClick = { onDeleteProvider(providerSelected!!.providerId) },
                        enabled = !state.isBusy,
                    ) { Text("Hapus Provider") }
                }

                if (state.isLoading || state.isBusy) {
                    CircularProgressIndicator()
                }

                if (state.providers.isNotEmpty()) {
                    TenantModelManagementSection(
                        providers = state.providers,
                        models = state.models,
                        isBusy = state.isBusy,
                        onSave = onEditModel,
                        onDelete = onDeleteModel,
                    )
                }

                if (state.discovered.isNotEmpty() && providerSelected != null) {
                    Text("Model ditemukan", style = MaterialTheme.typography.titleSmall)
                    state.discovered.forEach { model ->
                        DiscoveredModelRow(
                            providerId = providerSelected!!.providerId,
                            model = model,
                            existingModels = state.models,
                            isBusy = state.isBusy,
                            onSave = onSaveModel,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoveredModelRow(
    providerId: String,
    model: TenantDiscoveredModelDto,
    existingModels: List<com.multiai.core.network.model.TenantModelResponseDto>,
    isBusy: Boolean,
    onSave: (String, String, TenantDiscoveredModelDto, Boolean, Boolean) -> Unit,
) {
    var publicModelId by remember(model.upstreamModelId) {
        mutableStateOf(
            existingModels.firstOrNull { it.providerId == providerId && it.upstreamModelId == model.upstreamModelId }
                ?.publicModelId ?: model.upstreamModelId.replace(Regex("[^A-Za-z0-9._-]"), "-").take(80),
        )
    }
    var makeDefault by remember(model.upstreamModelId) {
        mutableStateOf(existingModels.firstOrNull { it.providerId == providerId && it.upstreamModelId == model.upstreamModelId }?.isDefault == 1)
    }
    var makeFallback by remember(model.upstreamModelId) {
        mutableStateOf(existingModels.firstOrNull { it.providerId == providerId && it.upstreamModelId == model.upstreamModelId }?.isFallback == 1)
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(model.displayName, style = MaterialTheme.typography.bodyMedium)
        Text(model.upstreamModelId, style = MaterialTheme.typography.labelSmall)
        OutlinedTextField(
            value = publicModelId,
            onValueChange = { publicModelId = it },
            label = { Text("Public Model ID") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row {
            Row(modifier = Modifier.weight(1f)) {
                Checkbox(checked = makeDefault, onCheckedChange = {
                    makeDefault = it
                    if (it) makeFallback = false
                })
                Text("Default", modifier = Modifier.padding(top = 12.dp))
            }
            Row(modifier = Modifier.weight(1f)) {
                Checkbox(checked = makeFallback, onCheckedChange = {
                    makeFallback = it
                    if (it) makeDefault = false
                })
                Text("Fallback", modifier = Modifier.padding(top = 12.dp))
            }
        }
        Button(
            onClick = { onSave(providerId, publicModelId, model, makeDefault, makeFallback) },
            enabled = !isBusy && publicModelId.matches(Regex("^[A-Za-z0-9._-]{1,80}$")) && !(makeDefault && makeFallback),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Simpan Mapping Model") }
    }
}
