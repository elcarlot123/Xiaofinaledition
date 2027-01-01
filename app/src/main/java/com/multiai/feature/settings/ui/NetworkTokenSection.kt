package com.multiai.feature.settings.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.multiai.core.common.result.AppResult
import com.multiai.core.common.security.SecretRedactor
import com.multiai.feature.voucher.domain.ManualPaymentConfig
import com.multiai.core.database.entity.AdminVoucherHistoryEntity
import com.multiai.core.database.entity.VoucherPackageEntity
import com.multiai.core.designsystem.components.HairlineDivider
import com.multiai.core.designsystem.components.SoftSquareBackdrop
import com.multiai.core.network.model.AdminChallengeResponse
import com.multiai.core.network.model.TenantAdminChallengeResponse
import com.multiai.core.security.auth.AdminGateVerifier
import com.multiai.feature.chat.presentation.AdminVoucherCreationState
import com.multiai.feature.chat.presentation.TenantProviderAdminUiState
import com.multiai.core.network.model.TenantDiscoveredModelDto
import com.multiai.core.network.model.TenantModelMappingDto

/**
 * Admin Settings screen — Relay Endpoint Override, Voucher Package Catalog & Logout Control.
 *
 * SECURITY INVARIANTS:
 * - NO provider API key field exists anywhere in this screen.
 * - Relay base URL MUST use HTTPS and MUST NOT carry API keys or query secrets.
 * - Logging out revokes the current server-issued admin proof session.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkTokenSection(
    currentRelayBaseUrl: String,
    currentSellerWhatsApp: String = "",
    currentSellerStoreLabel: String = "",
    shortDeviceFingerprint: String,
    hasAdminProof: Boolean,
    lastPackageSyncLabel: String,
    packages: List<VoucherPackageEntity>,
    adminGateVerifier: AdminGateVerifier? = null,
    onRequestServerChallenge: (suspend () -> AppResult<AdminChallengeResponse>)? = null,
    onVerifyWithServer: (suspend (AdminGateVerifier.ChallengeEnvelope, String) -> AppResult<Unit>)? = null,
    onSaveRelayUrl: (String) -> Boolean,
    onSaveSellerWhatsApp: (number: String, storeLabel: String) -> Boolean = { _, _ -> true },
    currentManualPaymentConfig: ManualPaymentConfig? = null,
    onSaveManualPayment: (method: String, instructions: String, qris: String) -> Boolean = { _, _, _ -> false },
    onClearManualPayment: () -> Boolean = { false },
    onSavePackage: suspend (
        editingId: String?,
        name: String,
        durationDays: Int,
        priceIdr: Long,
        currency: String,
        quotaNote: String,
        isActive: Boolean,
        sortOrder: Int,
    ) -> AppResult<VoucherPackageEntity>,
    onTogglePackageActive: (packageId: String, active: Boolean) -> Unit,
    onDeletePackage: (packageId: String) -> Unit,
    onSyncPackagesToServer: suspend () -> AppResult<Int>,
    onConfirmLogout: () -> Unit,
    onBack: () -> Unit,
    adminVoucherState: AdminVoucherCreationState = AdminVoucherCreationState(),
    onCreateAdminVoucher: (username: String, packageId: String) -> Unit = { _, _ -> },
    onRetryAdminVoucher: () -> Unit = {},
    onResetAdminVoucher: () -> Unit = {},
    adminVoucherHistory: List<AdminVoucherHistoryEntity> = emptyList(),
    revealedVoucherCodes: Map<String, String> = emptyMap(),
    onRevealVoucherCode: (String) -> Unit = {},
    onHideVoucherCode: (String) -> Unit = {},
    onDeleteVoucherHistoryEntry: (String) -> Unit = {},
    tenantAdminTenantId: String? = null,
    tenantAdminProofToken: String? = null,
    tenantProviderAdminState: TenantProviderAdminUiState = TenantProviderAdminUiState(),
    onRequestTenantAdminChallenge: (suspend (String, String) -> AppResult<TenantAdminChallengeResponse>)? = null,
    onVerifyTenantAdminChallenge: (suspend (String, TenantAdminChallengeResponse, String) -> AppResult<Unit>)? = null,
    onRefreshTenantProviderSettings: () -> Unit = {},
    onCreateTenantProvider: (String, String, String, String) -> Unit = { _, _, _, _ -> },
    onUpdateTenantProvider: (String, String, String, String, String) -> Unit = { _, _, _, _, _ -> },
    onSetTenantProviderEnabled: (String, Boolean) -> Unit = { _, _ -> },
    onEditTenantModel: (TenantModelMappingDto) -> Unit = {},
    onDeleteTenantModel: (String) -> Unit = {},
    onDeleteTenantProvider: (String) -> Unit = {},
    onTestTenantProvider: (String) -> Unit = {},
    onDiscoverTenantModels: (String) -> Unit = {},
    onSaveTenantModel: (String, String, TenantDiscoveredModelDto, Boolean, Boolean) -> Unit = { _, _, _, _, _ -> },
) {
    BackHandler { onBack() }

    var relayDraft by remember(currentRelayBaseUrl) { mutableStateOf(currentRelayBaseUrl) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    var sellerWaDraft by remember(currentSellerWhatsApp) { mutableStateOf(currentSellerWhatsApp) }
    var sellerLabelDraft by remember(currentSellerStoreLabel) { mutableStateOf(currentSellerStoreLabel) }
    var waStatusMessage by remember { mutableStateOf<String?>(null) }
    var waIsError by remember { mutableStateOf(false) }
    var paymentMethodDraft by remember(currentManualPaymentConfig) { mutableStateOf(currentManualPaymentConfig?.methodLabel.orEmpty()) }
    var paymentInstructionsDraft by remember(currentManualPaymentConfig) { mutableStateOf(currentManualPaymentConfig?.instructions.orEmpty()) }
    var paymentQrisDraft by remember(currentManualPaymentConfig) { mutableStateOf(currentManualPaymentConfig?.qrisPayload.orEmpty()) }
    var paymentStatus by remember { mutableStateOf<String?>(null) }
    var paymentIsError by remember { mutableStateOf(false) }

    var showServerProofSheet by remember { mutableStateOf(false) }
    var showLogoutWarning by remember { mutableStateOf(false) }

    SoftSquareBackdrop {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    navigationIcon = {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("admin_settings_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                            )
                        }
                    },
                    title = {
                        Text(
                            text = "Admin • Relay Control",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    },
                )
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Link,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = "Cloudflare Workers Relay Override",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Text(
                            text = "All chat streams and voucher checks pass through this HTTPS relay. " +
                                "Master API keys remain strictly on the server — never inside this APK.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = relayDraft,
                            onValueChange = {
                                relayDraft = it
                                statusMessage = null
                            },
                            label = { Text("Relay Base URL (HTTPS)") },
                            placeholder = { Text("https://xiao-relay.your-subdomain.workers.dev") },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.labelMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("relay_url_input"),
                        )
                        statusMessage?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    relayDraft = ""
                                    onSaveRelayUrl("")
                                    isError = false
                                    statusMessage = "Relay endpoint cleared (local workspace mode)."
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("clear_relay_url_button"),
                            ) {
                                Text("Clear")
                            }
                            Button(
                                onClick = {
                                    val saved = onSaveRelayUrl(relayDraft)
                                    if (saved) {
                                        isError = false
                                        statusMessage = "Saved: ${SecretRedactor.sanitizeRelayUrlForDisplay(relayDraft)}"
                                    } else {
                                        isError = true
                                        statusMessage = "Invalid URL. Use https:// without query secrets or local IPs."
                                    }
                                },
                                modifier = Modifier
                                    .weight(1.4f)
                                    .testTag("save_relay_url_button"),
                            ) {
                                Text("Save Relay")
                            }
                        }
                    }
                }

                // Seller WhatsApp order routing configuration (encrypted local storage, zero secrets)
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Storefront,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = "Kontak WhatsApp Penjual",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Text(
                            text = "Digunakan saat pembeli menekan \"Pesan via WhatsApp Penjual\" di katalog paket. " +
                                "Disimpan lokal terenkripsi tanpa secret, pepper, atau token admin.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = sellerWaDraft,
                            onValueChange = { next ->
                                sellerWaDraft = next.filter { ch -> ch.isDigit() }
                                waStatusMessage = null
                            },
                            label = { Text("Nomor WhatsApp Penjual (tanpa '+')") },
                            placeholder = { Text("Masukkan nomor WhatsApp penjual") },
                            supportingText = { Text("Format digit internasional tanpa + atau awalan 0 (8–15 digit). Nomor hanya digunakan setelah disimpan.") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            textStyle = MaterialTheme.typography.labelMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("seller_wa_number_input"),
                        )
                        OutlinedTextField(
                            value = sellerLabelDraft,
                            onValueChange = {
                                sellerLabelDraft = it.take(60)
                                waStatusMessage = null
                            },
                            label = { Text("Label Toko / Penjual (Opsional)") },
                            placeholder = { Text("Contoh: Toko Xiao Official") },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("seller_store_label_input"),
                        )
                        waStatusMessage?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (waIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    sellerWaDraft = ""
                                    sellerLabelDraft = ""
                                    onSaveSellerWhatsApp("", "")
                                    waIsError = false
                                    waStatusMessage = "Kontak WhatsApp penjual dihapus."
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("clear_seller_wa_button"),
                            ) {
                                Text("Hapus")
                            }
                            Button(
                                onClick = {
                                    val saved = onSaveSellerWhatsApp(sellerWaDraft, sellerLabelDraft)
                                    if (saved) {
                                        waIsError = false
                                        waStatusMessage = if (sellerWaDraft.isBlank()) {
                                            "Nomor WhatsApp penjual dikosongkan."
                                        } else {
                                            "Tersimpan: wa.me/${sellerWaDraft.trim()}"
                                        }
                                    } else {
                                        waIsError = true
                                        waStatusMessage = "Format tidak valid. Gunakan 8–15 digit internasional tanpa '+' atau awalan 0."
                                    }
                                },
                                modifier = Modifier
                                    .weight(1.4f)
                                    .testTag("save_seller_wa_button"),
                            ) {
                                Text("Simpan WhatsApp")
                            }
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    modifier = Modifier.fillMaxWidth().testTag("manual_payment_settings_card"),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Pembayaran Manual / QRIS", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Semua nilai diisi penjual dan disimpan terenkripsi untuk tenant admin aktif. Tidak ada nilai bawaan.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = paymentMethodDraft,
                            onValueChange = { paymentMethodDraft = it; paymentStatus = null },
                            label = { Text("Label metode pembayaran") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("manual_payment_method_input"),
                        )
                        OutlinedTextField(
                            value = paymentInstructionsDraft,
                            onValueChange = { paymentInstructionsDraft = it; paymentStatus = null },
                            label = { Text("Instruksi pembayaran") },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth().testTag("manual_payment_instructions_input"),
                        )
                        OutlinedTextField(
                            value = paymentQrisDraft,
                            onValueChange = { paymentQrisDraft = it; paymentStatus = null },
                            label = { Text("Payload / teks / URI QRIS") },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth().testTag("manual_payment_qris_input"),
                        )
                        paymentStatus?.let { msg ->
                            Text(
                                msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (paymentIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = {
                                    val cleared = onClearManualPayment()
                                    if (cleared) {
                                        paymentMethodDraft = ""
                                        paymentInstructionsDraft = ""
                                        paymentQrisDraft = ""
                                    }
                                    paymentIsError = !cleared
                                    paymentStatus = if (cleared) "Konfigurasi pembayaran dihapus." else "Tenant admin belum terverifikasi."
                                },
                                modifier = Modifier.weight(1f).testTag("clear_manual_payment_button"),
                            ) { Text("Hapus") }
                            Button(
                                onClick = {
                                    val saved = onSaveManualPayment(paymentMethodDraft, paymentInstructionsDraft, paymentQrisDraft)
                                    paymentIsError = !saved
                                    paymentStatus = if (saved) "Konfigurasi pembayaran tersimpan." else
                                        "Input tidak valid atau tenant admin belum terverifikasi."
                                },
                                enabled = hasAdminProof && !tenantAdminTenantId.isNullOrBlank(),
                                modifier = Modifier.weight(1.4f).testTag("save_manual_payment_button"),
                            ) { Text("Simpan Pembayaran") }
                        }
                    }
                }

                AdminVoucherPackagesSection(
                    packages = packages,
                    relayLive = SecretRedactor.isSafeRelayBaseUrl(currentRelayBaseUrl),
                    hasAdminProof = hasAdminProof,
                    lastSyncLabel = lastPackageSyncLabel,
                    onSavePackage = onSavePackage,
                    onTogglePackageActive = onTogglePackageActive,
                    onDeletePackage = onDeletePackage,
                    onSyncToServer = onSyncPackagesToServer,
                )

                AdminVoucherGeneratorSection(
                    packages = packages,
                    hasAdminProof = hasAdminProof,
                    state = adminVoucherState,
                    onCreateVoucher = onCreateAdminVoucher,
                    onRetry = onRetryAdminVoucher,
                    onReset = onResetAdminVoucher,
                )

                AdminVoucherHistorySection(
                    entries = adminVoucherHistory,
                    revealedCodes = revealedVoucherCodes,
                    hasAdminProof = hasAdminProof,
                    onRevealCode = onRevealVoucherCode,
                    onHideCode = onHideVoucherCode,
                    onDeleteEntry = onDeleteVoucherHistoryEntry,
                )

                if (onRequestTenantAdminChallenge != null && onVerifyTenantAdminChallenge != null) {
                    TenantProviderSettingsSection(
                        adminTenantId = tenantAdminTenantId,
                        adminProofToken = tenantAdminProofToken,
                        state = tenantProviderAdminState,
                        onRequestChallenge = onRequestTenantAdminChallenge,
                        onVerifyChallenge = onVerifyTenantAdminChallenge,
                        onRefresh = onRefreshTenantProviderSettings,
                        onCreateProvider = onCreateTenantProvider,
                        onUpdateProvider = onUpdateTenantProvider,
                        onDeleteProvider = onDeleteTenantProvider,
                        onTestProvider = onTestTenantProvider,
                        onDiscoverModels = onDiscoverTenantModels,
                        onSaveModel = onSaveTenantModel,
                        onSetProviderEnabled = onSetTenantProviderEnabled,
                        onEditModel = onEditTenantModel,
                        onDeleteModel = onDeleteTenantModel,
                    )
                }

                // Security posture summary
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Security,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Active Security Invariants",
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                        HairlineDivider()
                        PostureRow("Provider API keys in APK", "0 (Relay-Only)")
                        PostureRow("Device binding fingerprint", shortDeviceFingerprint)
                        PostureRow("HTTP 401/403 policy", "Hard Lockout & Wipe")
                        PostureRow("Export auto-redaction", "Enabled (keys/64B/IDs)")
                        PostureRow(
                            "Server proof (X-Admin-Proof)",
                            when {
                                hasAdminProof -> "Aktif (Server Verified)"
                                SecretRedactor.isSafeRelayBaseUrl(currentRelayBaseUrl) -> "Belum aktif"
                                else -> "Relay off"
                            },
                        )
                        if (
                            !hasAdminProof &&
                            SecretRedactor.isSafeRelayBaseUrl(currentRelayBaseUrl) &&
                            adminGateVerifier != null &&
                            onRequestServerChallenge != null &&
                            onVerifyWithServer != null
                        ) {
                            OutlinedButton(
                                onClick = { showServerProofSheet = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("open_server_proof_button"),
                            ) {
                                Text("Verifikasi Server (X-Admin-Proof)")
                            }
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))

                // Logout with confirmation before revoking the server session
                Button(
                    onClick = { showLogoutWarning = true },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.16f),
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("admin_logout_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Logout,
                        contentDescription = null,
                        modifier = Modifier
                            .size(18.dp)
                            .padding(end = 6.dp),
                    )
                    Text("Sign Out Admin Session")
                }
            }
        }
    }

    if (showLogoutWarning) {
        AlertDialog(
            onDismissRequest = { showLogoutWarning = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            title = { Text(stringResource(R.string.logout_hard_warning_title)) },
            text = { Text(stringResource(R.string.logout_hard_warning_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showLogoutWarning = false
                        onConfirmLogout()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_admin_logout_button"),
                ) {
                    Text("Logout Anyway")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutWarning = false }) {
                    Text("Stay Signed In")
                }
            },
        )
    }

    if (
        showServerProofSheet &&
        adminGateVerifier != null &&
        onRequestServerChallenge != null &&
        onVerifyWithServer != null
    ) {
        ServerAdminProofSheet(
            adminGateVerifier = adminGateVerifier,
            onRequestServerChallenge = onRequestServerChallenge,
            onVerifyWithServer = onVerifyWithServer,
            onDismiss = { showServerProofSheet = false },
            onProofIssued = { showServerProofSheet = false },
        )
    }
}

@Composable
private fun PostureRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
