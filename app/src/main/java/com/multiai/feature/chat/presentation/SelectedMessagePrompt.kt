package com.multiai.feature.chat.presentation

import com.multiai.core.network.model.RelayChatMessageDto

/**
 * Builds an isolated relay context for the "ask about this message" action.
 * Conversation history is intentionally excluded.
 */
internal object SelectedMessagePrompt {
    fun onlyMessage(content: String): List<RelayChatMessageDto> {
        val prompt = content.trim()
        return if (prompt.isEmpty()) emptyList() else {
            listOf(RelayChatMessageDto(role = "user", content = prompt))
        }
    }
}
