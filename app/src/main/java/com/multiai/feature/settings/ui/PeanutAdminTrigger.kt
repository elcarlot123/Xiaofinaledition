package com.multiai.feature.settings.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.R

/**
 * Discreet "peanut-sized" admin gate trigger placed inside the navigation drawer footer.
 *
 * Ergonomics & Security:
 * - Visual size ~10.dp wide subtle pill so it blends quietly into drawer chrome.
 * - Reserves full 48.dp minimum accessible touch target via `minimumInteractiveComponentSize()`.
 * - Activates on EITHER long-press OR triple-tap within 900ms, firing haptic feedback.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PeanutAdminTrigger(
    onTriggerAdminGate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val description = stringResource(R.string.cd_peanut_admin_trigger)
    var tapCount by remember { mutableIntStateOf(0) }
    var lastTapMs by remember { mutableLongStateOf(0L) }
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(48.dp)
            .semantics { contentDescription = description }
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    val now = System.currentTimeMillis()
                    if (now - lastTapMs <= 900L) {
                        tapCount += 1
                    } else {
                        tapCount = 1
                    }
                    lastTapMs = now
                    if (tapCount >= 3) {
                        tapCount = 0
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onTriggerAdminGate()
                    }
                },
                onLongClick = {
                    tapCount = 0
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onTriggerAdminGate()
                },
            )
            .testTag("peanut_admin_trigger"),
    ) {
        Box(
            modifier = Modifier
                .size(width = 12.dp, height = 7.dp)
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)),
        )
    }
}
