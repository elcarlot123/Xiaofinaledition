package com.multiai.feature.chat.ui

/**
 * Small recursive-descent parser for the math commands accepted by the composer.
 *
 * Supported commands: \frac, \sqrt, \int, \sum, groups, powers, and subscripts.
 * Unsupported commands are preserved as literal text instead of being dropped.
 */
object MathLatexParser {
    data class ParseResult(
        val nodes: List<MathFormulaNode>,
        val consumedAll: Boolean,
    ) {
        fun asNode(): MathFormulaNode =
            if (nodes.size == 1) nodes.single() else MathFormulaNode.Sequence(nodes)
    }

    fun parse(source: String): ParseResult {
        val parser = Parser(source)
        val nodes = parser.parseSequence(stopAtBrace = false)
        return ParseResult(nodes, parser.atEnd())
    }

    private class Parser(private val input: String) {
        private var index = 0

        fun atEnd(): Boolean = index >= input.length

        fun parseSequence(
            stopAtBrace: Boolean,
            stopAtParenthesis: Boolean = false,
        ): List<MathFormulaNode> {
            val result = mutableListOf<MathFormulaNode>()
            while (!atEnd()) {
                if (stopAtBrace && peek() == '}') break
                if (stopAtParenthesis && peek() == ')') break
                val parsedAtom = parseAtom(stopAtParenthesis)
                // Preserve plain-text runs as one editable slot. When a script follows,
                // TeX binds it only to the final letter/digit in that run.
                val textAtom = parsedAtom as? MathFormulaNode.Text
                val splitsFinalCharacter = peek() in charArrayOf('^', '_') &&
                    textAtom != null &&
                    textAtom.value.length > 1 &&
                    textAtom.value.last().isLetterOrDigit() &&
                    !textAtom.value.startsWith("\\")
                val atom = if (splitsFinalCharacter) {
                    val value = requireNotNull(textAtom).value
                    val prefix = value.dropLast(1)
                    if (prefix.isNotEmpty()) result += MathFormulaNode.Text(prefix)
                    MathFormulaNode.Text(value.last().toString())
                } else {
                    parsedAtom
                }
                var superscript: MathFormulaNode? = null
                var subscript: MathFormulaNode? = null
                var hasSuperscript = false
                var hasSubscript = false
                while (peek() == '^' || peek() == '_') {
                    val marker = input[index++]
                    val argument = parseArgument()
                    when (marker) {
                        '^' -> {
                            if (hasSuperscript) {
                                // Keep unsupported duplicate markers literal and visible.
                                result += MathFormulaNode.Text("^" + argument.toLatex())
                            } else {
                                superscript = argument
                                hasSuperscript = true
                            }
                        }
                        '_' -> {
                            if (hasSubscript) {
                                result += MathFormulaNode.Text("_" + argument.toLatex())
                            } else {
                                subscript = argument
                                hasSubscript = true
                            }
                        }
                    }
                }
                val scriptedAtom = when {
                    superscript != null && subscript != null ->
                        MathFormulaNode.Subscript(
                            MathFormulaNode.Power(atom, requireNotNull(superscript)),
                            requireNotNull(subscript),
                        )
                    superscript != null -> MathFormulaNode.Power(atom, requireNotNull(superscript))
                    subscript != null -> MathFormulaNode.Subscript(atom, requireNotNull(subscript))
                    else -> atom
                }
                result += scriptedAtom
            }
            return compact(result)
        }

        private fun parseAtom(stopAtParenthesis: Boolean): MathFormulaNode {
            if (atEnd()) return MathFormulaNode.Text("")
            if (peek() == '{') return parseGroup()
            if (peek() == '(') return parseParenthesizedGroup()
            if (peek() != '\\') {
                val start = index
                while (
                    !atEnd() && peek() != '{' && peek() != '}' &&
                    peek() != '(' &&
                    (!stopAtParenthesis || peek() != ')') &&
                    peek() != '\\' && peek() != '^' && peek() != '_'
                ) index++
                if (index == start) index++
                return MathFormulaNode.Text(input.substring(start, index))
            }

            index++
            val commandStart = index
            while (!atEnd() && peek().isLetter()) index++
            val command = input.substring(commandStart, index)
            return when (command) {
                "frac" -> MathFormulaNode.Fraction(parseArgument(), parseArgument())
                "sqrt" -> MathFormulaNode.Root(parseArgument())
                "int" -> parseOperator(isIntegral = true)
                "sum" -> parseOperator(isIntegral = false)
                else -> MathFormulaNode.Text("\\$command")
            }
        }

        private fun parseOperator(isIntegral: Boolean): MathFormulaNode {
            var lower: MathFormulaNode? = null
            var upper: MathFormulaNode? = null
            while (peek() == '_' || peek() == '^') {
                val marker = input[index++]
                val argument = parseArgument()
                if (marker == '_') lower = argument else upper = argument
            }
            val body = compact(parseSequence(stopAtBrace = true))
            return if (isIntegral) MathFormulaNode.Integral(lower, upper, body)
            else MathFormulaNode.Sigma(lower, upper, body)
        }

        private fun parseGroup(): MathFormulaNode {
            index++ // {
            val children = parseSequence(stopAtBrace = true)
            if (peek() == '}') index++
            return preserveAsGroup(compact(children))
        }

        private fun parseParenthesizedGroup(): MathFormulaNode {
            index++ // (
            val children = parseSequence(
                stopAtBrace = false,
                stopAtParenthesis = true,
            )
            if (peek() == ')') index++
            return MathFormulaNode.Sequence(
                listOf(MathFormulaNode.Text("(")) +
                    children +
                    MathFormulaNode.Text(")"),
            )
        }

        private fun preserveAsGroup(node: MathFormulaNode): MathFormulaNode =
            if (node is MathFormulaNode.Sequence) node
            else MathFormulaNode.Sequence(listOf(node))

        private fun parseArgument(): MathFormulaNode {
            skipWhitespace()
            if (peek() == '{') return parseGroup()
            if (atEnd()) return MathFormulaNode.Text("")
            if (peek() == '\\') return parseAtom(stopAtParenthesis = false)
            val start = index
            index++
            return MathFormulaNode.Text(input.substring(start, index))
        }

        private fun skipWhitespace() {
            while (!atEnd() && peek().isWhitespace()) index++
        }

        private fun peek(): Char = input.getOrElse(index) { '\u0000' }

        private fun compact(nodes: List<MathFormulaNode>): MathFormulaNode {
            val flattened = mutableListOf<MathFormulaNode>()
            nodes.forEach { node ->
                val children = if (node is MathFormulaNode.Sequence) node.children else listOf(node)
                children.forEach { child ->
                    val previous = flattened.lastOrNull()
                    if (previous is MathFormulaNode.Text && child is MathFormulaNode.Text) {
                        flattened[flattened.lastIndex] = MathFormulaNode.Text(previous.value + child.value)
                    } else {
                        flattened += child
                    }
                }
            }
            return when (flattened.size) {
                0 -> MathFormulaNode.Text("")
                1 -> flattened.single()
                else -> MathFormulaNode.Sequence(flattened)
            }
        }

        private fun compact(nodes: MutableList<MathFormulaNode>): List<MathFormulaNode> =
            when (val node = compact(nodes.toList())) {
                is MathFormulaNode.Sequence -> node.children
                else -> listOf(node)
            }
    }
}
