package com.multiai.core.network.client

import com.multiai.core.common.security.SecretRedactor
import com.multiai.core.network.api.ChatApiService
import com.multiai.core.network.model.RelayChatMessageDto
import com.multiai.core.network.model.RelayChatRequest
import com.multiai.core.network.model.RelaySseDeltaDto
import com.multiai.core.network.model.TenantOpenAiChatChunkDto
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
    private val tenantChunkAdapter = moshi.adapter(TenantOpenAiChatChunkDto::class.java)

    /**
     * Authenticated tenant-scoped OpenAI-compatible SSE. The bearer buyer session and
     * Device ID are attached by DeviceAuthInterceptor. There is no global-provider fallback.
     */
    fun streamTenantChat(
        relayBaseUrl: String,
        modelId: String,
        messages: List<RelayChatMessageDto>,
        compactMode: Boolean,
    ): Flow<StreamEvent> = flow {
        val cleanBase = relayBaseUrl.trim().trimEnd('/')
        if (!SecretRedactor.isSafeRelayBaseUrl(cleanBase)) {
            emit(StreamEvent.Failed("Relay endpoint is not configured or invalid."))
            return@flow
        }
        if (modelId.isBlank()) {
            emit(StreamEvent.Failed("Provider atau model tenant belum dikonfigurasi oleh Admin."))
            return@flow
        }
        val request = RelayChatRequest(
            model = modelId,
            messages = messages,
            stream = true,
            compactMode = compactMode,
            maxTokens = if (compactMode) 512 else 2048,
        )
        var body: ResponseBody? = null
        try {
            val response = chatApiService.streamTenantChatCompletion(
                tenantChatEndpointUrl = "$cleanBase/v2/chat/completions",
                request = request,
            )
            val activeModelHeader = response.headers()["X-Xiao-Active-Model"]
            val fallbackFromHeader = response.headers()["X-Xiao-Fallback-From"]
            if (!response.isSuccessful) {
                val code = response.code()
                // 403 means the model is no longer allowed; only 401 ends the session.
                val locked = code == 401
                val message = when (code) {
                    401 -> "HTTP 401 — tenant session tidak valid atau sudah berakhir."
                    403 -> "Model ini tidak lagi tersedia. Pilih model lain."
                    429 -> "Batas pemakaian tercapai. Coba lagi beberapa saat."
                    else -> "Tenant provider error HTTP $code."
                }
                emit(StreamEvent.Failed(message, isLockout = locked))
                return@flow
            }
            body = response.body()
            if (body == null) {
                emit(StreamEvent.Failed("Tenant stream tidak mengembalikan response body."))
                return@flow
            }
            val reader = body.byteStream().bufferedReader(Charsets.UTF_8)
            var lastModel = activeModelHeader ?: modelId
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
                val parsed = runCatching { tenantChunkAdapter.fromJson(payload) }.getOrNull()
                if (parsed == null) {
                    emit(StreamEvent.Failed("Respons SSE provider tidak valid."))
                    return@flow
                }
                val errorMessage = parsed.error?.message
                if (!errorMessage.isNullOrBlank()) {
                    emit(StreamEvent.Failed(SecretRedactor.redact(errorMessage)))
                    return@flow
                }
                val delta = parsed.choices.firstOrNull()?.delta?.content.orEmpty()
                if (!parsed.model.isNullOrBlank()) lastModel = parsed.model
                if (delta.isNotEmpty() || !fallbackFromHeader.isNullOrBlank()) {
                    emit(
                        StreamEvent.Token(
                            delta = delta,
                            activeModel = activeModelHeader ?: lastModel,
                            fallbackFrom = fallbackFromHeader,
                        ),
                    )
                }
                if (parsed.choices.firstOrNull()?.finishReason != null) {
                    emit(StreamEvent.Completed(finalModel = activeModelHeader ?: lastModel))
                    return@flow
                }
            }
            emit(StreamEvent.Completed(finalModel = activeModelHeader ?: lastModel))
        } catch (http: retrofit2.HttpException) {
            val code = http.code()
            emit(StreamEvent.Failed("Tenant HTTP $code.", isLockout = code == 401))
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            emit(StreamEvent.Failed(SecretRedactor.redact(t.message ?: "Tenant stream interrupted.")))
        } finally {
            runCatching { body?.close() }
        }
    }.flowOn(Dispatchers.IO)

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
