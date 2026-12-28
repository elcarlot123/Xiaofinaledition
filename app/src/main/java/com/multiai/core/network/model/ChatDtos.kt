package com.multiai.core.network.model

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class RelayChatMessageDto(
    val role: String,
    /** String for text-only turns; OpenAI-compatible content-part array for multimodal user turns. */
    val content: Any,
)

@JsonClass(generateAdapter = true)
data class RelayChatRequest(
    val model: String,
    val messages: List<RelayChatMessageDto>,
    val stream: Boolean = true,
    @Json(name = "compact_mode") val compactMode: Boolean = false,
    @Json(name = "max_tokens") val maxTokens: Int = 2048,
)

@JsonClass(generateAdapter = true)
data class RelaySseDeltaDto(
    val delta: String = "",
    @Json(name = "active_model") val activeModel: String? = null,
    @Json(name = "fallback_from") val fallbackFrom: String? = null,
    val done: Boolean = false,
    val error: String? = null,
)
