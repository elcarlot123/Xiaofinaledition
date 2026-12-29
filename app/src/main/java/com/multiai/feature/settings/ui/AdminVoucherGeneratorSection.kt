
package com.multiai.feature.settings.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ClipDescription
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.multiai.core.database.entity.VoucherPackageEntity
import com.multiai.core.designsystem.components.HairlineDivider
import com.multiai.feature.chat.presentation.AdminVoucherCreationState

@Composable
fun AdminVoucherGeneratorSection(
    packages: List<VoucherPackageEntity>,
    hasAdminProof: Boolean,
    state: AdminVoucherCreationState,
    onCreateVoucher: (username: String, packageId: String) -> Unit,
    onRetry: () -> Unit,
    onReset: () -> Unit,
) {
    val context = LocalContext.current
    val activePackages = packages.filter { it.isActive }
    var username by remember { mutableStateOf("") }
    var selectedPackageId by remember(activePackages) {
        mutableStateOf(activePackages.firstOrNull()?.id.orEmpty())
    }
    var packageMenuExpanded by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    val selectedPackage = activePackages.firstOrNull { it.id == selectedPackageId }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Batalkan & Reset?") },
            text = {
                Text(
                    "Permintaan sebelumnya mungkin sudah berhasil di server. Reset hanya menghapus status lokal; voucher yang sudah dibuat tidak dibatalkan dan tidak dihapus dari server.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmReset = false
                        onReset()
                    },
                ) { Text("Ya, Reset") }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text("Kembali") }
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
            Text(
                text = "Generator Voucher Admin",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Kode dibuat server dan masa berlaku mulai dihitung sejak voucher dibuat. Kode disimpan terenkripsi di Riwayat Voucher Admin pada perangkat; pemulihan server untuk permintaan yang terputus tetap maksimal 15 menit.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HairlineDivider()

            OutlinedTextField(
                value = username,
                onValueChange = { username = it.filter { ch -> ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '.' || ch == '_' || ch == '-' }.take(40) },
                label = { Text("Username") },
                placeholder = { Text("Masukkan username penerima") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                modifier = Modifier.fillMaxWidth().testTag("admin_voucher_username"),
            )

            Box {
                OutlinedTextField(
                    value = selectedPackage?.let { "${it.name} • ${it.durationDays} hari" } ?: "Tidak ada paket aktif",
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Paket Voucher") },
                    trailingIcon = {
                        IconButton(onClick = { packageMenuExpanded = true }) {
                            Icon(Icons.Rounded.ExpandMore, contentDescription = "Pilih paket")
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("admin_voucher_package_select"),
                )
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clickable(enabled = activePackages.isNotEmpty()) { packageMenuExpanded = true },
                )
                DropdownMenu(
                    expanded = packageMenuExpanded,
                    onDismissRequest = { packageMenuExpanded = false },
                ) {
                    activePackages.forEach { pkg ->
                        DropdownMenuItem(
                            text = { Text("${pkg.name} • ${pkg.durationDays} hari") },
                            onClick = {
                                selectedPackageId = pkg.id
                                packageMenuExpanded = false
                            },
                        )
                    }
                }
            }

            Text(
                text = if (hasAdminProof) "Otorisasi Admin Server aktif." else "Verifikasi gerbang HMAC untuk mengaktifkan generator.",
                style = MaterialTheme.typography.bodySmall,
                color = if (hasAdminProof) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )

            Button(
                onClick = { onCreateVoucher(username, selectedPackageId) },
                enabled = hasAdminProof && !state.isSubmitting && !state.isPending &&
                    state.voucherCode == null && state.voucherId == null && selectedPackage != null,
                modifier = Modifier.fillMaxWidth().testTag("admin_voucher_generate_button"),
            ) {
                if (state.isSubmitting) {
                    CircularProgressIndicator()
                    Spacer(Modifier.width(8.dp))
                }
                Text("Generate Voucher")
            }

            state.message?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }

            if (state.isPending && state.canRetry) {
                Button(
                    onClick = onRetry,
                    enabled = !state.isSubmitting,
                    modifier = Modifier.fillMaxWidth().testTag("admin_voucher_retry_button"),
                ) {
                    Text("Coba Lagi (Kunci Sama)")
                }
            }

            state.voucherCode?.let { code ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Kode Voucher", style = MaterialTheme.typography.labelMedium)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = code,
                                style = MaterialTheme.typography.titleMedium,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val clip = ClipData.newPlainText("Voucher code", code)
                                    if (Build.VERSION.SDK_INT >= 33) {
                                        clip.description.extras = PersistableBundle().apply {
                                            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                                        }
                                    }
                                    clipboard.setPrimaryClip(clip)
                                },
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Salin kode voucher")
                            }
                        }
                        Text(
                            text = "Simpan kode ini sekarang. Setelah meninggalkan Admin Settings, kode akan dihapus dari memori aplikasi.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (state.recoveryExpired || state.voucherId != null && state.voucherCode == null) {
                Text(
                    text = "ID Voucher: ${state.voucherId ?: "-"} • Petunjuk: ${state.voucherHint ?: "----"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (state.isPending || state.voucherCode != null || state.message != null) {
                OutlinedButton(
                    onClick = { confirmReset = true },
                    enabled = !state.isSubmitting,
                    modifier = Modifier.fillMaxWidth().testTag("admin_voucher_reset_button"),
                ) {
                    Text("Batalkan & Reset / Bersihkan Hasil")
                }
            }
        }
    }
}
