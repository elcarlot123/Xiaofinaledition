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
 * Splits the existing composer draft into ordinary text and inline $...$ formulas.
 * The serialized draft is left untouched; this is a visual-only representation.
 */
fun parseMathDraftSegments(value: String): List<MathDraftSegment> {
    if (value.isEmpty()) return emptyList()
    val hasSupportedCommand = listOf("\\frac", "\\sqrt", "\\int", "\\sum").any(value::contains)
    val looksLikeUnwrappedScript = value.none(Char::isWhitespace) &&
        (value.contains('^') || value.contains('_'))
    if (!value.contains('
    var cursor = 0

    while (cursor < value.length) {
        val opening = value.indexOf('$', cursor)
        if (opening < 0) {
            segments += MathDraftSegment.Text(value.substring(cursor))
            break
        }

        val closing = value.indexOf('$', opening + 1)
        if (closing < 0) {
            segments += MathDraftSegment.Text(value.substring(cursor))
            break
        }

        if (opening > cursor) {
            segments += MathDraftSegment.Text(value.substring(cursor, opening))
        }

        val latex = value.substring(opening + 1, closing)
        if (latex.isBlank()) {
            segments += MathDraftSegment.Text(value.substring(opening, closing + 1))
        } else {
            segments += MathDraftSegment.Formula(MathLatexParser.parse(latex).asNode())
        }
        cursor = closing + 1
    }

    return segments
}

fun serializeMathDraftSegments(segments: List<MathDraftSegment>): String =
    segments.joinToString(separator = "") { segment ->
        when (segment) {
            is MathDraftSegment.Text -> segment.value
            is MathDraftSegment.Formula -> "${segment.node.toLatex()}$"
        }
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MathDraftPreview(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val segments = remember(value) { parseMathDraftSegments(value) }
    if (segments.none { it is MathDraftSegment.Formula }) return

    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.32f),
        shape = MaterialTheme.shapes.small,
    ) {
        androidx.compose.foundation.layout.Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Pratinjau rumus",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                segments.forEach { segment ->
                    when (segment) {
                        is MathDraftSegment.Text -> if (segment.value.isNotEmpty()) {
                            Text(
                                text = segment.value,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        is MathDraftSegment.Formula -> MathFormulaInput(
                            node = segment.node,
                            onNodeChange = { updated ->
                                val updatedSegments = segments.map { current ->
                                    if (current === segment) {
                                        MathDraftSegment.Formula(updated)
                                    } else current
                                }
                                onValueChange(serializeMathDraftSegments(updatedSegments))
                            },
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}
) && (hasSupportedCommand || looksLikeUnwrappedScript)) {
        return listOf(MathDraftSegment.Formula(MathLatexParser.parse(value).asNode()))
    }
    val segments = mutableListOf<MathDraftSegment>()
    var cursor = 0

    while (cursor < value.length) {
        val opening = value.indexOf('$', cursor)
        if (opening < 0) {
            segments += MathDraftSegment.Text(value.substring(cursor))
            break
        }

        val closing = value.indexOf('$', opening + 1)
        if (closing < 0) {
            segments += MathDraftSegment.Text(value.substring(cursor))
            break
        }

        if (opening > cursor) {
            segments += MathDraftSegment.Text(value.substring(cursor, opening))
        }

        val latex = value.substring(opening + 1, closing)
        if (latex.isBlank()) {
            segments += MathDraftSegment.Text(value.substring(opening, closing + 1))
        } else {
            segments += MathDraftSegment.Formula(MathLatexParser.parse(latex).asNode())
        }
        cursor = closing + 1
    }

    return segments
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MathDraftPreview(
    value: String,
    modifier: Modifier = Modifier,
) {
    val segments = remember(value) { parseMathDraftSegments(value) }
    if (segments.none { it is MathDraftSegment.Formula }) return

    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.32f),
        shape = MaterialTheme.shapes.small,
    ) {
        androidx.compose.foundation.layout.Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Pratinjau rumus",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                segments.forEach { segment ->
                    when (segment) {
                        is MathDraftSegment.Text -> if (segment.value.isNotEmpty()) {
                            Text(
                                text = segment.value,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        is MathDraftSegment.Formula -> Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.extraSmall,
                        ) {
                            androidx.compose.foundation.layout.Box(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                            ) {
                                MathFormulaDisplay(segment.node)
                            }
                        }
                    }
                }
            }
        }
    }
}
