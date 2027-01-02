package com.multiai.core.designsystem.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.content.ClipDescription
import com.example.R

/**
 * Gemini-inspired floating capsule composer with quota-saver compact mode toggle,
 * inline attachment controls, compact mode toggle, and spring send/stop action.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CapsuleComposer(
    value: String,
    onValueChange: (String) -> Unit,
    isStreaming: Boolean,
    chatEnabled: Boolean,
    compactMode: Boolean,
    onToggleCompactMode: () -> Unit,
    attachmentControls: @Composable () -> Unit,
    onSend: () -> Unit,
    onCancelStream: () -> Unit,
    onOpenMathEditor: () -> Unit = {},
    draftPreview: @Composable () -> Unit = {},
    hasAttachments: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val composerDropTarget = androidx.compose.runtime.remember(value, onValueChange) {
        object : DragAndDropTarget {
            override fun onDrop(event: androidx.compose.ui.draganddrop.DragAndDropEvent): Boolean {
                val clip = event.toAndroidDragEvent().clipData ?: return false
                if (clip.itemCount == 0) return false
                val droppedText = clip.getItemAt(0).coerceToText(context).toString()
                if (droppedText.isBlank()) return false
                onValueChange(if (value.isBlank()) droppedText else value.trimEnd() + "\n" + droppedText)
                return true
            }
        }
    }
    val canSend = (value.isNotBlank() || hasAttachments) && chatEnabled && !isStreaming

    val actionBg by animateColorAsState(
        targetValue = when {
            isStreaming -> MaterialTheme.colorScheme.error
            canSend -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.surfaceVariant
        },
        animationSpec = spring(),
        label = "composer_action_bg",
    )
    val actionFg = when {
        isStreaming -> MaterialTheme.colorScheme.onError
        canSend -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    }

    val composerShape = RoundedCornerShape(28.dp)
    val compactToggleShape = RoundedCornerShape(14.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Surface(
            shape = composerShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .rainbowShimmerBorder(
                    shape = composerShape,
                    width = 1.25.dp,
                    smokeEnabled = true,
                    smokeIntensity = 0.24f,
                ),
        ) {
            Column(modifier = Modifier.padding(top = 10.dp, bottom = 6.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 6.dp),
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = if (chatEnabled) {
                                stringResource(R.string.composer_placeholder)
                            } else {
                                "Chat locked — activate voucher or verify relay"
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        enabled = chatEnabled,
                        maxLines = 5,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .dragAndDropTarget(
                                shouldStartDragAndDrop = { event ->
                                    event.toAndroidDragEvent().clipDescription.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN)
                                },
                                target = composerDropTarget,
                            )
                            .testTag("composer_input"),
                    )
                }
                draftPreview()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            attachmentControls()
                        }

                        Surface(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onOpenMathEditor()
                            },
                            enabled = chatEnabled,
                            shape = compactToggleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .testTag("math_editor_button"),
                        ) {
                            Text(
                                text = "∑",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }

                        Surface(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onToggleCompactMode()
                            },
                            shape = compactToggleShape,
                            color = if (compactMode) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                            },
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .then(
                                    if (compactMode) {
                                        Modifier.rainbowShimmerBorder(
                                            shape = compactToggleShape,
                                            width = 1.dp,
                                            alpha = 0.7f,
                                            smokeEnabled = false,
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .testTag("compact_mode_toggle"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Bolt,
                                    contentDescription = stringResource(R.string.cd_compact_mode),
                                    tint = if (compactMode) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = if (compactMode) "Compact" else "Standard",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (compactMode) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (isStreaming) onCancelStream() else if (canSend) onSend()
                        },
                        enabled = isStreaming || canSend,
                        modifier = Modifier.testTag(if (isStreaming) "stop_stream_button" else "send_message_button"),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(actionBg),
                        ) {
                            Icon(
                                imageVector = if (isStreaming) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                                contentDescription = stringResource(
                                    if (isStreaming) R.string.cd_stop_streaming else R.string.cd_send_message,
                                ),
                                tint = actionFg,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
