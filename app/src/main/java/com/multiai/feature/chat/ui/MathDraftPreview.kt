package com.multiai.feature.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

sealed interface MathDraftSegment {
    data class Text(val value: String) : MathDraftSegment
    data class Formula(val node: MathFormulaNode) : MathDraftSegment
}

/**
 * Tokenizes composer text without rewriting the original draft.
 * Delimited math is recognized outside code spans; raw LaTeX is recognized only
 * when the complete trimmed input is a standalone expression.
 */
fun parseMathDraftSegments(value: String): List<MathDraftSegment> {
    if (value.isEmpty()) return emptyList()

    val segments = mutableListOf<MathDraftSegment>()
    var textStart = 0
    var index = 0
    var codeDelimiterLength = 0
    val codeDelimiterStack = mutableListOf<Int>()

    fun appendFormula(bodyStart: Int, bodyEnd: Int, tokenEnd: Int) {
        val body = value.substring(bodyStart, bodyEnd)
        if (body.isBlank()) return
        if (index > textStart) segments += MathDraftSegment.Text(value.substring(textStart, index))
        segments += MathDraftSegment.Formula(MathLatexParser.parse(body).asNode())
        index = tokenEnd
        textStart = tokenEnd
    }

    while (index < value.length) {
        if (value[index] == '`') {
            var end = index
            while (end < value.length && value[end] == '`') end++
            val runLength = end - index
            if (codeDelimiterStack.lastOrNull() == runLength) {
                codeDelimiterStack.removeAt(codeDelimiterStack.lastIndex)
            } else {
                codeDelimiterStack += runLength
            }
            codeDelimiterLength = codeDelimiterStack.lastOrNull() ?: 0
            index = end
            continue
        }

        if (codeDelimiterLength > 0 || isEscapedMathDelimiter(value, index)) {
            index++
            continue
        }

        when {
            value.startsWith("\\(", index) -> {
                val close = findMathClosing(value, "\\)", index + 2, allowNewline = false)
                if (close > index + 2) {
                    appendFormula(index + 2, close, close + 2)
                    continue
                }
            }
            value.startsWith("\\[", index) -> {
                val close = findMathClosing(value, "\\]", index + 2, allowNewline = true)
                if (close > index + 2) {
                    appendFormula(index + 2, close, close + 2)
                    continue
                }
            }
            value.startsWith("$$", index) -> {
                val close = findMathClosing(value, "$$", index + 2, allowNewline = true)
                if (close > index + 2) {
                    appendFormula(index + 2, close, close + 2)
                    continue
                }
            }
            value[index] == '$' -> {
                val next = value.getOrNull(index + 1)
                if (next != null && !next.isWhitespace() && next != '$') {
                    val close = findSingleDollarClosing(value, index + 1)
                    if (close > index + 1) {
                        val body = value.substring(index + 1, close)
                        if (!looksLikeCurrencyAmount(body)) {
                            appendFormula(index + 1, close, close + 1)
                            continue
                        }
                    }
                }
            }
        }
        index++
    }

    if (textStart < value.length) segments += MathDraftSegment.Text(value.substring(textStart))
    if (segments.isEmpty()) segments += MathDraftSegment.Text(value)

    if (segments.size == 1 && segments.single() is MathDraftSegment.Text) {
        val trimmed = value.trim()
        if (looksLikeStandaloneLatex(trimmed)) {
            val start = value.indexOf(trimmed)
            return buildList {
                if (start > 0) add(MathDraftSegment.Text(value.substring(0, start)))
                add(MathDraftSegment.Formula(MathLatexParser.parse(trimmed).asNode()))
                if (start + trimmed.length < value.length) {
                    add(MathDraftSegment.Text(value.substring(start + trimmed.length)))
                }
            }
        }
    }
    return segments
}

private fun looksLikeStandaloneLatex(value: String): Boolean {
    if (value.isEmpty() || value.any(Char::isWhitespace)) return false
    val knownCommand = listOf("\\frac", "\\sqrt", "\\int", "\\sum").any(value::startsWith)
    val compactScript = (value.contains('^') || value.contains('_')) && value.any(Char::isLetterOrDigit)
    if (!knownCommand && !compactScript) return false
    val parsed = MathLatexParser.parse(value)
    return parsed.consumedAll && parsed.asNode().toLatex().isNotBlank()
}

private fun findMathClosing(source: String, delimiter: String, start: Int, allowNewline: Boolean): Int {
    var cursor = start
    while (cursor <= source.length - delimiter.length) {
        if (!allowNewline && source[cursor] == '\n') return -1
        if (source.startsWith(delimiter, cursor) && !isEscapedMathDelimiter(source, cursor)) return cursor
        cursor++
    }
    return -1
}

private fun findSingleDollarClosing(source: String, start: Int): Int {
    var cursor = start
    while (cursor < source.length && source[cursor] != '\n') {
        if (source[cursor] == '$' && !isEscapedMathDelimiter(source, cursor) &&
            source.getOrNull(cursor - 1)?.isWhitespace() != true && source.getOrNull(cursor + 1) != '$') return cursor
        cursor++
    }
    return -1
}

private fun isEscapedMathDelimiter(source: String, index: Int): Boolean {
    var slashes = 0
    var cursor = index - 1
    while (cursor >= 0 && source[cursor] == '\\') { slashes++; cursor-- }
    return slashes % 2 == 1
}

private fun looksLikeCurrencyAmount(expression: String): Boolean {
    val value = expression.trim()
    if (value.isEmpty() || !value.first().isDigit()) return false
    val mathSyntax = value.any { it in "^_{}=+*/" } || Regex("""\\[A-Za-z]+""").containsMatchIn(value)
    if (mathSyntax) return false
    if (Regex("""^\d+(?:\.\d+)?[A-Za-z]""").containsMatchIn(value)) return false
    return true
}

fun serializeMathDraftSegments(segments: List<MathDraftSegment>): String =
    segments.joinToString(separator = "") { segment ->
        when (segment) {
            is MathDraftSegment.Text -> segment.value
            is MathDraftSegment.Formula -> "\$" + segment.node.toLatex() + "\$"
        }
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MathDraftPreview(value: String, onEditFormula: (index: Int, node: MathFormulaNode) -> Unit, modifier: Modifier = Modifier) {
    val segments = remember(value) { parseMathDraftSegments(value) }
    if (segments.none { it is MathDraftSegment.Formula }) return

    Surface(modifier = modifier, color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.32f), shape = MaterialTheme.shapes.small) {
        androidx.compose.foundation.layout.Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(text = "Pratinjau rumus", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                segments.forEachIndexed { index, segment ->
                    when (segment) {
                        is MathDraftSegment.Text -> if (segment.value.isNotEmpty()) {
                            Text(text = segment.value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                        }
                        is MathDraftSegment.Formula -> Surface(onClick = { onEditFormula(index, segment.node) }, color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.extraSmall) {
                            androidx.compose.foundation.layout.Box(modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
                                MathFormulaDisplay(segment.node)
                            }
                        }
                    }
                }
            }
        }
    }
}
