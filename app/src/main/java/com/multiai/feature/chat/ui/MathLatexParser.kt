package com.multiai.feature.chat.ui

/**
 * Small recursive-descent parser for the math commands accepted by the composer.
 *
 * Supported commands: \\frac, \\sqrt, \\int, \\sum, groups, and ^ exponents.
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

        fun parseSequence(stopAtBrace: Boolean): List<MathFormulaNode> {
            val result = mutableListOf<MathFormulaNode>()
            while (!atEnd()) {
                if (stopAtBrace && peek() == '}') break
                val atom = parseAtom()
                if (peek() == '^') {
                    index++
                    val exponent = parseArgument()
                    result += MathFormulaNode.Power(atom, exponent)
                } else {
                    result += atom
                }
            }
            return compact(result)
        }

        private fun parseAtom(): MathFormulaNode {
            if (atEnd()) return MathFormulaNode.Text("")
            if (peek() == '{') return parseGroup()
            if (peek() != '\\') {
                val start = index
                while (!atEnd() && peek() != '{' && peek() != '}' && peek() != '\\' && peek() != '^') index++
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
            // compact() returns a node, not a collection. An empty operator body
            // is represented by an empty Text node and serialized as one space.
            val expression = if (body is MathFormulaNode.Text && body.value.isEmpty()) {
                MathFormulaNode.Text("")
            } else {
                body
            }
            return if (isIntegral) MathFormulaNode.Integral(lower, upper, expression)
            else MathFormulaNode.Sigma(lower, upper, expression)
        }

        private fun parseGroup(): MathFormulaNode {
            index++ // {
            val children = parseSequence(stopAtBrace = true)
            if (peek() == '}') index++
            return compact(children)
        }

        private fun parseArgument(): MathFormulaNode {
            skipWhitespace()
            if (peek() == '{') return parseGroup()
            if (atEnd()) return MathFormulaNode.Text("")
            // An unbraced TeX argument is one token, not the entire following
            // plain-text run (for example, \\frac ab means {a}/{b}).
            if (peek() == '\\\\') return parseAtom()
            val start = index
            index++
            return MathFormulaNode.Text(input.substring(start, index))
        }

        private fun skipWhitespace() {
            while (!atEnd() && peek().isWhitespace()) index++
        }

        private fun peek(): Char = input.getOrElse(index) { '\u0000' }

        private fun compact(nodes: List<MathFormulaNode>): MathFormulaNode {
            val flattened = nodes.flatMap {
                if (it is MathFormulaNode.Sequence) it.children else listOf(it)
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
