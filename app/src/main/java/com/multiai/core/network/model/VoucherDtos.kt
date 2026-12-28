package com.multiai.core.network.model

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class ActivateVoucherRequest(
    val username: String,
    @Json(name = "voucher_code") val voucherCode: String,
    val nonce: String,
    @Json(name = "client_ts_ms") val clientTimestampMs: Long,
)

@JsonClass(generateAdapter = true)
data class ActivateVoucherResponse(
    @Json(name = "session_token") val sessionToken: String,
    val username: String,
    @Json(name = "voucher_hint") val voucherHint: String,
    @Json(name = "expires_at_utc_ms") val expiresAtUtcMs: Long,
    @Json(name = "server_utc_ms") val serverUtcMs: Long,
    @Json(name = "device_fingerprint_short") val deviceFingerprintShort: String,
)

@JsonClass(generateAdapter = true)
data class RefreshUtcRequest(
    val nonce: String,
    @Json(name = "client_ts_ms") val clientTimestampMs: Long,
)

@JsonClass(generateAdapter = true)
data class RefreshUtcResponse(
    @Json(name = "server_utc_ms") val serverUtcMs: Long,
    @Json(name = "expires_at_utc_ms") val expiresAtUtcMs: Long?,
    @Json(name = "is_banned") val isBanned: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class MigrateDeviceRequest(
    val username: String,
    @Json(name = "migration_code") val migrationCode: String,
    val nonce: String,
    @Json(name = "client_ts_ms") val clientTimestampMs: Long,
)

@JsonClass(generateAdapter = true)
data class AdminChallengeResponse(
    @Json(name = "challenge_hex") val challengeHex: String,
    @Json(name = "expires_at_utc_ms") val expiresAtUtcMs: Long,
    val nonce: String,
    @Json(name = "server_utc_ms") val serverUtcMs: Long,
)

@JsonClass(generateAdapter = true)
data class AdminVerifyRequest(
    @Json(name = "challenge_hex") val challengeHex: String,
    @Json(name = "hmac_tag_hex") val hmacTagHex: String,
    val nonce: String,
)

@JsonClass(generateAdapter = true)
data class AdminVerifyResponse(
    val verified: Boolean,
    @Json(name = "admin_proof_token") val adminProofToken: String? = null,
    @Json(name = "expires_at_utc_ms") val expiresAtUtcMs: Long? = null,
    @Json(name = "server_utc_ms") val serverUtcMs: Long,
)

@JsonClass(generateAdapter = true)
data class AdminSessionResponse(
    val valid: Boolean,
    @Json(name = "expires_at_utc_ms") val expiresAtUtcMs: Long? = null,
    @Json(name = "server_utc_ms") val serverUtcMs: Long,
)

@JsonClass(generateAdapter = true)
data class AdminLogoutResponse(
    val revoked: Boolean,
    @Json(name = "server_utc_ms") val serverUtcMs: Long,
)
