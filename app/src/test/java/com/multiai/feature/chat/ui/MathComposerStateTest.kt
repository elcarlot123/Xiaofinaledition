package com.multiai.feature.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MathComposerStateTest {

    @Test
    fun appendsFormulaToEmptyDraft() {
        assertEquals("\$x^{2}\$", appendFormulaToComposerText("", "x^{2}"))
    }

    @Test
    fun appendsFormulaWithoutLosingExistingText() {
        assertEquals(
            "Hitung luas: \$\\frac{p}{l}\$",
            appendFormulaToComposerText("Hitung luas:", "\\frac{p}{l}"),
        )
    }

    @Test
    fun preservesExistingWhitespaceBeforeFormula() {
        assertEquals(
            "Hitung:  \$x\$",
            appendFormulaToComposerText("Hitung:  ", "x"),
        )
    }

    @Test
    fun ignoresBlankFormula() {
        assertEquals("draft", appendFormulaToComposerText("draft", "  "))
    }
}
