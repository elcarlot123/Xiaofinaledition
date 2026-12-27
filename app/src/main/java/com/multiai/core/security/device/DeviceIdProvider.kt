package com.multiai.core.security.device

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import com.multiai.core.common.security.SecretRedactor
import java.security.MessageDigest

/**
 * Computes a stable SHA-256 hash of ANDROID_ID for 1:1 voucher binding (`X-Device-ID`).
 * Never exposes raw ANDROID_ID outside this class.
 */
class DeviceIdProvider(private val context: Context) {

    @SuppressLint("HardwareIds")
    private fun rawAndroidId(): String {
        return Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ANDROID_ID,
        ).orEmpty().ifBlank { "fallback-unknown-device" }
    }

    fun deviceIdHash(): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(rawAndroidId().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun shortFingerprint(): String = SecretRedactor.shortFingerprint(deviceIdHash())

    fun rawIdForRedactionOnly(): String = rawAndroidId()
}
