package com.multiai.core.network.interceptor

import com.multiai.core.security.storage.EncryptedSessionStore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Enforces hard lockout on HTTP 401 (Unauthorized) or HTTP 403 (Forbidden).
 *
 * Upon 401/403:
 * 1. Immediately wipes local encrypted voucher session credentials.
 * 2. Turns off the chat relay switch.
 * 3. Emits a lockout event so the UI routes straight to the Activation/Lock screen.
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
        if (response.code == 401 || response.code == 403) {
            sessionStore.triggerHardLockout()
            _lockoutEvents.tryEmit(
                LockoutEvent(
                    httpCode = response.code,
                    endpointPath = response.request.url.encodedPath,
                ),
            )
        }
        return response
    }
}
