package com.multiai.feature.voucher.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.multiai.core.common.time.ServerClock
import com.multiai.core.designsystem.theme.LocalXiaoPreset

/**
 * Displays a gentle UTC grace warning banner when voucher remaining time < 24h
 * or when local device clock skew is detected.
 * Always shows only the masked short fingerprint (never raw ANDROID_ID or full hash).
 */
@Composable
fun VoucherUtcWarningBanner(
    expiresAtUtcMs: Long?,
    shortFingerprint: String,
    onOpenVoucher: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val withinGrace = ServerClock.isWithinGraceWindow(expiresAtUtcMs)
    val skewed = ServerClock.clockSkewDetected()
    val showBanner = withinGrace || skewed
    val preset = LocalXiaoPreset.current

    AnimatedVisibility(visible = showBanner, modifier = modifier) {
        Surface(
            onClick = onOpenVoucher,
            shape = RoundedCornerShape(14.dp),
            color = preset.warning.copy(alpha = 0.14f),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = preset.warning,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = if (withinGrace) {
                        "Voucher expiring soon (${ServerClock.formatRemainingShort(expiresAtUtcMs)}) • Device $shortFingerprint"
                    } else {
                        "Clock skew detected — expiry anchored to UTC server • Device $shortFingerprint"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
