package com.multiai.core.network.interceptor

import com.multiai.core.security.storage.EncryptedSessionStore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Enforces hard lockout only when an already-issued voucher session is rejected.
 *
 * Credential-entry endpoints and public catalog endpoints can reject invalid input
 * without invalidating an existing buyer session. Admin authorization is independent
 * and must never trigger buyer-session lockout.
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
        if (shouldTriggerHardLockout(response.code, endpointPath)) {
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

    companion object {
        /**
         * Only routes that validate an existing voucher session may invalidate it.
         * The Worker returns HTTP 401 for an invalid/expired/revoked session.
         */
        internal fun shouldTriggerHardLockout(httpCode: Int, endpointPath: String): Boolean {
            if (httpCode != 401) return false
            return endpointPath == "/v1/voucher/refresh" ||
                endpointPath == "/v1/chat/stream"
        }
    }
}
