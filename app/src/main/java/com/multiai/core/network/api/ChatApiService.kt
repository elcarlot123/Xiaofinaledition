package com.multiai.core.network.api

import com.multiai.core.network.model.RelayChatRequest
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Streaming
import retrofit2.http.Url
import retrofit2.Response

/**
 * Relay-first streaming chat API contract (Option 2B).
 *
 * CRITICAL SECURITY INVARIANT:
 * - Zero provider API keys exist in the APK.
 * - DO NOT add any `apiKey` parameter to this service or its callers.
 * - All requests MUST flow through an authorized HTTPS relay/proxy (Cloudflare Workers)
 *   which injects the server-side Master API Key and validates voucher session + device binding.
 * - All calls share OkHttp's DeviceAuthInterceptor and HardLockoutInterceptor. HTTP 401
 *   from this authenticated route invalidates the local voucher session and turns off chat.
 */
interface ChatApiService {

    @Streaming
    @POST
    suspend fun streamChatCompletion(
        @Url relayStreamEndpointUrl: String,
        @Header("X-Requested-Model") requestedModel: String,
        @Body request: RelayChatRequest,
    ): ResponseBody

    @Streaming
    @POST
    suspend fun streamTenantChatCompletion(
        @Url tenantChatEndpointUrl: String,
        @Body request: RelayChatRequest,
    ): Response<ResponseBody>
}
