package com.multiai.core.security.auth

import com.example.BuildConfig
import com.multiai.core.common.time.ServerClock
import com.multiai.core.security.storage.EncryptedSessionStore
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Admin Gate Verifier — fixed build-time password gate + separate server proof validation helper.
 *
 * SECURITY INVARIANTS:
 * - No admin password or master HMAC secret is ever hardcoded in Kotlin source.
 * - Local Settings unlock verifies user input via SHA-256 + constant-time [MessageDigest.isEqual]
 *   against [BuildConfig.ADMIN_UNLOCK_PASSWORD_SHA256] (injected at build time).
 * - Cached 50-login quota tracking is maintained for UX discipline and logout hard warnings.
 * - Sensitive Cloudflare Worker mutations (e.g. `PUT /v1/admin/voucher-packages`) remain gated
 *   by a separate server-issued `X-Admin-Proof` session token — NEVER unlocked by the local password.
 */
class AdminGateVerifier(
    private val sessionStore: EncryptedSessionStore,
    private val expectedPasswordSha256Provider: () -> String = { BuildConfig.ADMIN_UNLOCK_PASSWORD_SHA256 },
) {
    data class ChallengeEnvelope(
        val challenge64ByteHex: String,
        val expiresAtUtcMs: Long,
        val issuedNonce: String,
    )

    sealed interface PasswordVerifyResult {
        data class Unlocked(
            val remainingQuotaCached: Int,
        ) : PasswordVerifyResult

        data class Denied(val reason: String) : PasswordVerifyResult
    }

    sealed interface GateValidationResult {
        data class LocalFormatValid(
            val envelope: ChallengeEnvelope,
            val remainingQuotaCached: Int,
            val serverProofRequired: Boolean = true,
        ) : GateValidationResult

        data class Denied(val reason: String) : GateValidationResult
    }

    private val secureRandom = SecureRandom()

    fun isPasswordConfigured(): Boolean {
        val normalized = expectedPasswordSha256Provider().trim().lowercase()
        return normalized.length == HMAC_SHA256_HEX_LENGTH && HEX_REGEX.matches(normalized)
    }

    /**
     * Constant-time SHA-256 verification against the build-injected digest.
     * Never logs, exposes, or echoes either the entered password or expected digest.
     */
    fun verifyPassword(rawPassword: String): PasswordVerifyResult {
        val cachedUsed = sessionStore.sessionState.value.cachedAdminLoginsUsed
        if (cachedUsed >= MAX_SUCCESSFUL_ADMIN_LOGINS) {
            return PasswordVerifyResult.Denied(
                "Kuota akses admin sudah habis ($MAX_SUCCESSFUL_ADMIN_LOGINS/$MAX_SUCCESSFUL_ADMIN_LOGINS). " +
                    "Kuota yang terpakai tidak dapat dikembalikan.",
            )
        }

        val expectedHex = expectedPasswordSha256Provider().trim().lowercase()
        if (expectedHex.isEmpty()) {
            return PasswordVerifyResult.Denied(
                "Password admin belum dikonfigurasi sebelum build APK. " +
                    "Atur ADMIN_UNLOCK_PASSWORD_SHA256 atau ADMIN_UNLOCK_PASSWORD saat build.",
            )
        }

        val expectedBytes = decodeHexToBytesOrNull(expectedHex)
        if (expectedBytes == null || expectedBytes.size != SHA256_BYTES) {
            return PasswordVerifyResult.Denied(
                "Konfigurasi digest password build tidak valid (harus 64 karakter hex SHA-256).",
            )
        }

        if (rawPassword.isEmpty()) {
            return PasswordVerifyResult.Denied("Masukkan password admin terlebih dahulu.")
        }

        val inputBytes = sha256Bytes(rawPassword)
        val matched = MessageDigest.isEqual(inputBytes, expectedBytes)
        if (!matched) {
            return PasswordVerifyResult.Denied("Password admin salah.")
        }

        val remainingAfterNext = (MAX_SUCCESSFUL_ADMIN_LOGINS - (cachedUsed + 1)).coerceAtLeast(0)
        return PasswordVerifyResult.Unlocked(remainingQuotaCached = remainingAfterNext)
    }

    /**
     * Retained strictly for the separate server-side `X-Admin-Proof` flow used by sensitive
     * Cloudflare Worker endpoints such as `PUT /v1/admin/voucher-packages`.
     */
    fun generateLocalPreviewChallenge(ttlMs: Long = CHALLENGE_TTL_MS): ChallengeEnvelope {
        val bytes = ByteArray(CHALLENGE_BYTES)
        secureRandom.nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it) }
        val nonceBytes = ByteArray(12)
        secureRandom.nextBytes(nonceBytes)
        val nonce = nonceBytes.joinToString("") { "%02x".format(it) }
        return ChallengeEnvelope(
            challenge64ByteHex = hex,
            expiresAtUtcMs = ServerClock.nowUtcMs() + ttlMs,
            issuedNonce = nonce,
        )
    }

    fun validateChallengeAndTagFormat(
        challengeHex: String,
        hmacTagHex: String,
        expiresAtUtcMs: Long,
    ): GateValidationResult {
        val cachedUsed = sessionStore.sessionState.value.cachedAdminLoginsUsed
        if (cachedUsed >= MAX_SUCCESSFUL_ADMIN_LOGINS) {
            return GateValidationResult.Denied(
                "Admin login quota exhausted ($MAX_SUCCESSFUL_ADMIN_LOGINS/$MAX_SUCCESSFUL_ADMIN_LOGINS). " +
                    "Server enforces this cap permanently.",
            )
        }

        val cleanChallenge = challengeHex.trim()
        if (cleanChallenge.length != CHALLENGE_HEX_LENGTH || !HEX_REGEX.matches(cleanChallenge)) {
            return GateValidationResult.Denied(
                "Invalid challenge format: expected 64-byte hex ($CHALLENGE_HEX_LENGTH hex chars).",
            )
        }

        if (ServerClock.nowUtcMs() >= expiresAtUtcMs) {
            return GateValidationResult.Denied("Challenge expired based on UTC clock. Request a fresh challenge.")
        }

        val cleanTag = hmacTagHex.trim()
        if (cleanTag.length != HMAC_SHA256_HEX_LENGTH || !HEX_REGEX.matches(cleanTag)) {
            return GateValidationResult.Denied(
                "Invalid HMAC tag format: expected SHA-256 digest ($HMAC_SHA256_HEX_LENGTH hex chars).",
            )
        }

        val remaining = (MAX_SUCCESSFUL_ADMIN_LOGINS - cachedUsed).coerceAtLeast(0)
        return GateValidationResult.LocalFormatValid(
            envelope = ChallengeEnvelope(
                challenge64ByteHex = cleanChallenge,
                expiresAtUtcMs = expiresAtUtcMs,
                issuedNonce = cleanChallenge.take(16),
            ),
            remainingQuotaCached = remaining,
            serverProofRequired = true,
        )
    }

    fun remainingQuotaCached(): Int =
        (MAX_SUCCESSFUL_ADMIN_LOGINS - sessionStore.sessionState.value.cachedAdminLoginsUsed)
            .coerceAtLeast(0)

    fun usedQuotaCached(): Int = sessionStore.sessionState.value.cachedAdminLoginsUsed

    companion object {
        const val CHALLENGE_BYTES = 64
        const val CHALLENGE_HEX_LENGTH = 128
        const val HMAC_SHA256_HEX_LENGTH = 64
        const val SHA256_BYTES = 32
        const val MAX_SUCCESSFUL_ADMIN_LOGINS = 50
        const val CHALLENGE_TTL_MS = 5L * 60L * 1000L
        private val HEX_REGEX = Regex("^[0-9a-fA-F]+$")

        fun sha256Bytes(value: String): ByteArray {
            return MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(Charsets.UTF_8))
        }

        fun sha256Hex(value: String): String {
            return sha256Bytes(value).joinToString("") { "%02x".format(it) }
        }

        private fun decodeHexToBytesOrNull(hex: String): ByteArray? {
            if (hex.length % 2 != 0 || !HEX_REGEX.matches(hex)) return null
            return ByteArray(hex.length / 2) { index ->
                hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
            }
        }
    }
}
