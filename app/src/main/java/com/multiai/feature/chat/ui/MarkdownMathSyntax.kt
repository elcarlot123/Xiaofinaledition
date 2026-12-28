package com.multiai.feature.chat.ui

/**
 * Safe, idempotent LaTeX delimiter scanner for Markdown prose.
 *
 * Supported input:
 * - $$...$$ and $...$ (preserved)
 * - \\[...\\] (converted to display $$...$$)
 * - \\( ... \\) (converted to inline $...$)
 *
 * Code spans/fences are copied verbatim. An unmatched opener is kept verbatim in
 * completed messages, but withheld from the visible prefix while streaming.
 */
internal object MarkdownMathSyntax {
    fun normalize(source: String, isStreaming: Boolean = false): String {
        val output = StringBuilder(source.length + 16)
        var index = 0

        while (index < source.length) {
            // Markdown code spans/fences: match the same backtick-run length.
            if (source[index] == '`') {
                var end = index
                while (end < source.length && source[end] == '`') end++
                val runLength = end - index
                val closing = findBacktickRun(source, end, runLength)
                if (closing >= 0) {
                    val closingEnd = closing + runLength
                    output.append(source, index, closingEnd)
                    index = closingEnd
                    continue
                }
                output.append(source, index, end)
                index = end
                continue
            }

            if (isEscaped(source, index)) {
                output.append(source[index])
                index++
                continue
            }

            val delimiter = when {
                source.startsWith("$$", index) -> Delimiter("$$", "$$", block = true, convert = false)
                source.startsWith("\\[", index) -> Delimiter("\\[", "\\]", block = true, convert = true)
                source.startsWith("\\(", index) -> Delimiter("\\(", "\\)", block = false, convert = true)
                source[index] == '$' -> Delimiter("$", "$", block = false, convert = false)
                else -> null
            }

            if (delimiter == null) {
                output.append(source[index])
                index++
                continue
            }

            val closing = findClosing(source, delimiter, index + delimiter.open.length)
            // A dollar immediately followed by digits is presumed to be currency
            // when no closing delimiter exists yet (e.g. "$100."). This avoids
            // withholding an otherwise ordinary streaming sentence.
            if (delimiter.open == "$" && source.getOrNull(index + 1)?.isDigit() == true && closing < 0) {
                output.append('
                output.append(source[index])
                index++
                continue
            }

            when {
                !delimiter.convert -> output.append(source, index, closing + delimiter.close.length)
                delimiter.block -> output.append("$$").append(body).append("$$")
                else -> output.append("$").append(body).append("$")
            }
            index = closing + delimiter.close.length
        }

        return output.toString()
    }

    private fun findClosing(source: String, delimiter: Delimiter, start: Int): Int {
        var index = start
        while (index <= source.length - delimiter.close.length) {
            if (!delimiter.block && source[index] == '\n') return -1
            if (source.startsWith(delimiter.close, index) && !isEscaped(source, index)) {
                // A single-dollar closer cannot be one half of a $$ delimiter.
                if (delimiter.close == "$" &&
                    (source.getOrNull(index - 1) == '$' || source.getOrNull(index + 1) == '$')
                ) {
                    index++
                    continue
                }
                return index
            }
            index++
        }
        return -1
    }

    private fun findBacktickRun(source: String, start: Int, runLength: Int): Int {
        var index = start
        while (index < source.length) {
            if (source[index] != '`') {
                index++
                continue
            }
            var end = index
            while (end < source.length && source[end] == '`') end++
            if (end - index == runLength) return index
            index = end
        }
        return -1
    }

    private fun isEscaped(source: String, index: Int): Boolean {
        var slashes = 0
        var cursor = index - 1
        while (cursor >= 0 && source[cursor] == '\\') {
            slashes++
            cursor--
        }
        return slashes % 2 == 1
    }

    private fun looksLikeCurrencyRange(body: String): Boolean =
        Regex("^[0-9][0-9,]*(?:\\.[0-9]{1,2})?\\s+(?:and|or|to)\\s*$", RegexOption.IGNORE_CASE)
            .matches(body)

    private data class Delimiter(
        val open: String,
        val close: String,
        val block: Boolean,
        val convert: Boolean,
    )
}
)
                index++
                continue
            }
            if (closing < 0) {
                // A streaming response may still be inside this expression.
                // Hide the incomplete suffix until the matching delimiter arrives.
                if (isStreaming) return output.toString()
                output.append(source, index, source.length)
                break
            }

            val bodyStart = index + delimiter.open.length
            val body = source.substring(bodyStart, closing)
            if (body.isBlank() || (delimiter.open == "$" && looksLikeCurrencyRange(body))) {
                output.append(source[index])
                index++
                continue
            }

            when {
                !delimiter.convert -> output.append(source, index, closing + delimiter.close.length)
                delimiter.block -> output.append("$$").append(body).append("$$")
                else -> output.append("$").append(body).append("$")
            }
            index = closing + delimiter.close.length
        }

        return output.toString()
    }

    private fun findClosing(source: String, delimiter: Delimiter, start: Int): Int {
        var index = start
        while (index <= source.length - delimiter.close.length) {
            if (!delimiter.block && source[index] == '\n') return -1
            if (source.startsWith(delimiter.close, index) && !isEscaped(source, index)) {
                // A single-dollar closer cannot be one half of a $$ delimiter.
                if (delimiter.close == "$" &&
                    (source.getOrNull(index - 1) == '$' || source.getOrNull(index + 1) == '$')
                ) {
                    index++
                    continue
                }
                return index
            }
            index++
        }
        return -1
    }

    private fun findBacktickRun(source: String, start: Int, runLength: Int): Int {
        var index = start
        while (index < source.length) {
            if (source[index] != '`') {
                index++
                continue
            }
            var end = index
            while (end < source.length && source[end] == '`') end++
            if (end - index == runLength) return index
            index = end
        }
        return -1
    }

    private fun isEscaped(source: String, index: Int): Boolean {
        var slashes = 0
        var cursor = index - 1
        while (cursor >= 0 && source[cursor] == '\\') {
            slashes++
            cursor--
        }
        return slashes % 2 == 1
    }

    private fun looksLikeCurrencyRange(body: String): Boolean =
        Regex("^[0-9][0-9,]*(?:\\.[0-9]{1,2})?\\s+(?:and|or|to)\\s*$", RegexOption.IGNORE_CASE)
            .matches(body)

    private data class Delimiter(
        val open: String,
        val close: String,
        val block: Boolean,
        val convert: Boolean,
    )
}
