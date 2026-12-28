package com.multiai.feature.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.example.R
import com.multiai.core.common.security.SecretRedactor
import com.multiai.core.database.entity.MessageEntity
import com.multiai.core.designsystem.theme.LocalXiaoPreset
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicReference
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.TextView
import io.noties.markwon.Markwon
import io.noties.markwon.ext.latex.JLatexMathPlugin
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.inlineparser.MarkwonInlineParserPlugin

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

        Surface(
            shape = RoundedCornerShape(
                topStart = if (isUser) 20.dp else 6.dp,
                topEnd = if (isUser) 6.dp else 20.dp,
                bottomStart = 20.dp,
                bottomEnd = 20.dp,
            ),
            color = when {
                isUser -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f)
                message.isError -> MaterialTheme.colorScheme.error.copy(alpha = 0.13f)
                else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)
            },
            modifier = Modifier
                .widthIn(max = 560.dp)
                .then(
                    if (isUser || message.isError) {
                        Modifier.border(
                            width = 0.75.dp,
                            color = if (message.isError) {
                                MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
                            },
                            shape = RoundedCornerShape(
                                topStart = if (isUser) 20.dp else 6.dp,
                                topEnd = if (isUser) 6.dp else 20.dp,
                                bottomStart = 20.dp,
                                bottomEnd = 20.dp,
                            ),
                        )
                    } else {
                        Modifier
                    },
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
                                color = if (message.isError) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                isStreaming = isStreaming,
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
 * Native Markdown + LaTeX renderer hosted inside the existing Compose bubble.
 * The Markwon instance is cached; parsing is limited to the current prose segment.
 */
@Composable
private fun MarkdownText(
    text: String,
    color: androidx.compose.ui.graphics.Color,
    isStreaming: Boolean,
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
            .usePlugin(TablePlugin.create())
            .build()
    }
    val normalizedText = remember(text, isStreaming) {
        MarkdownMathSyntax.normalize(text, isStreaming)
    }
    val lastRenderedMarkdown = remember { AtomicReference<String?>(null) }

    AndroidView(
        modifier = Modifier.fillMaxWidth(),
        factory = { viewContext ->
            TextView(viewContext).apply {
                includeFontPadding = false
                setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizePx)
                setTextColor(color.toArgb())
                setLineSpacing((lineHeightPx - textSizePx).coerceAtLeast(0f), 1f)
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                markwon.setMarkdown(this, normalizedText)
                lastRenderedMarkdown.set(normalizedText)
            }
        },
        update = { textView ->
            textView.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizePx)
            textView.setTextColor(color.toArgb())
            textView.setLineSpacing((lineHeightPx - textSizePx).coerceAtLeast(0f), 1f)
            if (lastRenderedMarkdown.get() != normalizedText) {
                markwon.setMarkdown(textView, normalizedText)
                lastRenderedMarkdown.set(normalizedText)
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
