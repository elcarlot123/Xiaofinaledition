package com.multiai.feature.settings.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ClipDescription
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.multiai.core.database.entity.AdminVoucherHistoryEntity
import com.multiai.core.designsystem.components.HairlineDivider
import java.text.DateFormat
import java.util.Date

/**
 * Voucher codes are decrypted into UI state only after an explicit Admin action.
 * Deleting an item here removes local history only; it never changes the server voucher.
 */
@Composable
fun AdminVoucherHistorySection(
    entries: List<AdminVoucherHistoryEntity>,
    revealedCodes: Map<String, String>,
    hasAdminProof: Boolean,
    onRevealCode: (String) -> Unit,
    onHideCode: (String) -> Unit,
    onDeleteEntry: (String) -> Unit,
) {
    val context = LocalContext.current
    var deleteTarget by remember { mutableStateOf<AdminVoucherHistoryEntity?>(null) }

    deleteTarget?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Hapus riwayat lokal?") },
            text = {
                Text("Riwayat voucher ${entry.voucherHint} akan dihapus dari perangkat ini. Voucher di server tetap aktif dan tidak dibatalkan.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteEntry(entry.voucherId)
                        deleteTarget = null
                    },
                ) { Text("Hapus Riwayat") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Batal") }
            },
        )
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Riwayat Voucher Admin", style = MaterialTheme.typography.titleSmall)
            Text(
                "Riwayat tersimpan di perangkat. Kode dienkripsi dengan Android Keystore dan hanya dibuka setelah Admin terverifikasi.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (entries.isEmpty()) {
                Text(
                    "Belum ada voucher yang tersimpan.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                entries.forEachIndexed { index, entry ->
                    if (index > 0) {
                        HairlineDivider()
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(entry.username, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${entry.packageName} • ${entry.durationDays} hari • ID ${entry.voucherId.take(8)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "Dibuat: ${DateFormat.getDateTimeInstance().format(Date(entry.createdAtUtcMs))}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "Berlaku sampai: ${DateFormat.getDateTimeInstance().format(Date(entry.expiresAtUtcMs))}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val visibleCode = if (hasAdminProof) revealedCodes[entry.voucherId] else null
                        Text(
                            text = visibleCode ?: "•••• •••• •••• ${entry.voucherHint}",
                            style = MaterialTheme.typography.titleSmall,
                            fontFamily = FontFamily.Monospace,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    if (visibleCode == null) onRevealCode(entry.voucherId)
                                    else onHideCode(entry.voucherId)
                                },
                                enabled = hasAdminProof,
                                modifier = Modifier.weight(1f).testTag("voucher_history_reveal_${entry.voucherId}"),
                            ) {
                                Text(if (visibleCode == null) "Tampilkan" else "Sembunyikan")
                            }
                            OutlinedButton(
                                onClick = {
                                    val code = visibleCode ?: return@OutlinedButton
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val clip = ClipData.newPlainText("Voucher code", code)
                                    if (Build.VERSION.SDK_INT >= 33) {
                                        clip.description.extras = PersistableBundle().apply {
                                            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                                        }
                                    }
                                    clipboard.setPrimaryClip(clip)
                                },
                                enabled = hasAdminProof && visibleCode != null,
                                modifier = Modifier.weight(1f).testTag("voucher_history_copy_${entry.voucherId}"),
                            ) { Text("Salin") }
                        }
                        TextButton(
                            onClick = { deleteTarget = entry },
                            modifier = Modifier.testTag("voucher_history_delete_${entry.voucherId}"),
                        ) { Text("Hapus Riwayat Lokal") }
                    }
                }
            }
        }
    }
}
