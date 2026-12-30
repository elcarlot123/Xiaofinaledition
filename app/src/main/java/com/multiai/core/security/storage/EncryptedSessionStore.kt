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
 * Stores encrypted voucher metadata, relay endpoint override, selected preferences,
 * and the server-issued admin proof token. NEVER stores passwords, HMAC secrets, or API keys.
 */
class EncryptedSessionStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var jvmFallbackKey: SecretKey? = null

    data class PendingAdminRevocation(val token: String, val relayBaseUrl: String, val tenantId: String? = null)

    data class PendingVoucherCreateRequest(
        val idempotencyKey: String,
        val username: String,
        val packageId: String,
        val tenantId: String?,
    )

    data class SessionSnapshot(
        val sessionToken: String? = null,
        val username: String? = null,
        val tenantId: String? = null,
        val voucherHint: String? = null,
        val expiresAtUtcMs: Long? = null,
        val relayBaseUrl: String = "",
        val chatEnabled: Boolean = true,
        val selectedThemePresetId: String = "xiao_dark_obsidian",
        val adminProofToken: String? = null,
        val adminProofExpiresAtUtcMs: Long? = null,
        val adminProofRelayBaseUrl: String = "",
        val adminTenantId: String? = null,
        val adminGateLockedOut: Boolean = false,
        val compactMode: Boolean = false,
        val selectedModelId: String = DEFAULT_MODEL_ID,
        val sellerWhatsAppNumber: String = "",
        val sellerStoreLabel: String = "",
        val manualPaymentConfigRevision: Long = 0L,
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

    private fun encryptForTenant(tenantId: String, plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        cipher.updateAAD(("xiao-manual-payment:" + tenantId).toByteArray(Charsets.UTF_8))
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val dataB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        return "$ivB64:$dataB64"
    }

    private fun decryptForTenant(tenantId: String, payload: String?): String? {
        if (payload.isNullOrBlank()) return null
        return runCatching {
            val parts = payload.split(":")
            if (parts.size != 2) return null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val data = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            cipher.updateAAD(("xiao-manual-payment:" + tenantId).toByteArray(Charsets.UTF_8))
            String(cipher.doFinal(data), Charsets.UTF_8)
        }.getOrNull()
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

    /**
     * Encrypts a generated Admin voucher code for local Room history.
     *
     * The voucher ID is authenticated as AES-GCM additional data so ciphertext
     * copied to another history row cannot be decrypted under a different ID.
     * The raw code is never returned to the persistence layer.
     */
    fun encryptAdminVoucherCode(voucherId: String, voucherCode: String): String? {
        if (voucherId.isBlank() || voucherId.length > 128 || voucherCode.isBlank() || voucherCode.length > 128) {
            return null
        }
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            cipher.updateAAD(("xiao-admin-voucher:" + voucherId).toByteArray(Charsets.UTF_8))
            val encrypted = cipher.doFinal(voucherCode.toByteArray(Charsets.UTF_8))
            val ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            val dataB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            "v1:$ivB64:$dataB64"
        }.getOrNull()
    }

    /**
     * Decrypts an Admin voucher history code only for an authenticated local Admin view.
     * The caller must gate this method behind the currently active Admin session.
     */
    fun decryptAdminVoucherCode(voucherId: String, encryptedPayload: String?): String? {
        if (voucherId.isBlank() || encryptedPayload.isNullOrBlank()) return null
        return runCatching {
            val parts = encryptedPayload.split(":")
            if (parts.size != 3 || parts[0] != "v1") return null
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val data = Base64.decode(parts[2], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            cipher.updateAAD(("xiao-admin-voucher:" + voucherId).toByteArray(Charsets.UTF_8))
            String(cipher.doFinal(data), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun readSnapshot(): SessionSnapshot {
        val expRaw = prefs.getLong(K_EXPIRES_UTC, -1L)
        return SessionSnapshot(
            sessionToken = decrypt(prefs.getString(K_SESSION_TOKEN, null)),
            username = decrypt(prefs.getString(K_USERNAME, null)),
            tenantId = decrypt(prefs.getString(K_TENANT_ID, null)),
            voucherHint = decrypt(prefs.getString(K_VOUCHER_HINT, null)),
            expiresAtUtcMs = if (expRaw > 0L) expRaw else null,
            relayBaseUrl = decrypt(prefs.getString(K_RELAY_URL, null)).orEmpty(),
            chatEnabled = prefs.getBoolean(K_CHAT_ENABLED, true),
            selectedThemePresetId = prefs.getString(K_THEME_PRESET, "xiao_dark_obsidian") ?: "xiao_dark_obsidian",
            adminProofToken = decrypt(prefs.getString(K_ADMIN_PROOF_TOKEN, null)),
            adminProofExpiresAtUtcMs = prefs.getLong(K_ADMIN_PROOF_EXPIRES_UTC, -1L).takeIf { it > 0L },
            adminProofRelayBaseUrl = decrypt(prefs.getString(K_ADMIN_PROOF_RELAY_URL, null)).orEmpty(),
            adminTenantId = decrypt(prefs.getString(K_ADMIN_TENANT_ID, null)),
            adminGateLockedOut = prefs.getBoolean(K_LOCKED_OUT, false),
            compactMode = prefs.getBoolean(K_COMPACT_MODE, false),
            // Model availability is tenant-scoped and fetched from the backend.
            // Legacy hardcoded/global model IDs are intentionally not treated as defaults.
            selectedModelId = prefs.getString(K_MODEL_ID, null)
                ?.takeIf { it.isNotBlank() && !it.startsWith("zr/") }
                .orEmpty(),
            sellerWhatsAppNumber = decrypt(prefs.getString(K_SELLER_WA_NUMBER, null)).orEmpty(),
            sellerStoreLabel = decrypt(prefs.getString(K_SELLER_STORE_LABEL, null)).orEmpty(),
            manualPaymentConfigRevision = prefs.getLong(K_MANUAL_PAYMENT_REVISION, 0L),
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
        tenantId: String? = null,
    ) {
        prefs.edit()
            .putString(K_SESSION_TOKEN, encrypt(sessionToken))
            .putString(K_USERNAME, encrypt(username))
            .putString(K_TENANT_ID, tenantId?.takeIf { it.isNotBlank() }?.let(::encrypt))
            .putString(K_VOUCHER_HINT, encrypt(voucherHint))
            .putLong(K_EXPIRES_UTC, expiresAtUtcMs)
            .putBoolean(K_CHAT_ENABLED, true)
            .putBoolean(K_LOCKED_OUT, false)
            .apply()
        refresh()
    }

    /**
     * Updates only the server-confirmed voucher expiry for the same active buyer token.
     * A late refresh response must never overwrite a newer activation or migrated session.
     */
    fun updateVoucherExpiryIfSameSession(sessionToken: String, expiresAtUtcMs: Long): Boolean {
        val cleanToken = sessionToken.trim()
        if (cleanToken.length < 32 || expiresAtUtcMs <= 0L) return false
        val storedToken = decrypt(prefs.getString(K_SESSION_TOKEN, null))
        if (storedToken != cleanToken) return false
        prefs.edit().putLong(K_EXPIRES_UTC, expiresAtUtcMs).apply()
        refresh()
        return true
    }

    fun saveRelayBaseUrl(url: String): Boolean {
        val trimmed = url.trim().trimEnd('/')
        if (trimmed.isNotEmpty() && !SecretRedactor.isSafeRelayBaseUrl(trimmed)) {
            return false
        }
        val currentRelay = decrypt(prefs.getString(K_RELAY_URL, null)).orEmpty()
        val editor = prefs.edit()
            .putString(K_RELAY_URL, if (trimmed.isEmpty()) null else encrypt(trimmed))
        if (currentRelay != trimmed) {
            editor.remove(K_ADMIN_PROOF_TOKEN)
                .remove(K_ADMIN_PROOF_EXPIRES_UTC)
                .remove(K_ADMIN_PROOF_RELAY_URL)
        }
        editor.apply()
        refresh()
        return true
    }

    /**
     * Persists only the server-issued bearer proof, encrypted with the Android Keystore AES-GCM key.
     * The relay binding prevents accidentally presenting a token to a different endpoint.
     */
    fun saveAdminProofSession(token: String, expiresAtUtcMs: Long, relayBaseUrl: String, tenantId: String? = null): Boolean {
        val cleanToken = token.trim()
        val cleanRelay = relayBaseUrl.trim().trimEnd('/')
        if (cleanToken.length < 32 || expiresAtUtcMs <= 0L ||
            !SecretRedactor.isSafeRelayBaseUrl(cleanRelay) ||
            cleanRelay != decrypt(prefs.getString(K_RELAY_URL, null)).orEmpty()
        ) {
            return false
        }
        prefs.edit()
            .putString(K_ADMIN_PROOF_TOKEN, encrypt(cleanToken))
            .putLong(K_ADMIN_PROOF_EXPIRES_UTC, expiresAtUtcMs)
            .putString(K_ADMIN_PROOF_RELAY_URL, encrypt(cleanRelay))
            .putString(K_ADMIN_TENANT_ID, tenantId?.takeIf { it.isNotBlank() }?.let(::encrypt))
            .apply()
        refresh()
        return true
    }

    /**
     * Keeps a logout revocation credential separately from the active admin session.
     * This allows a later retry after offline logout without restoring admin access.
     */
    fun savePendingAdminRevocation(token: String, relayBaseUrl: String, tenantId: String? = null): Boolean {
        val cleanToken = token.trim()
        val cleanRelay = relayBaseUrl.trim().trimEnd('/')
        if (cleanToken.length < 32 || !SecretRedactor.isSafeRelayBaseUrl(cleanRelay)) return false
        prefs.edit()
            .putString(K_PENDING_ADMIN_REVOCATION_TOKEN, encrypt(cleanToken))
            .putString(K_PENDING_ADMIN_REVOCATION_RELAY, encrypt(cleanRelay))
            .putString(K_PENDING_ADMIN_REVOCATION_TENANT, tenantId?.takeIf { it.isNotBlank() }?.let(::encrypt))
            .apply()
        return true
    }

    fun pendingAdminRevocationOrNull(): PendingAdminRevocation? {
        val token = decrypt(prefs.getString(K_PENDING_ADMIN_REVOCATION_TOKEN, null))
            ?.takeIf { it.length >= 32 } ?: return null
        val relay = decrypt(prefs.getString(K_PENDING_ADMIN_REVOCATION_RELAY, null))
            ?.takeIf { SecretRedactor.isSafeRelayBaseUrl(it) } ?: return null
        return PendingAdminRevocation(token, relay, decrypt(prefs.getString(K_PENDING_ADMIN_REVOCATION_TENANT, null)))
    }

    fun clearPendingAdminRevocation() {
        prefs.edit()
            .remove(K_PENDING_ADMIN_REVOCATION_TOKEN)
            .remove(K_PENDING_ADMIN_REVOCATION_RELAY)
            .remove(K_PENDING_ADMIN_REVOCATION_TENANT)
            .apply()
    }

    /**
     * Persist the non-secret identity of an in-flight voucher create request so process death
     * cannot silently generate a new Idempotency-Key. The payload is AES-GCM encrypted with
     * the Android Keystore key; it never contains a voucher code or provider credential.
     */
    fun savePendingVoucherCreateRequest(
        idempotencyKey: String,
        username: String,
        packageId: String,
        tenantId: String?,
    ): Boolean {
        val key = idempotencyKey.trim()
        val cleanUsername = username.trim()
        val cleanPackageId = packageId.trim()
        val cleanTenantId = tenantId?.trim().orEmpty()
        if (!Regex("^[A-Za-z0-9._-]{16,64}$").matches(key) ||
            !Regex("^[A-Za-z0-9._-]{3,40}$").matches(cleanUsername) ||
            !Regex("^[A-Za-z0-9._-]{1,64}$").matches(cleanPackageId) ||
            cleanTenantId.length > 128 ||
            cleanTenantId.any { Character.isISOControl(it) }
        ) return false

        fun encode(value: String): String = Base64.encodeToString(
            value.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
        val payload = listOf(key, cleanUsername, cleanPackageId, cleanTenantId)
            .joinToString("|", transform = ::encode)
        val encrypted = runCatching { encrypt(payload) }.getOrNull() ?: return false
        prefs.edit().putString(K_PENDING_VOUCHER_CREATE, encrypted).apply()
        return true
    }

    fun pendingVoucherCreateRequestOrNull(): PendingVoucherCreateRequest? {
        val payload = decrypt(prefs.getString(K_PENDING_VOUCHER_CREATE, null)) ?: return null
        val encoded = payload.split("|")
        if (encoded.size != 4) return null
        val values = runCatching {
            encoded.map { item ->
                String(
                    Base64.decode(item, Base64.URL_SAFE or Base64.NO_WRAP),
                    Charsets.UTF_8,
                )
            }
        }.getOrNull() ?: return null
        val (key, username, packageId, tenantId) = values
        if (!Regex("^[A-Za-z0-9._-]{16,64}$").matches(key) ||
            !Regex("^[A-Za-z0-9._-]{3,40}$").matches(username) ||
            !Regex("^[A-Za-z0-9._-]{1,64}$").matches(packageId) ||
            tenantId.length > 128 ||
            tenantId.any { Character.isISOControl(it) }
        ) return null
        return PendingVoucherCreateRequest(key, username, packageId, tenantId.ifBlank { null })
    }

    fun clearPendingVoucherCreateRequest() {
        prefs.edit().remove(K_PENDING_VOUCHER_CREATE).apply()
    }

    fun clearAdminProofSession() {
        prefs.edit()
            .remove(K_ADMIN_PROOF_TOKEN)
            .remove(K_ADMIN_PROOF_EXPIRES_UTC)
            .remove(K_ADMIN_PROOF_RELAY_URL)
            .remove(K_ADMIN_TENANT_ID)
            .apply()
        refresh()
    }

    /**
     * Stores seller WhatsApp number (international digits without '+') and optional store label.
     * No secrets, peppers, or admin tokens are accepted or stored here.
     */
    /**
     * Stores seller payment details under a tenant-derived preference key.
     * The tenant must be the currently verified admin tenant; values are AES-GCM encrypted.
     */
    fun saveManualPaymentConfig(tenantId: String?, methodLabel: String, instructions: String, qrisPayload: String): Boolean {
        val tenant = tenantId?.trim()?.takeIf { it.isNotEmpty() && it.length <= 128 && it.none { ch -> ch.isISOControl() } }
            ?: return false
        val config = com.multiai.feature.voucher.domain.ManualPaymentConfig.validate(
            methodLabel, instructions, qrisPayload,
        ) ?: return false
        val payload = listOf(config.methodLabel, config.instructions, config.qrisPayload).joinToString(":") { value ->
            Base64.encodeToString(value.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        }
        val encrypted = runCatching { encryptForTenant(tenant, payload) }.getOrNull() ?: return false
        prefs.edit()
            .putString(manualPaymentKey(tenant), encrypted)
            .putLong(K_MANUAL_PAYMENT_REVISION, System.currentTimeMillis())
            .apply()
        refresh()
        return true
    }

    /** Returns a config only for an exact, valid tenant key; never consults legacy/global data. */
    fun manualPaymentConfigForTenant(tenantId: String?): com.multiai.feature.voucher.domain.ManualPaymentConfig? {
        val tenant = tenantId?.trim()?.takeIf { it.isNotEmpty() && it.length <= 128 && it.none { ch -> ch.isISOControl() } }
            ?: return null
        val payload = decryptForTenant(tenant, prefs.getString(manualPaymentKey(tenant), null)) ?: return null
        val parts = payload.split(":")
        if (parts.size != 3) return null
        val values = runCatching {
            parts.map { part -> String(Base64.decode(part, Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8) }
        }.getOrNull() ?: return null
        return com.multiai.feature.voucher.domain.ManualPaymentConfig.validate(values[0], values[1], values[2])
    }

    fun clearManualPaymentConfig(tenantId: String?): Boolean {
        val tenant = tenantId?.trim()?.takeIf { it.isNotEmpty() && it.length <= 128 && it.none(Char::isISOControl) }
            ?: return false
        prefs.edit()
            .remove(manualPaymentKey(tenant))
            .putLong(K_MANUAL_PAYMENT_REVISION, System.currentTimeMillis())
            .apply()
        refresh()
        return true
    }

    private fun manualPaymentKey(tenantId: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(tenantId.toByteArray(Charsets.UTF_8))
        val suffix = Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return "enc_manual_payment_$suffix"
    }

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

    /**
     * Hard lockout triggered only by HTTP 401 from authenticated voucher/chat routes.
     * Immediately wipes local session token, disables chat switch, and marks lockout.
     */
    fun triggerHardLockout() {
        prefs.edit()
            .remove(K_SESSION_TOKEN)
            .remove(K_USERNAME)
            .remove(K_TENANT_ID)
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
        private const val K_TENANT_ID = "enc_tenant_id"
        private const val K_VOUCHER_HINT = "enc_voucher_hint"
        private const val K_EXPIRES_UTC = "expires_utc_ms"
        private const val K_RELAY_URL = "enc_relay_url"
        private const val K_CHAT_ENABLED = "chat_enabled"
        private const val K_THEME_PRESET = "theme_preset_id"
        private const val K_ADMIN_PROOF_TOKEN = "enc_admin_proof_token"
        private const val K_ADMIN_PROOF_EXPIRES_UTC = "admin_proof_expires_utc_ms"
        private const val K_ADMIN_PROOF_RELAY_URL = "enc_admin_proof_relay_url"
        private const val K_ADMIN_TENANT_ID = "enc_admin_tenant_id"
        private const val K_PENDING_ADMIN_REVOCATION_TOKEN = "enc_pending_admin_revocation_token"
        private const val K_PENDING_ADMIN_REVOCATION_RELAY = "enc_pending_admin_revocation_relay"
        private const val K_PENDING_ADMIN_REVOCATION_TENANT = "enc_pending_admin_revocation_tenant"
        private const val K_PENDING_VOUCHER_CREATE = "enc_pending_voucher_create_request"
        private const val K_LOCKED_OUT = "hard_locked_out"
        private const val K_COMPACT_MODE = "compact_mode"
        private const val K_MODEL_ID = "selected_model_id"
        private const val DEFAULT_MODEL_ID = ""
        private const val K_SELLER_WA_NUMBER = "enc_seller_wa_number"
        private const val K_SELLER_STORE_LABEL = "enc_seller_store_label"
        private const val K_MANUAL_PAYMENT_REVISION = "manual_payment_config_revision"
        private val SELLER_WA_REGEX = Regex("^[1-9][0-9]{7,14}$")
    }
}
