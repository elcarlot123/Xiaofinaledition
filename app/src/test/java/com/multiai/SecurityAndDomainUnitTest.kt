package com.multiai

import androidx.compose.ui.graphics.Color
import com.multiai.core.common.security.SecretRedactor
import com.multiai.core.common.time.ServerClock
import com.multiai.core.designsystem.theme.ThemePresetLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityAndDomainUnitTest {

    @Test
    fun `SecretRedactor strips bearer keys challenges vouchers and device hashes`() {
        val fakeChallengeHex = "a".repeat(128)
        val fakeChallengeB64 = "A".repeat(86) + "=="
        val fakeDeviceHash = "f".repeat(64)
        val syntheticGoogleKey = "AIza" + "SyDummyTestKey" + "1234567890abcdef"
        val syntheticOpenAiKey = "sk-" + "proj-" + "1234567890abcdef123456"
        val raw = """
            Authorization: Bearer super_secret_token_123
            apiKey=$syntheticGoogleKey
            openai=$syntheticOpenAiKey
            voucher=XIAO-ABCD-1234-EFGH
            voucher_new=XIAO-WXYZ-5678
            ch_hex=$fakeChallengeHex
            ch_b64=$fakeChallengeB64
            dev=$fakeDeviceHash
            raw_id=0123456789abcdef
        """.trimIndent()

        val cleaned = SecretRedactor.redact(
            input = raw,
            knownRawAndroidId = "0123456789abcdef",
            knownDeviceIdHash = fakeDeviceHash,
            knownSessionToken = "super_secret_token_123",
        )

        assertFalse(cleaned.contains("super_secret_token_123"))
        assertFalse(cleaned.contains(syntheticGoogleKey))
        assertFalse(cleaned.contains(syntheticOpenAiKey))
        assertFalse(cleaned.contains("XIAO-ABCD-1234-EFGH"))
        assertFalse(cleaned.contains("XIAO-WXYZ-5678"))
        assertFalse(cleaned.contains(fakeChallengeHex))
        assertFalse(cleaned.contains(fakeChallengeB64))
        assertFalse(cleaned.contains(fakeDeviceHash))
        assertFalse(cleaned.contains("0123456789abcdef"))
        assertTrue(cleaned.contains("ffff…ffff"))
        assertTrue(cleaned.contains("[REDACTED_CHALLENGE_64B]"))
    }

    @Test
    fun `SecretRedactor validates relay URLs strictly`() {
        assertTrue(SecretRedactor.isSafeRelayBaseUrl("https://xiao-relay.workers.dev"))
        assertFalse(SecretRedactor.isSafeRelayBaseUrl("http://xiao-relay.workers.dev"))
        assertFalse(SecretRedactor.isSafeRelayBaseUrl("https://xiao-relay.workers.dev?key=abc"))
        assertFalse(SecretRedactor.isSafeRelayBaseUrl("https://127.0.0.1:8080"))
        assertFalse(SecretRedactor.isSafeRelayBaseUrl("https://localhost/relay"))
        assertFalse(SecretRedactor.isSafeRelayBaseUrl(""))
    }

    @Test
    fun `ServerClock detects grace window expiry and skew`() {
        val now = 1_700_000_000_000L
        ServerClock.syncWithServerUtc(serverEpochMs = now + 10 * 60_000L, localEpochMs = now)
        assertTrue(ServerClock.clockSkewDetected())

        ServerClock.syncWithServerUtc(serverEpochMs = now, localEpochMs = now)
        assertFalse(ServerClock.clockSkewDetected())
        assertTrue(ServerClock.isWithinGraceWindow(ServerClock.nowUtcMs() + 2 * 3_600_000L))
        assertFalse(ServerClock.isWithinGraceWindow(ServerClock.nowUtcMs() + 48 * 3_600_000L))
        assertTrue(ServerClock.isExpired(ServerClock.nowUtcMs() - 1000L))
    }

    @Test
    fun `ThemePresetLoader contrast guard enforces WCAG AA ratio`() {
        val lowContrastFg = Color(0xFF1A1E24)
        val darkBg = Color(0xFF0A0D12)
        val guarded = ThemePresetLoader.ensureAaContrast(lowContrastFg, darkBg)
        assertTrue(ThemePresetLoader.contrastRatio(guarded, darkBg) >= 4.5f)
        assertEquals(
            0.12f,
            0.9f.coerceIn(ThemePresetLoader.MIN_BACKDROP_ALPHA, ThemePresetLoader.MAX_BACKDROP_ALPHA),
            0.0001f,
        )
    }
}
