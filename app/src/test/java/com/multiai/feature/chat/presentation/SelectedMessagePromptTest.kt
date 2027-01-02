package com.multiai.feature.chat.presentation

import com.multiai.core.network.model.RelayChatMessageDto

import org.junit.Assert.assertEquals
import org.junit.Test

class SelectedMessagePromptTest {
    @Test
    fun sendsOnlySelectedMessageAndTrimsWhitespace() {
        val result = SelectedMessagePrompt.onlyMessage("  selected content  ")

        assertEquals(1, result.size)
        assertEquals("user", result.single().role)
        assertEquals("selected content", result.single().content)
    }

    @Test
    fun preservesLatexSourceInSelectedMessage() {
        val source = "Evaluate \\(x^2 + \\frac{1}{2}\\)"

        val result = SelectedMessagePrompt.onlyMessage(source)

        assertEquals(source, result.single().content)
    }

    @Test
    fun emptySelectionDoesNotCreatePrompt() {
        assertEquals(emptyList<RelayChatMessageDto>(), SelectedMessagePrompt.onlyMessage("  "))
    }
}
