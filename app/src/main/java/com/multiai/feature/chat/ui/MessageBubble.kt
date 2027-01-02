package com.multiai.feature.chat.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Selection
import android.text.Spannable
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.text.style.ReplacementSpan
import android.util.TypedValue
import android.widget.TextView
import androidx.compose.animation.animateContentSize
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
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.SwapHoriz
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.multiai.core.common.security.SecretRedactor
import com.multiai.core.database.entity.MessageEntity
import com.multiai.core.designsystem.components.rainbowShimmerBorder
import com.multiai.core.designsystem.theme.LocalXiaoPreset
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonSpansFactory
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.latex.JLatexMathPlugin
import io.noties.markwon.inlineparser.MarkwonInlineParserPlugin
import kotlinx.coroutines.delay
import org.commonmark.node.Code

private sealed interface MessageSegment {
    data class Prose(val text: String) : MessageSegment
    data class CodeBlock(val language: String, val code: String) : MessageSegment
}

private class SoftInlineCodeSpan(
    private val bgColor: Int,
    private val textColor: Int,
    private val padHorizontalPx: Float,
    private val padVerticalPx: Float,
    private val cornerRadiusPx: Float,
) : ReplacementSpan() {

    private val rect = RectF()
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = bgColor
    }

    override fun getSize(
        paint: Paint,
        text: CharSequence,
        start: Int,
        end: Int,
        fm: Paint.FontMetricsInt?,
    ): Int {
        val prevTypeface = paint.typeface
        paint.typeface = Typeface.MONOSPACE
        val width = paint.measureText(text, start, end)
        val metrics = paint.fontMetricsInt
        paint.typeface = prevTypeface

        val padV = padVerticalPx.toInt()
        fm?.let {
            it.ascent = metrics.ascent - padV
            it.descent = metrics.descent + padV
            it.top = metrics.top - padV
            it.bottom = metrics.bottom + padV
        }
        return (width + padHorizontalPx * 2f).toInt()
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {
        val prevColor = paint.color
        val prevTypeface = paint.typeface
        paint.typeface = Typeface.MONOSPACE

        val textWidth = paint.measureText(text, start, end)
        val fm = paint.fontMetrics
        val boxTop = y + fm.ascent - padVerticalPx * 0.55f
        val boxBottom = y + fm.descent + padVerticalPx * 0.55f
        rect.set(
            x,
            boxTop,
            x + textWidth + padHorizontalPx * 2f,
            boxBottom,
        )

        val radius = cornerRadiusPx.coerceAtMost(rect.height() / 2f)
        canvas.drawRoundRect(rect, radius, radius, bgPaint)

        paint.color = textColor
        canvas.drawText(text, start, end, x + padHorizontalPx, y.toFloat(), paint)

        paint.color = prevColor
        paint.typeface = prevTypeface
    }
}

/**
 * Lightweight, anti-flicker code-fence parser.
 * Avoids heavy full Markdown AST re-allocation during rapid SSE token ticks.
 */
private fun splitIntoSegments(raw: String, isStreaming: Boolean): List<MessageSegment> {
    val lines = raw.split('\n')
    val result = mutableListOf<MessageSegment>()
    val prose = StringBuilder()
    fun flushProse() {
        if (prose.isNotEmpty()) {
            result += MessageSegment.Prose(prose.toString().trimEnd('\n'))
            prose.clear()
        }
    }
    var index = 0
    while (index < lines.size) {
        val line = lines[index]
        val fence = Regex("^ {0,3}(`{3,}|~{3,})(.*)$").matchEntire(line)
        if (fence != null) {
            flushProse()
            val marker = fence.groupValues[1]
            val language = fence.groupValues[2].trim().substringBefore(' ').ifBlank { if (isStreaming) "stream" else "code" }
            val code = StringBuilder()
            index++
            var closed = false
            while (index < lines.size) {
                val candidate = lines[index]
                val closeTrimmed = candidate.trimStart()
                val closesFence = closeTrimmed.firstOrNull() == marker.first() &&
                    closeTrimmed.takeWhile { it == marker.first() }.length >= marker.length &&
                    closeTrimmed.dropWhile { it == marker.first() }.isBlank()
                if (closesFence) { closed = true; index++; break }
                if (code.isNotEmpty()) code.append('\n')
                code.append(candidate)
                index++
            }
            if (code.isNotEmpty() || !isStreaming || closed) {
                result += MessageSegment.CodeBlock(language, code.toString().trimEnd('\n'))
            }
            continue
        }
        if (line.startsWith("    ") || line.startsWith("\t")) {
            flushProse()
            val code = StringBuilder()
            while (index < lines.size && (lines[index].startsWith("    ") || lines[index].startsWith("\t") || lines[index].isBlank())) {
                if (code.isNotEmpty()) code.append('\n')
                code.append(if (lines[index].startsWith("\t")) lines[index].drop(1) else lines[index].drop(4))
                index++
            }
            if (code.isNotEmpty()) result += MessageSegment.CodeBlock("code", code.toString().trimEnd('\n'))
            continue
        }
        if (prose.isNotEmpty()) prose.append('\n')
        prose.append(line)
        index++
    }
    flushProse()
    return result.ifEmpty { listOf(MessageSegment.Prose(raw)) }
}

@Composable
fun MessageBubble(
    message: MessageEntity,
    isStreaming: Boolean,
    onTogglePin: (MessageEntity) -> Unit,
    onForkFromHere: (MessageEntity) -> Unit,
    onAskSelectedMessage: (String, Boolean) -> Unit,
    onPasteMessageToComposer: (String) -> Unit,
    modifier: Modifier = Modifier,
    codeBlockRadius: Dp = 22.dp,
    inlineCodeRadius: Dp = 8.dp,
) {
    val isUser = message.role == "user"
    val preset = LocalXiaoPreset.current
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current

    val userShape = RoundedCornerShape(
        topStart = 20.dp,
        topEnd = 6.dp,
        bottomStart = 20.dp,
        bottomEnd = 20.dp,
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

                Surface(
                    shape = userShape,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.16f),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .widthIn(max = maxBubbleWidth)
                        .animateContentSize()
                        .rainbowShimmerBorder(
                            shape = userShape,
                            width = 1.5.dp,
                            smokeEnabled = true,
                            smokeIntensity = 0.22f,
                        ),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val segments = splitIntoSegments(message.content, isStreaming)
                        segments.forEach { segment ->
                            when (segment) {
                                is MessageSegment.Prose -> MarkdownText(
                                    text = if (isStreaming && segment == segments.last()) "${segment.text} ▍" else segment.text,
                                    sourceText = segment.text,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fillMaxWidth = false,
                                    inlineCodeRadius = inlineCodeRadius,
                                    onAskSelectedMessage = onAskSelectedMessage,
                                    onPasteMessageToComposer = onPasteMessageToComposer,
                                )
                                is MessageSegment.CodeBlock -> CodeBlockCard(
                                    language = segment.language,
                                    code = segment.code,
                                    cornerRadius = codeBlockRadius,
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
                val segments = splitIntoSegments(message.content, isStreaming)
                segments.forEach { segment ->
                    when (segment) {
                        is MessageSegment.Prose -> MarkdownText(
                            text = if (isStreaming && segment == segments.last()) "${segment.text} ▍" else segment.text,
                            sourceText = segment.text,
                            color = if (message.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            fillMaxWidth = true,
                            inlineCodeRadius = inlineCodeRadius,
                            onAskSelectedMessage = onAskSelectedMessage,
                            onPasteMessageToComposer = onPasteMessageToComposer,
                        )
                        is MessageSegment.CodeBlock -> CodeBlockCard(
                            language = segment.language,
                            code = segment.code,
                            cornerRadius = codeBlockRadius,
                            onCopy = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                clipboard.setText(AnnotatedString(SecretRedactor.redact(segment.code)))
                            },
                        )
                    }
                }
            }
        }

        // Native TextView long-press selects a word and keeps Android's selection handles.
        // Ask AI actions use only the range selected in the native selection toolbar.
        if (!isStreaming) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 2.dp)) {
                if (!isUser) IconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        clipboard.setText(AnnotatedString(SecretRedactor.redact(message.content)))
                    },
                    modifier = Modifier.testTag("copy_message_button"),
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy message", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onTogglePin(message) }, modifier = Modifier.testTag("pin_message_button")) {
                    Icon(
                        imageVector = if (message.isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                        contentDescription = stringResource(R.string.cd_pin_message),
                        tint = if (message.isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
                IconButton(onClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onForkFromHere(message) }, modifier = Modifier.testTag("fork_message_button")) {
                    Icon(Icons.Rounded.AccountTree, contentDescription = stringResource(R.string.cd_fork_thread), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
                message.modelId?.let { model ->
                    Text(text = model, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f), modifier = Modifier.padding(start = 4.dp))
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
    sourceText: String,
    color: Color,
    fillMaxWidth: Boolean = true,
    inlineCodeRadius: Dp = 8.dp,
    onAskSelectedMessage: (String, Boolean) -> Unit,
    onPasteMessageToComposer: (String) -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val style = MaterialTheme.typography.bodyLarge
    val textSizePx = with(density) { style.fontSize.toPx() }
    val lineHeightPx = with(density) { style.lineHeight.toPx() }
    val padHorizontalPx = with(density) { 6.dp.toPx() }
    val padVerticalPx = with(density) { 2.dp.toPx() }
    val cornerRadiusPx = with(density) { inlineCodeRadius.toPx() }
    val latestSourceText = rememberUpdatedState(sourceText)
    val latestAskSelected = rememberUpdatedState(onAskSelectedMessage)
    val latestPasteSelected = rememberUpdatedState(onPasteMessageToComposer)
    val pillBgArgb = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f).toArgb()
    val pillTextArgb = MaterialTheme.colorScheme.onSurface.toArgb()

    val markwon = remember(context, textSizePx, pillBgArgb, pillTextArgb, cornerRadiusPx) {
        Markwon.builder(context)
            .usePlugin(
                JLatexMathPlugin.create(textSizePx) { builder ->
                    builder.inlinesEnabled(true)
                },
            )
            .usePlugin(MarkwonInlineParserPlugin.create())
            .usePlugin(
                object : AbstractMarkwonPlugin() {
                    override fun configureTheme(builder: MarkwonTheme.Builder) {
                        builder.codeBackgroundColor(pillBgArgb)
                        builder.codeTextColor(pillTextArgb)
                    }

                    override fun configureSpansFactory(builder: MarkwonSpansFactory.Builder) {
                        builder.setFactory(Code::class.java) { _, _ ->
                            SoftInlineCodeSpan(
                                bgColor = pillBgArgb,
                                textColor = pillTextArgb,
                                padHorizontalPx = padHorizontalPx,
                                padVerticalPx = padVerticalPx,
                                cornerRadiusPx = cornerRadiusPx,
                            )
                        }
                    }
                },
            )
            .build()
    }
    val normalizedText = remember(text) {
        MarkdownMathSyntax.normalizeInlineLatex(text)
    }

    AndroidView(
        modifier = if (fillMaxWidth) Modifier.fillMaxWidth() else Modifier.wrapContentWidth(),
        factory = { viewContext ->
            TextView(viewContext).apply {
                setTextIsSelectable(true)
                val selectableView = this
                customSelectionActionModeCallback = object : ActionMode.Callback {
                    override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                        menu.add(0, 9100, 1, "Copy")
                        menu.add(0, 9103, 2, "Select all")
                        menu.add(0, 9101, 10, "Ask AI in this chat")
                        menu.add(0, 9102, 11, "Ask AI in a new chat")
                        menu.add(0, 9104, 12, "Insert into composer")
                        return true
                    }

                    override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

                    override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                        val renderedText = selectableView.text
                        if (item.itemId == 9103) {
                            (renderedText as? Spannable)?.let { Selection.setSelection(it, 0, it.length) }
                            return true
                        }
                        val start = selectableView.selectionStart
                        val end = selectableView.selectionEnd
                        if (start < 0 || end <= start || end > renderedText.length) return false
                        val selected = MarkdownMathSyntax.restoreLatexSourceForCopy(
                            renderedText.subSequence(start, end).toString(),
                            latestSourceText.value,
                        )
                        when (item.itemId) {
                            9100 -> {
                                val clipboard = viewContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("selected message text", SecretRedactor.redact(selected)))
                                mode.finish()
                                return true
                            }
                            9101, 9102 -> {
                                val inNewThread = item.itemId == 9102
                                mode.finish()
                                if (selected.isNotBlank()) latestAskSelected.value(selected, inNewThread)
                                return true
                            }
                            9104 -> {
                                mode.finish()
                                if (selected.isNotBlank()) latestPasteSelected.value(selected)
                                return true
                            }
                            else -> return false
                        }
                    }

                    override fun onDestroyActionMode(mode: ActionMode) = Unit
                }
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
    cornerRadius: Dp = 22.dp,
    onCopy: () -> Unit,
) {
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    val clampedRadius = cornerRadius.coerceIn(20.dp, 24.dp)
    val cardShape = RoundedCornerShape(clampedRadius)
    val cardBackground = Color(0xFF121316)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(cardBackground)
            .rainbowShimmerBorder(
                shape = cardShape,
                width = 1.15.dp,
                smokeEnabled = false,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = language.lowercase(),
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFE2E4E9),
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
                    tint = if (copied) MaterialTheme.colorScheme.primary else Color(0xFFE2E4E9),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 14.dp),
        ) {
            Text(
                text = code,
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFFF3F4F6),
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}
