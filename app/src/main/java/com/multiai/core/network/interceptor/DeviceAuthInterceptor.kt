package com.multiai.core.network.interceptor

import com.multiai.core.common.time.ServerClock
import com.multiai.core.security.device.DeviceIdProvider
import com.multiai.core.security.storage.EncryptedSessionStore
import okhttp3.Interceptor
import okhttp3.Response
import java.util.UUID

/**
 * Attaches SHA-256 device binding (`X-Device-ID`), voucher bearer session,
 * short-lived anti-replay nonce, and UTC timestamp to outgoing relay/control-plane requests.
 *
 * Never attaches raw ANDROID_ID or any provider API key.
 */
class DeviceAuthInterceptor(
    private val deviceIdProvider: DeviceIdProvider,
    private val sessionStore: EncryptedSessionStore,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val builder = original.newBuilder()
            .header("X-Device-ID", deviceIdProvider.deviceIdHash())
            .header("X-Request-Nonce", UUID.randomUUID().toString().replace("-", "").take(24))
            .header("X-Request-Timestamp", ServerClock.nowUtcMs().toString())
            .header("X-Client-App", "XiaoApiPro/1.0")

        val token = sessionStore.sessionTokenOrNull()
        if (!token.isNullOrBlank()) {
            builder.header("Authorization", "Bearer $token")
        }

        return chain.proceed(builder.build())
    }
}
