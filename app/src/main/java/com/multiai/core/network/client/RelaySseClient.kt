package com.multiai.core.network.client

import com.multiai.core.common.security.SecretRedactor
import com.multiai.core.network.api.ChatApiService
import com.multiai.core.network.model.RelayChatMessageDto
import com.multiai.core.network.model.RelayChatRequest
import com.multiai.core.network.model.RelaySseDeltaDto
import com.squareup.moshi.Moshi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import okhttp3.ResponseBody
import java.io.BufferedReader

/**
 * Streams SSE tokens from the authorized Cloudflare Workers relay/proxy.
 * Supports Job cancellation, compact quota-saver max_tokens, and fallback model badges.
 */
class RelaySseClient(
    private val chatApiService: ChatApiService,
    moshi: Moshi,
) {
    sealed interface StreamEvent {
        data class Token(
            val delta: String,
            val activeModel: String? = null,
            val fallbackFrom: String? = null,
        ) : StreamEvent

        data class Completed(val finalModel: String? = null) : StreamEvent
        data class Failed(val message: String, val isLockout: Boolean = false) : StreamEvent
    }

    private val deltaAdapter = moshi.adapter(RelaySseDeltaDto::class.java)

    fun streamChat(
        relayBaseUrl: String,
        modelId: String,
        messages: List<RelayChatMessageDto>,
        compactMode: Boolean,
    ): Flow<StreamEvent> = flow {
        val cleanBase = relayBaseUrl.trim().trimEnd('/')
        if (!SecretRedactor.isSafeRelayBaseUrl(cleanBase)) {
            emit(
                StreamEvent.Failed(
                    "Relay endpoint is not configured or invalid. Open Admin Settings to link your HTTPS relay.",
                ),
            )
            return@flow
        }

        val maxTokens = if (compactMode) 512 else 2048
        val request = RelayChatRequest(
            model = modelId,
            messages = messages,
            stream = true,
            compactMode = compactMode,
            maxTokens = maxTokens,
        )

        var body: ResponseBody? = null
        try {
            body = chatApiService.streamChatCompletion(
                relayStreamEndpointUrl = "$cleanBase/v1/chat/stream",
                requestedModel = modelId,
                request = request,
            )
            val reader: BufferedReader = body.byteStream().bufferedReader(Charsets.UTF_8)
            var lastModel: String? = modelId
            while (currentCoroutineContext().isActive) {
                val line = reader.readLine() ?: break
                val trimmed = line.trim()
                if (!trimmed.startsWith("data:")) continue
                val payload = trimmed.removePrefix("data:").trim()
                if (payload.isEmpty()) continue
                if (payload == "[DONE]") {
                    emit(StreamEvent.Completed(finalModel = lastModel))
                    return@flow
                }
                val parsed = runCatching { deltaAdapter.fromJson(payload) }.getOrNull()
                if (parsed != null) {
                    if (!parsed.error.isNullOrBlank()) {
                        emit(StreamEvent.Failed(SecretRedactor.redact(parsed.error)))
                        return@flow
                    }
                    if (!parsed.activeModel.isNullOrBlank()) {
                        lastModel = parsed.activeModel
                    }
                    if (parsed.delta.isNotEmpty() || !parsed.fallbackFrom.isNullOrBlank()) {
                        emit(
                            StreamEvent.Token(
                                delta = parsed.delta,
                                activeModel = parsed.activeModel,
                                fallbackFrom = parsed.fallbackFrom,
                            ),
                        )
                    }
                    if (parsed.done) {
                        emit(StreamEvent.Completed(finalModel = lastModel))
                        return@flow
                    }
                } else {
                    emit(StreamEvent.Token(delta = payload))
                }
            }
            emit(StreamEvent.Completed(finalModel = lastModel))
        } catch (http: retrofit2.HttpException) {
            val code = http.code()
            val locked = code == 401 || code == 403
            emit(
                StreamEvent.Failed(
                    message = if (locked) {
                        "HTTP $code — Hard lockout triggered. Local session cleared."
                    } else {
                        "Relay error HTTP $code. Check endpoint health or switch model."
                    },
                    isLockout = locked,
                ),
            )
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            emit(
                StreamEvent.Failed(
                    message = SecretRedactor.redact(t.message ?: "Relay stream interrupted."),
                ),
            )
        } finally {
            runCatching { body?.close() }
        }
    }.flowOn(Dispatchers.IO)
}
