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
private data class DraftSegmentRange(
    val start: Int,
    val endExclusive: Int,
    val token: DelimitedMathToken? = null,
)

private fun scanDraftSegmentRanges(value: String): List<DraftSegmentRange> {
    if (value.isEmpty()) return emptyList()
    val tokens = scanDelimitedMathTokens(value)
    if (tokens.isEmpty()) {
        val trimmed = value.trim()
        if (trimmed.isNotEmpty() && looksLikeStandaloneLatex(trimmed)) {
            val start = value.indexOf(trimmed)
            val end = start + trimmed.length
            return buildList {
                if (start > 0) add(DraftSegmentRange(0, start))
                add(
                    DraftSegmentRange(
                        start,
                        end,
                        DelimitedMathToken(
                            start = start,
                            endExclusive = end,
                            bodyStart = start,
                            bodyEnd = end,
                            delimiter = "$",
                        ),
                    ),
                )
                if (end < value.length) add(DraftSegmentRange(end, value.length))
            }
        }
        return listOf(DraftSegmentRange(0, value.length))
    }

    val ranges = mutableListOf<DraftSegmentRange>()
    var cursor = 0
    tokens.forEach { token ->
        if (token.start > cursor) {
            ranges += DraftSegmentRange(cursor, token.start)
        }
        ranges += DraftSegmentRange(token.start, token.endExclusive, token)
        cursor = token.endExclusive
    }
    if (cursor < value.length) {
        ranges += DraftSegmentRange(cursor, value.length)
    }
    return ranges
}

fun parseMathDraftSegments(value: String): List<MathDraftSegment> {
    if (value.isEmpty()) return emptyList()
    val ranges = scanDraftSegmentRanges(value)
    return ranges.map { range ->
        val token = range.token
        if (token == null) {
            MathDraftSegment.Text(value.substring(range.start, range.endExclusive))
        } else {
            MathDraftSegment.Formula(
                MathLatexParser.parse(value.substring(token.bodyStart, token.bodyEnd)).asNode(),
            )
        }
    }.mergeAdjacentTextSegments()
}

private fun List<MathDraftSegment>.mergeAdjacentTextSegments(): List<MathDraftSegment> {
    val result = mutableListOf<MathDraftSegment>()
    forEach { segment ->
        val previous = result.lastOrNull()
        if (previous is MathDraftSegment.Text && segment is MathDraftSegment.Text) {
            result[result.lastIndex] = MathDraftSegment.Text(previous.value + segment.value)
        } else {
            result += segment
        }
    }
    return result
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
    if (value.isEmpty()) return false
    val knownCommand = listOf("\\frac", "\\sqrt", "\\int", "\\sum").any { command ->
        value.startsWith(command) && value.getOrNull(command.length)?.isLetter() != true
    }
    val compactScript = (value.contains('^') || value.contains('_')) && value.any(Char::isLetterOrDigit)
    if (!knownCommand && (!compactScript || value.any(Char::isWhitespace))) return false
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
    if (Regex("""^\d+(?:\.\d+)?[A-Za-z]""").containsMatchIn(value)) return false
    return true
}

private data class DelimitedMathToken(
    val start: Int,
    val endExclusive: Int,
    val bodyStart: Int,
    val bodyEnd: Int,
    val delimiter: String,
)

private fun scanDelimitedMathTokens(source: String): List<DelimitedMathToken> {
    val tokens = mutableListOf<DelimitedMathToken>()
    var index = 0

    while (index < source.length) {
        val marker = source[index]
        if (marker == '`' || marker == '~') {
            val runLength = countRun(source, index, marker)
            if (runLength >= 3 && isFenceLineStart(source, index)) {
                val closingFence = findClosingFenceRun(source, index + runLength, marker, runLength)
                index = closingFence?.let { it.first + it.second } ?: source.length
                continue
            }
            if (marker == '`') {
                val close = findMatchingBacktickRun(source, index + runLength, runLength)
                if (close >= 0) {
                    index = close + runLength
                    continue
                }
            }
            index += runLength
            continue
        }

        if (source[index] != '$' || isEscapedMathDelimiter(source, index)) {
            index++
            continue
        }

        val delimiter = if (source.startsWith("$$", index)) "$$" else "$"
        val bodyStart = index + delimiter.length
        if (delimiter == "$" && (
                bodyStart >= source.length ||
                    source[bodyStart].isWhitespace() ||
                    source[bodyStart] == '$'
            )
        ) {
            index++
            continue
        }

        val close = findDollarClosing(source, delimiter, bodyStart)
        if (close < 0) {
            index += delimiter.length
            continue
        }
        if (delimiter == "$") {
            val previous = source.getOrNull(close - 1)
            val next = source.getOrNull(close + 1)
            val body = source.substring(bodyStart, close)
            if (
                previous == null ||
                previous.isWhitespace() ||
                next?.isDigit() == true ||
                looksLikeCurrencyAmount(body)
            ) {
                index = close + 1
                continue
            }
        }

        if (source.substring(bodyStart, close).isNotBlank()) {
            tokens += DelimitedMathToken(
                start = index,
                endExclusive = close + delimiter.length,
                bodyStart = bodyStart,
                bodyEnd = close,
                delimiter = delimiter,
            )
        }
        index = close + delimiter.length
    }
    return tokens
}

private fun isFenceLineStart(source: String, index: Int): Boolean {
    val lineStart = source.lastIndexOf('\n', index - 1) + 1
    val prefix = source.substring(lineStart, index)
    return prefix.length <= 3 && prefix.all { it == ' ' }
}

/**
 * A fenced code block closes on a line containing a sufficiently long run of
 * the same marker and no non-whitespace content after that run.
 */
private fun findClosingFenceRun(
    source: String,
    start: Int,
    marker: Char,
    minimumLength: Int,
): Pair<Int, Int>? {
    var cursor = start
    while (cursor < source.length) {
        val candidate = source.indexOf(marker, cursor)
        if (candidate < 0) return null
        val runLength = countRun(source, candidate, marker)
        if (runLength >= minimumLength && isFenceLineStart(source, candidate)) {
            var suffix = candidate + runLength
            while (suffix < source.length && source[suffix] != '\n' && source[suffix] != '\r') {
                if (source[suffix] != ' ' && source[suffix] != '\t') break
                suffix++
            }
            if (
                suffix == source.length ||
                source[suffix] == '\n' ||
                source[suffix] == '\r'
            ) {
                return candidate to runLength
            }
        }
        cursor = candidate + runLength
    }
    return null
}

/**
 * Replaces only the selected delimited token; untouched source is preserved exactly.
 */
fun replaceMathDraftFormula(
    source: String,
    segmentIndex: Int,
    replacementLatex: String,
): String {
    if (segmentIndex < 0 || replacementLatex.isBlank()) return source
    val range = scanDraftSegmentRanges(source).getOrNull(segmentIndex) ?: return source
    val token = range.token ?: return source
    return source.replaceRange(
        token.start,
        token.endExclusive,
        token.delimiter + replacementLatex + token.delimiter,
    )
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
