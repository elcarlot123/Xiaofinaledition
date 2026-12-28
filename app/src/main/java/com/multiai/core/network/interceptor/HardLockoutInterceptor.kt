package com.multiai.core.network.interceptor

import com.multiai.core.security.storage.EncryptedSessionStore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Enforces hard lockout for voucher/chat endpoints returning HTTP 401 or 403.
 *
 * Admin endpoints are intentionally excluded: an expired X-Admin-Proof must clear
 * only the in-memory admin proof and must never wipe the independent voucher session.
 */
class HardLockoutInterceptor(
    private val sessionStore: EncryptedSessionStore,
) : Interceptor {

    data class LockoutEvent(
        val httpCode: Int,
        val endpointPath: String,
    )

    private val _lockoutEvents = MutableSharedFlow<LockoutEvent>(extraBufferCapacity = 1)
    val lockoutEvents: SharedFlow<LockoutEvent> = _lockoutEvents.asSharedFlow()

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        val endpointPath = response.request.url.encodedPath
        // Admin proof failures must never wipe the independent voucher/chat session.
        // Admin callers handle 401/403 locally and clear only the in-memory admin proof.
        val isAdminEndpoint = endpointPath.startsWith("/v1/admin/")
        if ((response.code == 401 || response.code == 403) && !isAdminEndpoint) {
            sessionStore.triggerHardLockout()
            _lockoutEvents.tryEmit(
                LockoutEvent(
                    httpCode = response.code,
                    endpointPath = endpointPath,
                ),
            )
        }
        return response
    }
}
