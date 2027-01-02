package com.multiai.feature.chat.ui

/**
 * Normalizes common LaTeX delimiters for Markwon's JLatexMath extension.
 *
 * Inline math uses Markwon's same-line `$$...$$` syntax. Display math uses
 * `$$` delimiters on separate lines. Markdown code spans and existing display math are preserved.
 */
internal object MarkdownMathSyntax {
    /**
     * Restores the user's original LaTeX delimiters when a selected rendered formula
     * is copied. Markwon normalizes delimiters before rendering, so the source form
     * must be recovered from the original message rather than copied from the span.
     */
    fun restoreLatexSourceForCopy(selectedText: String, originalSource: String): String {
        if (selectedText.isEmpty() || originalSource.isEmpty()) return selectedText
        val mathPattern = Regex("""\\\\\\((.+?)\\\\\\)|\\\\\\[(.+?)\\\\\\]|\\$\\$(.+?)\\$\\$|(?<!\\\\)\\$([^$\\n]+)\\$""", setOf(RegexOption.DOT_MATCHES_ALL))
        var restored = selectedText
        mathPattern.findAll(originalSource).forEach { match ->
            val body = (1..4).firstNotNullOfOrNull { index -> match.groups[index]?.value } ?: return@forEach
            if (body.isBlank()) return@forEach
            val original = match.value
            val normalized = "$" + body + "$"
            if (restored.contains(normalized)) {
                restored = restored.replace(normalized, original)
            } else if (restored.contains(body)) {
                restored = restored.replaceFirst(body, original)
            }
        }
        return restored
    }

    fun normalizeInlineLatex(source: String): String {
        val output = StringBuilder(source.length + 16)
        var index = 0
        var codeDelimiterLength = 0

        while (index < source.length) {
            if (source[index] == '`') {
                var end = index
                while (end < source.length && source[end] == '`') end++
                val delimiterLength = end - index
                codeDelimiterLength = when {
                    codeDelimiterLength == 0 -> delimiterLength
                    codeDelimiterLength == delimiterLength -> 0
                    else -> codeDelimiterLength
                }
                output.append(source, index, end)
                index = end
                continue
            }

            if (codeDelimiterLength == 0 && !isEscaped(source, index)) {
                if (source.startsWith("\\(", index)) {
                    val closing = findUnescaped(source, "\\)", index + 2, allowNewline = false)
                    if (closing > index + 2) {
                        output.append("$$")
                            .append(source, index + 2, closing)
                            .append("$$")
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

                if (source[index] == '$') {
                    var runEnd = index
                    while (runEnd < source.length && source[runEnd] == '$') runEnd++
                    if (runEnd - index >= 2) {
                        output.append(source, index, runEnd)
                        index = runEnd
                        continue
                    }

                    val closing = findClosingSingleDollar(source, index + 1)
                    if (closing > index + 1) {
                        val expression = source.substring(index + 1, closing)
                        if (looksLikeCurrency(expression)) {
                            // Escape both delimiters so Markwon displays the currency
                            // text literally instead of treating the prose as LaTeX.
                            output.append("\\$").append(expression).append("\\$")
                        } else {
                            // Markwon's JLatexMath inline syntax uses `$$...$$`
                            // on one line. Newlines are reserved for display blocks.
                            output.append("$$").append(expression).append("$$")
                        }
                        index = closing + 1
                        continue
                    }
                }
            }

            output.append(source[index])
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

    /**
     * Avoids interpreting common price/range prose such as "$100 and $200"
     * or "$100 - $200" as one large inline equation.
     */
    private fun looksLikeCurrency(expression: String): Boolean {
        val value = expression.trim()
        if (value.isEmpty() || !value.first().isDigit()) return false

        val hasMathSyntax = value.contains('^') ||
            value.contains('_') ||
            value.contains('{') ||
            value.contains('}') ||
            value.contains('=') ||
            value.contains('+') ||
            value.contains('*') ||
            value.contains('/') ||
            Regex("""\\[A-Za-z]+""").containsMatchIn(value)
        if (hasMathSyntax) return false

        // A compact form such as 2x is a plausible mathematical term, not a price.
        if (Regex("""^\d+(?:\.\d+)?[A-Za-z]""").containsMatchIn(value)) return false

        return true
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
