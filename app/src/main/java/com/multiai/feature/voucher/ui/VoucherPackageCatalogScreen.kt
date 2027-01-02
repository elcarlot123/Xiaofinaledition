package com.multiai.feature.voucher.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ConfirmationNumber
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.multiai.core.database.entity.VoucherPackageEntity
import com.multiai.core.designsystem.components.HairlineDivider
import com.multiai.core.designsystem.components.SoftSquareBackdrop
import com.multiai.core.designsystem.components.rainbowShimmerBorder
import com.multiai.feature.voucher.domain.ManualPaymentConfig
import com.multiai.feature.voucher.domain.WhatsAppOrderBuilder
import com.multiai.feature.voucher.domain.repository.VoucherPackageRepository

/**
 * Buyer-facing catalog picker opened from the hamburger drawer.
 * Displays ONLY active commercial metadata (price, duration, quota note).
 * Final activation, expiry (UTC server), and 1:1 device binding still go through ActivationScreen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoucherPackageCatalogScreen(
    packages: List<VoucherPackageEntity>,
    selectedPackageId: String?,
    isRefreshing: Boolean,
    statusMessage: String?,
    isStatusError: Boolean = false,
    relayLive: Boolean,
    onSelectPackage: (VoucherPackageEntity) -> Unit,
    onRefreshCatalog: () -> Unit,
    onPrepareWhatsAppOrder: (VoucherPackageEntity) -> WhatsAppOrderBuilder.OrderLaunchPlan = { pkg ->
        WhatsAppOrderBuilder.resolveOrderPlan("", pkg, "••••")
    },
    onContinueToActivation: (packageId: String, packageLabel: String) -> Unit,
    onOpenActivationDirect: () -> Unit = {},
    onBack: () -> Unit,
    tenantAvailable: Boolean = true,
    manualPaymentConfig: ManualPaymentConfig? = null,
) {
    BackHandler { onBack() }
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val selected = packages.firstOrNull { it.id == selectedPackageId }

    var fallbackState by remember { mutableStateOf<WhatsAppOrderFallbackState?>(null) }

    SoftSquareBackdrop(modifier = Modifier.testTag("voucher_package_catalog_screen")) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    navigationIcon = {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("catalog_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                            )
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = "Pilih Paket Voucher",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = if (relayLive) "Sinkron dengan server relay" else "Katalog lokal perangkat",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = onRefreshCatalog,
                            enabled = !isRefreshing,
                            modifier = Modifier.testTag("catalog_refresh_button"),
                        ) {
                            if (isRefreshing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Muat ulang katalog",
                                )
                            }
                        }
                    },
                )
            },
            bottomBar = {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    tonalElevation = 8.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        HairlineDivider()
                        AnimatedVisibility(visible = selected != null) {
                            selected?.let { pkg ->
                                val label = "${pkg.name} • ${pkg.durationDays} hari • ${VoucherPackageRepository.formatPrice(pkg.priceIdr, pkg.currency)}"
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Paket Dipilih",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            Text(
                                                text = "${pkg.name} • ${pkg.durationDays} hari",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                        }
                                        Text(
                                            text = VoucherPackageRepository.formatPrice(pkg.priceIdr, pkg.currency),
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    Button(
                                        onClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            when (val plan = onPrepareWhatsAppOrder(pkg)) {
                                                is WhatsAppOrderBuilder.OrderLaunchPlan.Ready -> {
                                                    val launched = if (WhatsAppOrderBuilder.isSafeWhatsAppOrderUrl(plan.waUrl)) {
                                                        runCatching {
                                                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(plan.waUrl))
                                                            context.startActivity(intent)
                                                        }.isSuccess
                                                    } else {
                                                        false
                                                    }
                                                    if (!launched) {
                                                        fallbackState = WhatsAppOrderFallbackState(
                                                            packageId = pkg.id,
                                                            packageLabel = label,
                                                            title = "WhatsApp Tidak Tersedia",
                                                            reason = "Tidak dapat membuka aplikasi WhatsApp di perangkat ini. " +
                                                                "Salin pesan pesanan di bawah ini lalu kirim ke +${plan.sellerNumber}.",
                                                            redactedMessage = plan.redactedMessage,
                                                        )
                                                    }
                                                }
                                                is WhatsAppOrderBuilder.OrderLaunchPlan.Fallback -> {
                                                    fallbackState = WhatsAppOrderFallbackState(
                                                        packageId = pkg.id,
                                                        packageLabel = label,
                                                        title = "Order Voucher Manual",
                                                        reason = plan.reason,
                                                        redactedMessage = plan.redactedMessage,
                                                    )
                                                }
                                            }
                                        },
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(50.dp)
                                            .rainbowShimmerBorder(
                                                shape = RoundedCornerShape(16.dp),
                                                width = 1.dp,
                                                alpha = 0.68f,
                                                smokeEnabled = false,
                                            )
                                            .testTag("order_via_whatsapp_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.Chat,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.size(8.dp))
                                        Text("Pesan via WhatsApp Penjual")
                                    }
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onOpenActivationDirect()
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("already_have_voucher_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Key,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.size(8.dp))
                            Text("Sudah Punya Kode Voucher? Aktivasi")
                        }
                    }
                }
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                statusMessage?.let { msg ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isStatusError) {
                            MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
                        } else {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .testTag("catalog_status_banner"),
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isStatusError) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("buyer_manual_payment_panel"),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Pembayaran Penjual", style = MaterialTheme.typography.titleSmall)
                        if (!tenantAvailable || manualPaymentConfig == null) {
                            Text(
                                "Belum dikonfigurasi untuk tenant ini.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("buyer_manual_payment_unconfigured"),
                            )
                        } else {
                            Text(manualPaymentConfig.methodLabel, style = MaterialTheme.typography.titleSmall)
                            Text(manualPaymentConfig.instructions, style = MaterialTheme.typography.bodySmall)
                            Text(
                                manualPaymentConfig.qrisPayload,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("buyer_manual_payment_qris_payload"),
                            )
                        }
                    }
                }

                if (packages.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 28.dp)
                            .testTag("voucher_catalog_empty_state"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ConfirmationNumber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.size(48.dp),
                        )
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = if (tenantAvailable) "Belum ada paket voucher" else "Tenant buyer belum tersedia",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (tenantAvailable) {
                                "Daftar akan terisi setelah admin menyimpan dan mengaktifkan paket di Settings, " +
                                    "atau tekan ikon muat ulang untuk mengambil paket dari server."
                            } else {
                                "Katalog tidak dimuat karena sesi buyer belum menyediakan tenant yang valid. " +
                                    "Tidak ada fallback ke katalog legacy."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "Harga bersifat informatif. Hubungi admin untuk mendapatkan kode voucher resmi, " +
                                        "lalu aktifkan agar masa berlaku diverifikasi oleh UTC server.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }

                        items(packages, key = { it.id }) { pkg ->
                            val isSelected = pkg.id == selectedPackageId
                            val borderColor by animateColorAsState(
                                targetValue = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
                                },
                                animationSpec = spring(),
                                label = "package_border",
                            )
                            Surface(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelectPackage(pkg)
                                },
                                shape = RoundedCornerShape(18.dp),
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
                                } else {
                                    MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (isSelected) {
                                            Modifier.rainbowShimmerBorder(
                                                shape = RoundedCornerShape(18.dp),
                                                width = 1.dp,
                                                alpha = 0.7f,
                                                smokeEnabled = false,
                                            )
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .border(
                                        width = if (isSelected) 1.5.dp else 0.75.dp,
                                        color = borderColor,
                                        shape = RoundedCornerShape(18.dp),
                                    )
                                    .testTag("voucher_package_card_${pkg.id}"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = pkg.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Rounded.CheckCircle,
                                                contentDescription = "Paket dipilih",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(
                                            text = VoucherPackageRepository.formatPrice(pkg.priceIdr, pkg.currency),
                                            style = MaterialTheme.typography.headlineSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant,
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Schedule,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(13.dp),
                                                )
                                                Text(
                                                    text = "${pkg.durationDays} hari",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                )
                                            }
                                        }
                                    }

                                    if (pkg.quotaNote.isNotBlank()) {
                                        Text(
                                            text = pkg.quotaNote,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        fallbackState?.let { fallback ->
            AlertDialog(
                onDismissRequest = { fallbackState = null },
                modifier = Modifier.testTag("wa_order_fallback_dialog"),
                title = {
                    Text(
                        text = fallback.title,
                        style = MaterialTheme.typography.titleMedium,
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = fallback.reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 180.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            Text(
                                text = fallback.redactedMessage,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .padding(12.dp)
                                    .testTag("wa_order_message_preview"),
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                val clipboard = context.getSystemService(ClipboardManager::class.java)
                                clipboard?.setPrimaryClip(
                                    ClipData.newPlainText("Order Voucher 肖 Api Pro", fallback.redactedMessage),
                                )
                                Toast.makeText(context, "Pesan order disalin (tanpa secret).", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("copy_wa_order_message_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.size(8.dp))
                            Text("Salin Pesan Order")
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            fallbackState = null
                            onContinueToActivation(fallback.packageId, fallback.packageLabel)
                        },
                        modifier = Modifier.testTag("fallback_continue_activation_button"),
                    ) {
                        Text("Lanjutkan ke Aktivasi Voucher")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { fallbackState = null },
                        modifier = Modifier.testTag("fallback_close_button"),
                    ) {
                        Text("Tutup")
                    }
                },
            )
        }
    }
}

private data class WhatsAppOrderFallbackState(
    val packageId: String,
    val packageLabel: String,
    val title: String,
    val reason: String,
    val redactedMessage: String,
)
