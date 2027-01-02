package com.multiai.feature.chat.ui

/**
 * Structured representation of composer content. Formula nodes retain their
 * editable slots; serialization is only used at the existing send boundary.
 */
sealed interface MathComposerNode {
    data class Text(val value: String) : MathComposerNode
    data class Formula(val value: MathFormula) : MathComposerNode
}

sealed interface MathFormula {
    data class Fraction(val numerator: String, val denominator: String) : MathFormula
    data class Root(val radicand: String) : MathFormula
    data class Script(val base: String, val subscript: String? = null, val exponent: String? = null) : MathFormula
    data class Integral(val lower: String?, val upper: String?, val integrand: String) : MathFormula
    data class Summation(val lower: String?, val upper: String?, val term: String) : MathFormula
    data class Raw(val latex: String) : MathFormula
}

object MathLatexParser {
    /**
     * Parses supported inline LaTeX commands without changing unsupported text.
     * Delimiters may be $...$, \\(...\\), or bare supported commands.
     */
    fun parse(source: String): List<MathComposerNode> {
        if (source.isEmpty()) return emptyList()
        val result = mutableListOf<MathComposerNode>()
        val plain = StringBuilder()
        var index = 0

        fun flushText() {
            if (plain.isNotEmpty()) {
                result += MathComposerNode.Text(plain.toString())
                plain.clear()
            }
        }

        while (index < source.length) {
            val start = index
            val delimited = when {
                source.startsWith("\\(", index) -> {
                    val end = source.indexOf("\\)", index + 2)
                    if (end >= 0) Triple(index + 2, end, end + 2) else null
                }
                source[index] == '$' -> {
                    val end = source.indexOf('$', index + 1)
                    if (end >= 0) Triple(index + 1, end, end + 1) else null
                }
                else -> null
            }
            if (delimited != null) {
                val formulaText = source.substring(delimited.first, delimited.second)
                val formula = parseFormula(formulaText)
                if (formula != null) {
                    flushText()
                    result += MathComposerNode.Formula(formula)
                    index = delimited.third
                    continue
                }
            }

            val command = parseFormulaAt(source, index)
            if (command != null) {
                flushText()
                result += MathComposerNode.Formula(command.first)
                index = command.second
            } else {
                plain.append(source[index])
                index = start + 1
            }
        }
        flushText()
        return result
    }

    fun parseFormula(latex: String): MathFormula? {
        val value = latex.trim()
        if (value.isEmpty()) return null
        parseFormulaAt(value, 0)?.takeIf { it.second == value.length }?.let { return it.first }
        return null
    }

    fun serialize(nodes: List<MathComposerNode>): String = buildString {
        nodes.forEach { node ->
            when (node) {
                is MathComposerNode.Text -> append(node.value)
                is MathComposerNode.Formula -> append(serialize(node.value))
            }
        }
    }

    fun serialize(formula: MathFormula): String = when (formula) {
        is MathFormula.Fraction -> "\\frac{${formula.numerator}}{${formula.denominator}}"
        is MathFormula.Root -> "\\sqrt{${formula.radicand}}"
        is MathFormula.Script -> buildString {
            append("{${formula.base}}")
            formula.subscript?.let { append("_{$it}") }
            formula.exponent?.let { append("^{$it}") }
        }
        is MathFormula.Integral -> buildString {
            append("\\int")
            formula.lower?.let { append("_{$it}") }
            formula.upper?.let { append("^{$it}") }
            append(" ${formula.integrand} \\, dx")
        }
        is MathFormula.Summation -> buildString {
            append("\\sum")
            formula.lower?.let { append("_{$it}") }
            formula.upper?.let { append("^{$it}") }
            append(" ${formula.term}")
        }
        is MathFormula.Raw -> formula.latex
    }

    private fun parseFormulaAt(source: String, start: Int): Pair<MathFormula, Int>? {
        fun readGroup(from: Int): Pair<String, Int>? {
            if (from >= source.length || source[from] != '{') return null
            var depth = 0
            var i = from
            while (i < source.length) {
                when (source[i]) {
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return source.substring(from + 1, i) to (i + 1)
                    }
                }
                i++
            }
            return null
        }

        fun readScript(from: Int, marker: Char): Pair<String?, Int>? {
            if (from >= source.length || source[from] != marker) return null
            val group = readGroup(from + 1) ?: return null
            return group.first to group.second
        }

        if (source.startsWith("\\frac", start)) {
            val a = readGroup(start + 5) ?: return null
            val b = readGroup(a.second) ?: return null
            return MathFormula.Fraction(a.first, b.first) to b.second
        }
        if (source.startsWith("\\sqrt", start)) {
            val group = readGroup(start + 5) ?: return null
            return MathFormula.Root(group.first) to group.second
        }
        val command = when {
            source.startsWith("\\int", start) -> "int"
            source.startsWith("\\sum", start) -> "sum"
            else -> null
        }
        if (command != null) {
            var cursor = start + 4
            val lower = readScript(cursor, '_')
            if (lower != null) cursor = lower.second
            val upper = readScript(cursor, '^')
            if (upper != null) cursor = upper.second
            while (cursor < source.length && source[cursor].isWhitespace()) cursor++
            val bodyStart = cursor
            while (cursor < source.length && !source.startsWith("\\,", cursor) &&
                source[cursor] != '$' && source[cursor] != '\\n') cursor++
            val body = source.substring(bodyStart, cursor).trim().removeSuffix("dx").trim()
            if (body.isEmpty()) return null
            return if (command == "int") {
                MathFormula.Integral(lower?.first, upper?.first, body) to cursor
            } else {
                MathFormula.Summation(lower?.first, upper?.first, body) to cursor
            }
        }

        // Parse simple base^{...} and base_{...} forms.
        if (source[start] == '{') {
            val base = readGroup(start) ?: return null
            var cursor = base.second
            val sub = readScript(cursor, '_')
            if (sub != null) cursor = sub.second
            val exp = readScript(cursor, '^')
            if (exp != null) cursor = exp.second
            if (sub != null || exp != null) {
                return MathFormula.Script(base.first, sub?.first, exp?.first) to cursor
            }
        }
        return null
    }
}
