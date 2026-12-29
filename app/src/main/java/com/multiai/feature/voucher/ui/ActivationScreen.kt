package com.multiai.feature.voucher.ui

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import com.example.R
import com.multiai.core.common.security.SecretRedactor
import com.multiai.core.common.time.ServerClock
import com.multiai.core.designsystem.components.HairlineDivider
import com.multiai.core.designsystem.components.SoftSquareBackdrop
import com.multiai.core.security.storage.EncryptedSessionStore

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivationScreen(
    session: EncryptedSessionStore.SessionSnapshot,
    shortFingerprint: String,
    isSubmitting: Boolean,
    feedbackMessage: String?,
    selectedPackageId: String? = null,
    selectedPackageLabel: String? = null,
    onClearSelectedPackage: () -> Unit = {},
    onActivate: (username: String, voucherCode: String) -> Unit,
    onRenew: (voucherCode: String) -> Unit,
    onMigrate: (username: String, migrationCode: String) -> Unit,
    onDismissLockoutRetry: () -> Unit,
    onBack: () -> Unit,
) {
    if (!session.adminGateLockedOut) {
        BackHandler { onBack() }
    }

    var username by remember { mutableStateOf(session.username.orEmpty()) }
    var code by remember { mutableStateOf("") }
    var migrationMode by remember { mutableStateOf(false) }
    val canRenew = !session.sessionToken.isNullOrBlank() &&
        !session.adminGateLockedOut &&
        session.expiresAtUtcMs?.let { it > ServerClock.nowUtcMs() } == true

    SoftSquareBackdrop {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    navigationIcon = {
                        if (!session.adminGateLockedOut) {
                            IconButton(
                                onClick = onBack,
                                modifier = Modifier.testTag("voucher_back_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "Back",
                                )
                            }
                        }
                    },
                    title = {
                        Text(
                            text = if (session.adminGateLockedOut) "Session Locked" else "Voucher & Device",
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
                if (session.adminGateLockedOut) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                                Text(
                                    text = stringResource(R.string.hard_lockout_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            Text(
                                text = stringResource(R.string.hard_lockout_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            OutlinedButton(
                                onClick = onDismissLockoutRetry,
                                modifier = Modifier
                                    .padding(top = 6.dp)
                                    .testTag("return_local_workspace_button"),
                            ) {
                                Text("Return to Local Workspace")
                            }
                        }
                    }
                }

                // Short Audit Fingerprint Card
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
                                imageVector = if (session.sessionToken != null) {
                                    Icons.Rounded.VerifiedUser
                                } else {
                                    Icons.Rounded.Fingerprint
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = "Device Binding Audit (1:1)",
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                        HairlineDivider()
                        AuditItem("Device fingerprint", shortFingerprint)
                        AuditItem(
                            "Session status",
                            if (session.sessionToken != null) "Active • ${session.voucherHint.orEmpty()}" else "Not activated",
                        )
                        AuditItem(
                            "UTC expiry",
                            ServerClock.formatRemainingShort(session.expiresAtUtcMs),
                        )
                        AuditItem(
                            "Relay endpoint",
                            SecretRedactor.sanitizeRelayUrlForDisplay(session.relayBaseUrl),
                        )
                    }
                }

                if (!selectedPackageLabel.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("selected_package_banner"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Paket Dipilih (${selectedPackageId.orEmpty()})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = selectedPackageLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Masa berlaku akhir tetap diverifikasi UTC server saat aktivasi.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            OutlinedButton(onClick = onClearSelectedPackage) {
                                Text("Ubah")
                            }
                        }
                    }
                }

                // Activation / Migration form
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
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = when {
                                    migrationMode -> "One-Time Device Migration"
                                    canRenew -> "Add Voucher Time"
                                    else -> "Activate Voucher"
                                },
                                style = MaterialTheme.typography.titleSmall,
                            )
                            OutlinedButton(
                                onClick = {
                                    migrationMode = !migrationMode
                                    code = ""
                                },
                                modifier = Modifier.testTag("toggle_migration_mode_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SwapHoriz,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .padding(end = 4.dp),
                                )
                                Text(if (migrationMode) "Voucher" else "Migrate")
                            }
                        }

                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            label = { Text("Username") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("voucher_username_input"),
                        )

                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it.uppercase() },
                            label = {
                                Text(
                                    when {
                                        migrationMode -> "One-Time Migration Code"
                                        canRenew -> "Additional Voucher Code"
                                        else -> "Voucher Code (XIAO-XXXX-XXXX-XXXX)"
                                    },
                                )
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.labelMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("voucher_code_input"),
                        )

                        feedbackMessage?.let { msg ->
                            Text(
                                text = SecretRedactor.redact(msg),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        Spacer(Modifier.height(2.dp))

                        Button(
                            onClick = {
                                when {
                                    migrationMode -> onMigrate(username, code)
                                    canRenew -> onRenew(code)
                                    else -> onActivate(username, code)
                                }
                            },
                            enabled = !isSubmitting && username.isNotBlank() && code.isNotBlank(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("submit_voucher_button"),
                        ) {
                            if (isSubmitting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Text(
                                    when {
                                        migrationMode -> "Migrate Device Binding"
                                        canRenew -> "Add Duration"
                                        else -> "Bind & Activate"
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuditItem(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
