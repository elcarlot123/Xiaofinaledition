
package com.multiai.core.network.model

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class CreateAdminVoucherRequest(
    val username: String,
    @Json(name = "package_id") val packageId: String,
)

@JsonClass(generateAdapter = true)
data class CreateAdminVoucherResponse(
    @Json(name = "voucher_id") val voucherId: String,
    @Json(name = "voucher_code") val voucherCode: String? = null,
    @Json(name = "voucher_hint") val voucherHint: String? = null,
    val username: String? = null,
    @Json(name = "package_id") val packageId: String? = null,
    @Json(name = "package_name") val packageName: String? = null,
    @Json(name = "duration_days") val durationDays: Int? = null,
    @Json(name = "created_at_utc_ms") val createdAtUtcMs: Long? = null,
    @Json(name = "expires_at_utc_ms") val expiresAtUtcMs: Long? = null,
    @Json(name = "idempotent_replay") val idempotentReplay: Boolean = false,
    @Json(name = "recovery_expires_at_utc_ms") val recoveryExpiresAtUtcMs: Long? = null,
    @Json(name = "recovery_expired") val recoveryExpired: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class CreateAdminVoucherError(
    val error: String? = null,
    @Json(name = "voucher_id") val voucherId: String? = null,
    @Json(name = "voucher_hint") val voucherHint: String? = null,
    @Json(name = "recovery_expired") val recoveryExpired: Boolean = false,
)
