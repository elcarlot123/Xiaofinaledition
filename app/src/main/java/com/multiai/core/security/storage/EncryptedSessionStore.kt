package com.multiai.core.security.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.multiai.core.common.security.SecretRedactor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore (AES/GCM/NoPadding) encrypted session vault.
 *
 * Stores ONLY voucher session metadata, relay endpoint override, selected dark preset,
 * and non-authoritative admin login quota UI cache.
 * NEVER stores Master API Keys or HMAC secrets.
 */
class EncryptedSessionStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var jvmFallbackKey: SecretKey? = null

    data class SessionSnapshot(
        val sessionToken: String? = null,
        val username: String? = null,
        val voucherHint: String? = null,
        val expiresAtUtcMs: Long? = null,
        val relayBaseUrl: String = "",
        val chatEnabled: Boolean = true,
        val selectedThemePresetId: String = "xiao_dark_obsidian",
        val cachedAdminLoginsUsed: Int = 0,
        val adminGateLockedOut: Boolean = false,
        val compactMode: Boolean = false,
        val selectedModelId: String = DEFAULT_MODEL_ID,
        val sellerWhatsAppNumber: String = "",
        val sellerStoreLabel: String = "",
    )

    private val _sessionState = MutableStateFlow(readSnapshot())
    val sessionState: StateFlow<SessionSnapshot> = _sessionState.asStateFlow()

    private fun getOrCreateKey(): SecretKey {
        val hardwareKey = runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return@runCatching existing
            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGen.init(spec)
            keyGen.generateKey()
        }.getOrNull()
        if (hardwareKey != null) return hardwareKey

        // JVM unit tests (Robolectric) do not ship the AndroidKeyStore provider.
        // Keep an ephemeral in-memory AES-256 key so tests never crash or store plaintext.
        return jvmFallbackKey ?: KeyGenerator.getInstance("AES").run {
            init(256)
            generateKey().also { jvmFallbackKey = it }
        }
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val cipherText = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(cipherText, Base64.NO_WRAP)
        return "$ivB64:$ctB64"
    }

    private fun decrypt(payload: String?): String? {
        if (payload.isNullOrBlank()) return null
        return runCatching {
            val parts = payload.split(":")
            if (parts.size != 2) return null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ct = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun readSnapshot(): SessionSnapshot {
        val expRaw = prefs.getLong(K_EXPIRES_UTC, -1L)
        return SessionSnapshot(
            sessionToken = decrypt(prefs.getString(K_SESSION_TOKEN, null)),
            username = decrypt(prefs.getString(K_USERNAME, null)),
            voucherHint = decrypt(prefs.getString(K_VOUCHER_HINT, null)),
            expiresAtUtcMs = if (expRaw > 0L) expRaw else null,
            relayBaseUrl = decrypt(prefs.getString(K_RELAY_URL, null)).orEmpty(),
            chatEnabled = prefs.getBoolean(K_CHAT_ENABLED, true),
            selectedThemePresetId = prefs.getString(K_THEME_PRESET, "xiao_dark_obsidian") ?: "xiao_dark_obsidian",
            cachedAdminLoginsUsed = prefs.getInt(K_ADMIN_LOGINS_USED, 0).coerceIn(0, 50),
            adminGateLockedOut = prefs.getBoolean(K_LOCKED_OUT, false),
            compactMode = prefs.getBoolean(K_COMPACT_MODE, false),
            selectedModelId = when (prefs.getString(K_MODEL_ID, null)) {
                null,
                "",
                "gemini-2.5-flash",
                "gemini-2.5-pro",
                "gpt-4o-mini",
                "claude-3.7-sonnet" -> DEFAULT_MODEL_ID
                else -> prefs.getString(K_MODEL_ID, DEFAULT_MODEL_ID) ?: DEFAULT_MODEL_ID
            },
            sellerWhatsAppNumber = decrypt(prefs.getString(K_SELLER_WA_NUMBER, null)).orEmpty(),
            sellerStoreLabel = decrypt(prefs.getString(K_SELLER_STORE_LABEL, null)).orEmpty(),
        )
    }

    private fun refresh() {
        _sessionState.value = readSnapshot()
    }

    fun saveVoucherSession(
        sessionToken: String,
        username: String,
        voucherHint: String,
        expiresAtUtcMs: Long,
    ) {
        prefs.edit()
            .putString(K_SESSION_TOKEN, encrypt(sessionToken))
            .putString(K_USERNAME, encrypt(username))
            .putString(K_VOUCHER_HINT, encrypt(voucherHint))
            .putLong(K_EXPIRES_UTC, expiresAtUtcMs)
            .putBoolean(K_CHAT_ENABLED, true)
            .putBoolean(K_LOCKED_OUT, false)
            .apply()
        refresh()
    }

    fun saveRelayBaseUrl(url: String): Boolean {
        val trimmed = url.trim().trimEnd('/')
        if (trimmed.isNotEmpty() && !SecretRedactor.isSafeRelayBaseUrl(trimmed)) {
            return false
        }
        prefs.edit()
            .putString(K_RELAY_URL, if (trimmed.isEmpty()) null else encrypt(trimmed))
            .apply()
        refresh()
        return true
    }

    /**
     * Stores seller WhatsApp number (international digits without '+') and optional store label.
     * No secrets, peppers, or admin tokens are accepted or stored here.
     */
    fun saveSellerWhatsAppConfig(rawNumber: String, rawStoreLabel: String): Boolean {
        val cleanNumber = rawNumber.trim()
        if (cleanNumber.isNotEmpty() && !SELLER_WA_REGEX.matches(cleanNumber)) {
            return false
        }
        val cleanLabel = SecretRedactor.redact(rawStoreLabel.trim().replace(Regex("\\s+"), " ").take(60))
        prefs.edit()
            .putString(K_SELLER_WA_NUMBER, if (cleanNumber.isEmpty()) null else encrypt(cleanNumber))
            .putString(K_SELLER_STORE_LABEL, if (cleanLabel.isEmpty()) null else encrypt(cleanLabel))
            .apply()
        refresh()
        return true
    }

    fun setThemePreset(presetId: String) {
        prefs.edit().putString(K_THEME_PRESET, presetId).apply()
        refresh()
    }

    fun setCompactMode(enabled: Boolean) {
        prefs.edit().putBoolean(K_COMPACT_MODE, enabled).apply()
        refresh()
    }

    fun setSelectedModel(modelId: String) {
        prefs.edit().putString(K_MODEL_ID, modelId).apply()
        refresh()
    }

    fun updateCachedAdminLoginsUsed(used: Int) {
        prefs.edit().putInt(K_ADMIN_LOGINS_USED, used.coerceIn(0, 50)).apply()
        refresh()
    }

    fun incrementCachedAdminLoginOptimistic(): Int {
        val next = (prefs.getInt(K_ADMIN_LOGINS_USED, 0) + 1).coerceAtMost(50)
        prefs.edit().putInt(K_ADMIN_LOGINS_USED, next).apply()
        refresh()
        return next
    }

    /**
     * Hard lockout triggered only by HTTP 401 from authenticated voucher/chat routes.
     * Immediately wipes local session token, disables chat switch, and marks lockout.
     */
    fun triggerHardLockout() {
        prefs.edit()
            .remove(K_SESSION_TOKEN)
            .remove(K_USERNAME)
            .remove(K_VOUCHER_HINT)
            .remove(K_EXPIRES_UTC)
            .putBoolean(K_CHAT_ENABLED, false)
            .putBoolean(K_LOCKED_OUT, true)
            .apply()
        refresh()
    }

    fun clearLockoutForRetry() {
        prefs.edit().putBoolean(K_LOCKED_OUT, false).apply()
        refresh()
    }

    fun sessionTokenOrNull(): String? = _sessionState.value.sessionToken

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "xiao_api_pro_session_aes256"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "xiao_encrypted_session_vault"

        private const val K_SESSION_TOKEN = "enc_session_token"
        private const val K_USERNAME = "enc_username"
        private const val K_VOUCHER_HINT = "enc_voucher_hint"
        private const val K_EXPIRES_UTC = "expires_utc_ms"
        private const val K_RELAY_URL = "enc_relay_url"
        private const val K_CHAT_ENABLED = "chat_enabled"
        private const val K_THEME_PRESET = "theme_preset_id"
        private const val K_ADMIN_LOGINS_USED = "cached_admin_logins_used"
        private const val K_LOCKED_OUT = "hard_locked_out"
        private const val K_COMPACT_MODE = "compact_mode"
        private const val K_MODEL_ID = "selected_model_id"
        private const val DEFAULT_MODEL_ID = "zr/qwen3-coder-30b"
        private const val K_SELLER_WA_NUMBER = "enc_seller_wa_number"
        private const val K_SELLER_STORE_LABEL = "enc_seller_store_label"
        private val SELLER_WA_REGEX = Regex("^[1-9][0-9]{7,14}$")
    }
}
