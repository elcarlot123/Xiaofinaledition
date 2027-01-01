package com.multiai.feature.settings.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.multiai.core.common.result.AppResult
import com.multiai.core.common.time.ServerClock
import com.multiai.core.network.model.AdminChallengeResponse
import com.multiai.core.security.auth.AdminGateVerifier
import kotlinx.coroutines.launch

/**
 * Optional separate server authorization sheet for obtaining `X-Admin-Proof` from Cloudflare Workers.
 *
 * SECURITY INVARIANT:
 * - Decoupled from the local fixed password unlock gate.
 * - Required ONLY for sensitive server-side mutations (e.g. `PUT /v1/admin/voucher-packages`).
 * - Master HMAC secret and provider API keys remain strictly on Cloudflare Workers.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerAdminProofSheet(
    adminGateVerifier: AdminGateVerifier,
    onRequestServerChallenge: suspend () -> AppResult<AdminChallengeResponse>,
    onVerifyWithServer: suspend (AdminGateVerifier.ChallengeEnvelope, String) -> AppResult<Unit>,
    onDismiss: () -> Unit,
    onProofIssued: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    var envelope by remember { mutableStateOf<AdminGateVerifier.ChallengeEnvelope?>(null) }
    var hmacInput by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isBusy by remember { mutableStateOf(false) }

    fun fetchChallenge() {
        statusMessage = null
        scope.launch {
            isBusy = true
            when (val res = onRequestServerChallenge()) {
                is AppResult.Success -> {
                    envelope = AdminGateVerifier.ChallengeEnvelope(
                        challenge64ByteHex = res.data.challengeHex,
                        expiresAtUtcMs = res.data.expiresAtUtcMs,
                        issuedNonce = res.data.nonce,
                    )
                }
                is AppResult.Error -> {
                    statusMessage = res.message
                }
            }
            isBusy = false
        }
    }

    LaunchedEffect(Unit) { fetchChallenge() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.VerifiedUser,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Column {
                    Text(
                        text = "Otorisasi Server (X-Admin-Proof)",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Diperlukan untuk aksi sensitif seperti PUT /v1/admin/voucher-packages.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            envelope?.let { env ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.background)
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(14.dp),
                        )
                        .padding(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Challenge Server (64 karakter HEX) • ${ServerClock.formatRemainingShort(env.expiresAtUtcMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row {
                            IconButton(
                                onClick = { fetchChallenge() },
                                enabled = !isBusy,
                                modifier = Modifier.testTag("server_proof_refresh_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Muat ulang challenge server",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(
                                onClick = {
                                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                                    clipboard?.setPrimaryClip(
                                        ClipData.newPlainText(
                                            "Admin HMAC Challenge",
                                            "challenge_hex=${env.challenge64ByteHex}\nnonce=${env.issuedNonce}",
                                        ),
                                    )
                                    Toast.makeText(context, "Challenge + nonce disalin.", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.testTag("server_proof_copy_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "Salin challenge server",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = env.challenge64ByteHex.chunked(32).joinToString("\n"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
                    )
                }
            }

            OutlinedTextField(
                value = hmacInput,
                onValueChange = {
                    hmacInput = it.trim()
                    statusMessage = null
                },
                label = { Text("HMAC-SHA256 Server (64 hex)") },
                placeholder = { Text("Tempel signature dari signer server…") },
                singleLine = true,
                textStyle = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("server_proof_hmac_input"),
            )

            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Spacer(Modifier.height(2.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                ) {
                    Text("Tutup")
                }
                Button(
                    enabled = !isBusy && envelope != null,
                    onClick = {
                        val currentEnv = envelope ?: return@Button
                        when (
                            val check = adminGateVerifier.validateChallengeAndTagFormat(
                                challengeHex = currentEnv.challenge64ByteHex,
                                hmacTagHex = hmacInput,
                                expiresAtUtcMs = currentEnv.expiresAtUtcMs,
                            )
                        ) {
                            AdminGateVerifier.GateValidationResult.LocalFormatValid -> {
                                scope.launch {
                                    isBusy = true
                                    when (val srv = onVerifyWithServer(currentEnv, hmacInput)) {
                                        is AppResult.Success -> onProofIssued()
                                        is AppResult.Error -> statusMessage = srv.message
                                    }
                                    isBusy = false
                                }
                            }
                            is AdminGateVerifier.GateValidationResult.Denied -> {
                                statusMessage = check.reason
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1.4f)
                        .height(48.dp)
                        .testTag("server_proof_verify_button"),
                ) {
                    Text("Verifikasi Server")
                }
            }
        }
    }
}
