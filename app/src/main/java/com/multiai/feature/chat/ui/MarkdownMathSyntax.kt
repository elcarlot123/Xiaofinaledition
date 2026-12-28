package com.multiai.feature.chat.ui

/**
 * Converts common inline LaTeX delimiters to the delimiters understood by
 * Markwon's LaTeX extension. Markdown code spans and existing $$ blocks are
 * left untouched.
 */
internal object MarkdownMathSyntax {
    fun normalizeInlineLatex(source: String): String {
        val output = StringBuilder(source.length + 16)
        var index = 0
        var codeDelimiterLength = 0

        while (index < source.length) {
            val char = source[index]

            if (char == '\u0060') {
                var end = index
                while (end < source.length && source[end] == '\u0060') end++
                val delimiterLength = end - index
                if (codeDelimiterLength == 0) {
                    codeDelimiterLength = delimiterLength
                } else if (delimiterLength == codeDelimiterLength) {
                    codeDelimiterLength = 0
                }
                output.append(source, index, end)
                index = end
                continue
            }

            if (codeDelimiterLength == 0 && !isEscaped(source, index)) {
                if (source.startsWith("\\(", index)) {
                    val closing = findUnescaped(source, "\\)", index + 2, allowNewline = false)
                    if (closing > index + 2) {
                        output.append('$').append('$')
                            .append(source, index + 2, closing)
                            .append('$').append('$')
                        index = closing + 2
                        continue
                    }
                }
                if (source.startsWith("\\[", index)) {
                    val closing = findUnescaped(source, "\\]", index + 2, allowNewline = true)
                    if (closing > index + 2) {
                        output.append('\n').append('$').append('$').append('\n')
                            .append(source.substring(index + 2, closing).trim('\n'))
                            .append('\n').append('$').append('$').append('\n')
                        index = closing + 2
                        continue
                    }
                }
                if (char == '$') {
                    var runEnd = index
                    while (runEnd < source.length && source[runEnd] == '$') runEnd++
                    val runLength = runEnd - index
                    if (runLength >= 2) {
                        output.append(source, index, runEnd)
                        index = runEnd
                        continue
                    }
                    val closing = findClosingSingleDollar(source, index + 1)
                    if (closing > index + 1) {
                        output.append('$').append('$')
                            .append(source, index + 1, closing)
                            .append('$').append('$')
                        index = closing + 1
                        continue
                    }
                }
            }

            output.append(char)
            index++
        }
        return output.toString()
    }

    private fun findClosingSingleDollar(source: String, start: Int): Int {
        var index = start
        while (index < source.length && source[index] != '\n') {
            if (source[index] == '$' && !isEscaped(source, index)) {
                val isDouble = source.getOrNull(index - 1) == '$' ||
                    source.getOrNull(index + 1) == '$'
                if (!isDouble) return index
            }
            index++
        }
        return -1
    }

    private fun findUnescaped(
        source: String,
        delimiter: String,
        start: Int,
        allowNewline: Boolean,
    ): Int {
        var index = start
        while (index <= source.length - delimiter.length) {
            if (!allowNewline && source[index] == '\n') return -1
            if (source.startsWith(delimiter, index) && !isEscaped(source, index)) return index
            index++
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
}
