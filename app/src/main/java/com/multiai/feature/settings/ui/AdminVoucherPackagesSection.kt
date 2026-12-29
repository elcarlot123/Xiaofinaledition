package com.multiai.feature.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ConfirmationNumber
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.multiai.core.common.result.AppResult
import com.multiai.core.database.entity.VoucherPackageEntity
import com.multiai.core.designsystem.components.HairlineDivider
import com.multiai.feature.voucher.domain.repository.VoucherPackageRepository
import kotlinx.coroutines.launch

/**
 * Admin-only Voucher Package & Manual Price Catalog Manager (inside NetworkTokenSection).
 *
 * SECURITY INVARIANT:
 * - Reachable ONLY after the local Admin unlock and valid server-issued Admin proof.
 * - Stores commercial metadata ONLY (name, duration, price, currency, quota note, active flag, sort order).
 * - Rejects raw voucher codes or provider API keys in text fields.
 */
@Composable
fun AdminVoucherPackagesSection(
    packages: List<VoucherPackageEntity>,
    relayLive: Boolean,
    hasAdminProof: Boolean,
    lastSyncLabel: String,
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
    onSyncToServer: suspend () -> AppResult<Int>,
) {
    val scope = rememberCoroutineScope()

    var editingId by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var priceText by remember { mutableStateOf("") }
    var durationText by remember { mutableStateOf("30") }
    var currency by remember { mutableStateOf("IDR") }
    var quotaNote by remember { mutableStateOf("") }
    var sortOrderText by remember { mutableStateOf("0") }
    var isActive by remember { mutableStateOf(true) }

    var feedback by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var isSyncing by remember { mutableStateOf(false) }

    fun resetForm() {
        editingId = null
        name = ""
        priceText = ""
        durationText = "30"
        currency = "IDR"
        quotaNote = ""
        sortOrderText = packages.size.toString()
        isActive = true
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ConfirmationNumber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Katalog Paket Voucher (Admin)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Atur harga & durasi manual (tanpa kode voucher mentah atau API key).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            HairlineDivider()

            val activeCount = packages.count { it.isActive }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_pkg_sync_status"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${packages.size} tersimpan • $activeCount aktif",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = lastSyncLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Nama Paket") },
                placeholder = { Text("Contoh: Pro 30 Hari") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_pkg_name_input"),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = priceText,
                    onValueChange = { priceText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Harga ($currency)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier
                        .weight(1.4f)
                        .testTag("admin_pkg_price_input"),
                )
                OutlinedTextField(
                    value = durationText,
                    onValueChange = { durationText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Durasi (hari)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("admin_pkg_duration_input"),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = { currency = if (currency == "IDR") "USD" else "IDR" },
                    modifier = Modifier.testTag("admin_pkg_currency_toggle"),
                ) {
                    Text(currency)
                }
                OutlinedTextField(
                    value = sortOrderText,
                    onValueChange = { sortOrderText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Urutan") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("admin_pkg_sort_input"),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = if (isActive) "Aktif" else "Off",
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Switch(
                        checked = isActive,
                        onCheckedChange = { isActive = it },
                        modifier = Modifier.testTag("admin_pkg_active_switch"),
                    )
                }
            }

            OutlinedTextField(
                value = quotaNote,
                onValueChange = { quotaNote = it },
                label = { Text("Catatan Kuota / Manfaat") },
                placeholder = { Text("Akses model Flash & Pro, binding 1 perangkat") },
                maxLines = 2,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_pkg_note_input"),
            )

            feedback?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (editingId != null) {
                    OutlinedButton(
                        onClick = { resetForm() },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Batal")
                    }
                }
                Button(
                    onClick = {
                        val priceVal = priceText.toLongOrNull() ?: 0L
                        val durVal = durationText.toIntOrNull() ?: 0
                        val sortVal = sortOrderText.toIntOrNull() ?: 0
                        scope.launch {
                            when (
                                val res = onSavePackage(
                                    editingId,
                                    name,
                                    durVal,
                                    priceVal,
                                    currency,
                                    quotaNote,
                                    isActive,
                                    sortVal,
                                )
                            ) {
                                is AppResult.Success -> {
                                    isError = false
                                    feedback = if (editingId == null) {
                                        "Paket '${res.data.name}' ditambahkan."
                                    } else {
                                        "Paket '${res.data.name}' diperbarui."
                                    }
                                    resetForm()
                                }
                                is AppResult.Error -> {
                                    isError = true
                                    feedback = res.message
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1.4f)
                        .testTag("admin_pkg_save_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier
                            .size(16.dp)
                            .padding(end = 4.dp),
                    )
                    Text(if (editingId == null) "Tambah Paket" else "Simpan Edit")
                }
            }

            OutlinedButton(
                onClick = {
                    scope.launch {
                        isSyncing = true
                        when (val res = onSyncToServer()) {
                            is AppResult.Success -> {
                                isError = false
                                feedback = "Tersinkron ke Cloudflare Worker (${res.data} paket)."
                            }
                            is AppResult.Error -> {
                                isError = true
                                feedback = res.message
                            }
                        }
                        isSyncing = false
                    }
                },
                enabled = !isSyncing,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_pkg_sync_button"),
            ) {
                if (isSyncing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.CloudUpload,
                        contentDescription = null,
                        modifier = Modifier
                            .size(16.dp)
                            .padding(end = 6.dp),
                    )
                    Text(
                        when {
                            !relayLive -> "Sync Server (Relay Off — Tersimpan Lokal)"
                            !hasAdminProof -> "Sync Server (Perlu Proof Admin)"
                            else -> "Simpan & Sinkron ke Server"
                        },
                    )
                }
            }

            if (packages.isNotEmpty()) {
                HairlineDivider()
                Text(
                    text = "Daftar Paket (${packages.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                packages.forEach { pkg ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${pkg.name} ${if (!pkg.isActive) "(Nonaktif)" else ""}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (pkg.isActive) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                                Text(
                                    text = "${VoucherPackageRepository.formatPrice(pkg.priceIdr, pkg.currency)} • ${pkg.durationDays} hr • #${pkg.sortOrder}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Switch(
                                checked = pkg.isActive,
                                onCheckedChange = { onTogglePackageActive(pkg.id, it) },
                                modifier = Modifier.testTag("admin_pkg_toggle_${pkg.id}"),
                            )
                            IconButton(
                                onClick = {
                                    editingId = pkg.id
                                    name = pkg.name
                                    priceText = pkg.priceIdr.toString()
                                    durationText = pkg.durationDays.toString()
                                    currency = pkg.currency
                                    quotaNote = pkg.quotaNote
                                    sortOrderText = pkg.sortOrder.toString()
                                    isActive = pkg.isActive
                                },
                                modifier = Modifier.testTag("admin_pkg_edit_${pkg.id}"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = "Edit paket",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(
                                onClick = { onDeletePackage(pkg.id) },
                                modifier = Modifier.testTag("admin_pkg_delete_${pkg.id}"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Hapus paket",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}
