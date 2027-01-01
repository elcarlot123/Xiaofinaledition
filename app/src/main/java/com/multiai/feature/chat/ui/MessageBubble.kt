package com.multiai.feature.chat.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import io.noties.markwon.Markwon
import io.noties.markwon.ext.latex.JLatexMathPlugin
import io.noties.markwon.inlineparser.MarkwonInlineParserPlugin
import com.example.R
import com.multiai.core.common.security.SecretRedactor
import com.multiai.core.database.entity.MessageEntity
import com.multiai.core.designsystem.theme.LocalXiaoPreset
import kotlinx.coroutines.delay

private sealed interface MessageSegment {
    data class Prose(val text: String) : MessageSegment
    data class CodeBlock(val language: String, val code: String) : MessageSegment
}

/**
 * Lightweight, anti-flicker code-fence parser.
 * Avoids heavy full Markdown AST re-allocation during rapid SSE token ticks.
 */
private fun splitIntoSegments(raw: String, isStreaming: Boolean): List<MessageSegment> {
    if (!raw.contains("```")) {
        return listOf(MessageSegment.Prose(raw))
    }
    val segments = mutableListOf<MessageSegment>()
    val parts = raw.split("```")
    parts.forEachIndexed { index, part ->
        if (index % 2 == 0) {
            if (part.isNotBlank()) segments.add(MessageSegment.Prose(part.trim('\n')))
        } else {
            val firstNewline = part.indexOf('\n')
            val lang: String
            val codeBody: String
            if (firstNewline >= 0) {
                lang = part.substring(0, firstNewline).trim().ifEmpty { "code" }
                codeBody = part.substring(firstNewline + 1).trimEnd()
            } else {
                lang = if (isStreaming) "stream" else "code"
                codeBody = part
            }
            if (codeBody.isNotEmpty() || !isStreaming) {
                segments.add(MessageSegment.CodeBlock(language = lang, code = codeBody))
            }
        }
    }
    return if (segments.isEmpty()) listOf(MessageSegment.Prose(raw)) else segments
}

@Composable
fun MessageBubble(
    message: MessageEntity,
    isStreaming: Boolean,
    onTogglePin: (MessageEntity) -> Unit,
    onForkFromHere: (MessageEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isUser = message.role == "user"
    val preset = LocalXiaoPreset.current
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current

    // Only re-split fenced blocks when content changes cleanly; avoids heavy AST churn per tick
    val segments = remember(message.content, isStreaming) {
        splitIntoSegments(message.content, isStreaming)
    }

    val userShape = RoundedCornerShape(
        topStart = 20.dp,
        topEnd = 6.dp,
        bottomStart = 20.dp,
        bottomEnd = 20.dp,
    )

    // Slow, continuous rainbow shimmering glow along the user bubble border
    val shimmerTransition = rememberInfiniteTransition(label = "user_bubble_rainbow_shimmer")
    val shimmerPhase by shimmerTransition.animateFloat(
        initialValue = -1f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "user_bubble_rainbow_phase",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
    ) {
        // Fallback badge & pin pill header
        if (!isUser && (!message.fallbackModelBadge.isNullOrBlank() || message.isPinned)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 4.dp, start = 4.dp),
            ) {
                message.fallbackModelBadge?.let { badge ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = preset.warning.copy(alpha = 0.16f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SwapHoriz,
                                contentDescription = null,
                                tint = preset.warning,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = preset.warning,
                            )
                        }
                    }
                }
                if (message.isPinned) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    ) {
                        Text(
                            text = "Pinned",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }

        if (isUser) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val maxBubbleWidth = (maxWidth * 0.80f).coerceAtMost(560.dp)
                val rainbowGlowBrush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFFFF5F6D).copy(alpha = 0.85f),
                        Color(0xFFFFC371).copy(alpha = 0.85f),
                        Color(0xFF4ADE80).copy(alpha = 0.85f),
                        Color(0xFF38BDF8).copy(alpha = 0.90f),
                        Color(0xFFA855F7).copy(alpha = 0.90f),
                        Color(0xFFF472B6).copy(alpha = 0.85f),
                        Color(0xFFFF5F6D).copy(alpha = 0.85f),
                    ),
                    start = Offset(x = shimmerPhase * 520f, y = 0f),
                    end = Offset(x = (shimmerPhase + 1.4f) * 520f, y = 240f),
                )

                Surface(
                    shape = userShape,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.16f),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .widthIn(max = maxBubbleWidth)
                        .animateContentSize()
                        .border(
                            width = 1.5.dp,
                            brush = rainbowGlowBrush,
                            shape = userShape,
                        ),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        segments.forEach { segment ->
                            when (segment) {
                                is MessageSegment.Prose -> {
                                    MarkdownText(
                                        text = if (isStreaming && segment == segments.last()) {
                                            "${segment.text} ▍"
                                        } else {
                                            segment.text
                                        },
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fillMaxWidth = false,
                                    )
                                }
                                is MessageSegment.CodeBlock -> {
                                    CodeBlockCard(
                                        language = segment.language,
                                        code = segment.code,
                                        onCopy = {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            clipboard.setText(AnnotatedString(SecretRedactor.redact(segment.code)))
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (message.isError) {
                            Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.error.copy(alpha = 0.13f))
                                .border(
                                    width = 0.75.dp,
                                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.45f),
                                    shape = RoundedCornerShape(14.dp),
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        } else {
                            Modifier.padding(horizontal = 2.dp, vertical = 4.dp)
                        },
                    ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                segments.forEach { segment ->
                    when (segment) {
                        is MessageSegment.Prose -> {
                            MarkdownText(
                                text = if (isStreaming && segment == segments.last()) {
                                    "${segment.text} ▍"
                                } else {
                                    segment.text
                                },
                                color = if (message.isError) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                fillMaxWidth = true,
                            )
                        }
                        is MessageSegment.CodeBlock -> {
                            CodeBlockCard(
                                language = segment.language,
                                code = segment.code,
                                onCopy = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    clipboard.setText(AnnotatedString(SecretRedactor.redact(segment.code)))
                                },
                            )
                        }
                    }
                }
            }
        }

        // Action row for assistant messages (48dp accessible IconButtons)
        if (!isUser && !isStreaming) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 2.dp),
            ) {
                IconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        clipboard.setText(AnnotatedString(SecretRedactor.redact(message.content)))
                    },
                    modifier = Modifier.testTag("copy_message_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Copy message",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
                IconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onTogglePin(message)
                    },
                    modifier = Modifier.testTag("pin_message_button"),
                ) {
                    Icon(
                        imageVector = if (message.isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                        contentDescription = stringResource(R.string.cd_pin_message),
                        tint = if (message.isPinned) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(16.dp),
                    )
                }
                IconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onForkFromHere(message)
                    },
                    modifier = Modifier.testTag("fork_message_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AccountTree,
                        contentDescription = stringResource(R.string.cd_fork_thread),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
                message.modelId?.let { model ->
                    Text(
                        text = model,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        }
    }
}


/**
 * Renders Markdown and LaTeX with Android-native TextView spans/drawables.
 * Kept inside the existing Compose bubble so the surrounding UI remains unchanged.
 */
@Composable
private fun MarkdownText(
    text: String,
    color: Color,
    fillMaxWidth: Boolean = true,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val style = MaterialTheme.typography.bodyLarge
    val textSizePx = with(density) { style.fontSize.toPx() }
    val lineHeightPx = with(density) { style.lineHeight.toPx() }
    val markwon = remember(context, textSizePx) {
        Markwon.builder(context)
            .usePlugin(
                JLatexMathPlugin.create(textSizePx) { builder ->
                    builder.inlinesEnabled(true)
                },
            )
            .usePlugin(MarkwonInlineParserPlugin.create())
            .build()
    }
    val normalizedText = remember(text) {
        MarkdownMathSyntax.normalizeInlineLatex(text)
    }

    AndroidView(
        modifier = if (fillMaxWidth) Modifier.fillMaxWidth() else Modifier.wrapContentWidth(),
        factory = { viewContext ->
            TextView(viewContext).apply {
                includeFontPadding = false
                setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizePx)
                setTextColor(color.toArgb())
                setLineSpacing((lineHeightPx - textSizePx).coerceAtLeast(0f), 1f)
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                markwon.setMarkdown(this, normalizedText)
                tag = normalizedText
            }
        },
        update = { textView ->
            textView.setTextColor(color.toArgb())
            // Parent recompositions can call update even when this message is unchanged.
            // Avoid replacing the native TextView's Markdown/LaTeX spans in that case.
            if (textView.tag != normalizedText) {
                textView.tag = normalizedText
                markwon.setMarkdown(textView, normalizedText)
            }
        },
    )
}

@Composable
private fun CodeBlockCard(
    language: String,
    code: String,
    onCopy: () -> Unit,
) {
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.background)
            .border(
                width = 0.75.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                shape = RoundedCornerShape(12.dp),
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                .padding(start = 12.dp, end = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = language.lowercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            IconButton(
                onClick = {
                    copied = true
                    onCopy()
                },
                modifier = Modifier.testTag("copy_code_block_button"),
            ) {
                Icon(
                    imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                    contentDescription = stringResource(R.string.cd_copy_code),
                    tint = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(12.dp),
        ) {
            Text(
                text = code,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.height(2.dp))
    }
}
