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
 * Recognizes dollar-delimited math in a composer draft.
 *
 * Supported delimiters are $...$ for inline math and $$...$$ for display math.
 * Display delimiters are matched first. Escaped dollars and Markdown code spans
 * remain plain text. Unwrapped LaTeX is recognized only when the entire trimmed
 * draft is a supported standalone expression.
 */
fun parseMathDraftSegments(value: String): List<MathDraftSegment> {
    if (value.isEmpty()) return emptyList()

    val segments = mutableListOf<MathDraftSegment>()
    var textStart = 0
    var index = 0

    fun appendFormula(bodyStart: Int, bodyEnd: Int, tokenEnd: Int) {
        val body = value.substring(bodyStart, bodyEnd)
        if (body.isBlank()) return
        if (index > textStart) {
            segments += MathDraftSegment.Text(value.substring(textStart, index))
        }
        segments += MathDraftSegment.Formula(MathLatexParser.parse(body).asNode())
        index = tokenEnd
        textStart = tokenEnd
    }

    while (index < value.length) {
        if (value[index] == '`') {
            val runLength = countRun(value, index, '`')
            val close = findMatchingBacktickRun(value, index + runLength, runLength)
            if (close >= 0) {
                index = close + runLength
                continue
            }
            index += runLength
            continue
        }

        if (isEscapedMathDelimiter(value, index)) {
            index++
            continue
        }

        val delimiter = when {
            value.startsWith("$$", index) -> "$$"
            value[index] == '$' -> "$"
            else -> null
        }

        if (delimiter == null) {
            index++
            continue
        }

        val bodyStart = index + delimiter.length
        if (delimiter == "$" && (
                bodyStart >= value.length ||
                    value[bodyStart].isWhitespace() ||
                    value[bodyStart] == '$'
            )
        ) {
            index++
            continue
        }

        val close = findDollarClosing(value, delimiter, bodyStart)
        if (close < 0) {
            index += delimiter.length
            continue
        }

        if (delimiter == "$") {
            val previous = value.getOrNull(close - 1)
            val next = value.getOrNull(close + 1)
            if (previous == null || previous.isWhitespace() || next?.isDigit() == true) {
                index = close + 1
                continue
            }
            val body = value.substring(bodyStart, close)
            if (looksLikeCurrencyAmount(body)) {
                index = close + 1
                continue
            }
        }

        appendFormula(bodyStart, close, close + delimiter.length)
    }

    if (textStart < value.length) {
        segments += MathDraftSegment.Text(value.substring(textStart))
    }
    if (segments.isEmpty()) {
        segments += MathDraftSegment.Text(value)
    }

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

private fun countRun(source: String, start: Int, char: Char): Int {
    var end = start
    while (end < source.length && source[end] == char) end++
    return end - start
}

private fun findMatchingBacktickRun(source: String, start: Int, length: Int): Int {
    var cursor = start
    while (cursor < source.length) {
        val candidate = source.indexOf('`', cursor)
        if (candidate < 0) return -1
        val runLength = countRun(source, candidate, '`')
        if (runLength == length) return candidate
        cursor = candidate + runLength
    }
    return -1
}

private fun findDollarClosing(source: String, delimiter: String, start: Int): Int {
    var cursor = start
    var braceDepth = 0
    while (cursor <= source.length - delimiter.length) {
        val char = source[cursor]
        if (isEscapedMathDelimiter(source, cursor)) {
            cursor++
            continue
        }
        when (char) {
            '{' -> braceDepth++
            '}' -> if (braceDepth > 0) braceDepth--
        }
        if (
            braceDepth == 0 &&
            source.startsWith(delimiter, cursor) &&
            !isEscapedMathDelimiter(source, cursor)
        ) {
            return cursor
        }
        cursor++
    }
    return -1
}

private fun looksLikeStandaloneLatex(value: String): Boolean {
    if (value.isEmpty() || value.any(Char::isWhitespace)) return false
    val knownCommand = listOf("\\frac", "\\sqrt", "\\int", "\\sum").any(value::startsWith)
    val compactScript = (value.contains('^') || value.contains('_')) && value.any(Char::isLetterOrDigit)
    if (!knownCommand && !compactScript) return false
    val parsed = MathLatexParser.parse(value)
    return parsed.consumedAll && parsed.asNode().toLatex().isNotBlank()
}

private fun isEscapedMathDelimiter(source: String, index: Int): Boolean {
    var backslashes = 0
    var cursor = index - 1
    while (cursor >= 0 && source[cursor] == '\\') {
        backslashes++
        cursor--
    }
    return backslashes % 2 == 1
}

private fun looksLikeCurrencyAmount(expression: String): Boolean {
    val value = expression.trim()
    if (value.isEmpty() || !value.first().isDigit()) return false
    val mathSyntax = value.any { it in "^_{}=+*/" } ||
        Regex("""\\[A-Za-z]+""").containsMatchIn(value)
    if (mathSyntax) return false
    if (Regex("""^\\d+(?:\\.\\d+)?[A-Za-z]""").containsMatchIn(value)) return false
    return true
}


/**
 * Replaces only the selected formula token in the original draft. All text and
 * other formula tokens remain byte-for-byte unchanged.
 */
fun replaceMathDraftFormula(
    source: String,
    formulaIndex: Int,
    replacementLatex: String,
): String {
    if (formulaIndex < 0 || replacementLatex.isBlank()) return source
    val segments = parseMathDraftSegments(source)
    var tokenIndex = 0
    var cursor = 0
    for (segment in segments) {
        val raw = when (segment) {
            is MathDraftSegment.Text -> segment.value
            is MathDraftSegment.Formula -> {
                val formula = findNextDelimitedFormula(source, cursor)
                if (formula == null) return source
                if (tokenIndex == formulaIndex) {
                    return source.replaceRange(
                        formula.first,
                        formula.second,
                        "$" + replacementLatex + "$",
                    )
                }
                tokenIndex++
                source.substring(formula.first, formula.second)
            }
        }
        cursor += raw.length
    }
    return source
}

private fun findNextDelimitedFormula(source: String, fromIndex: Int): Pair<Int, Int>? {
    var index = fromIndex
    while (index < source.length) {
        if (source[index] == '`') {
            val run = countRun(source, index, '`')
            val close = findMatchingBacktickRun(source, index + run, run)
            if (close >= 0) {
                index = close + run
                continue
            }
        }
        if (source[index] == '(segments: List<MathDraftSegment>): String =
    segments.joinToString(separator = "") { segment ->
        when (segment) {
            is MathDraftSegment.Text -> segment.value
            is MathDraftSegment.Formula -> "$" + segment.node.toLatex() + "$"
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
 && !isEscapedMathDelimiter(source, index)) {
            val delimiter = if (source.startsWith("$", index)) "$" else "$"
            val bodyStart = index + delimiter.length
            val close = findDollarClosing(source, delimiter, bodyStart)
            if (close >= 0) {
                if (delimiter == "$") {
                    val previous = source.getOrNull(close - 1)
                    val next = source.getOrNull(close + 1)
                    if (previous == null || previous.isWhitespace() || next?.isDigit() == true ||
                        looksLikeCurrencyAmount(source.substring(bodyStart, close))
                    ) {
                        index = close + 1
                        continue
                    }
                }
                return index to (close + delimiter.length)
            }
        }
        index++
    }
    return null
}

fun serializeMathDraftSegments(segments: List<MathDraftSegment>): String =
    segments.joinToString(separator = "") { segment ->
        when (segment) {
            is MathDraftSegment.Text -> segment.value
            is MathDraftSegment.Formula -> "$" + segment.node.toLatex() + "$"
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
