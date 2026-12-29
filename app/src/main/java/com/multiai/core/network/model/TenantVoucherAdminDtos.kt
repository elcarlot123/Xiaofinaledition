package com.multiai.core.network.model

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

/**
 * Tenant-scoped Admin voucher package contract.
 *
 * The Worker returns SQLite integer flags for package reads, while writes accept
 * JSON booleans through VoucherPackageDto. Keep the read and write DTOs distinct.
 */
@JsonClass(generateAdapter = true)
data class TenantVoucherPackagesResponse(
    val packages: List<TenantVoucherPackageDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class TenantVoucherPackageDto(
    val id: String,
    val name: String,
    @Json(name = "duration_days") val durationDays: Int,
    @Json(name = "price_idr") val priceIdr: Long,
    val currency: String = "IDR",
    @Json(name = "quota_note") val quotaNote: String = "",
    @Json(name = "is_active") val isActive: Int = 1,
    @Json(name = "sort_order") val sortOrder: Int = 0,
    @Json(name = "updated_at_utc_ms") val updatedAtUtcMs: Long = 0L,
)

@JsonClass(generateAdapter = true)
data class TenantVoucherPackagesMutationRequest(
    val packages: List<VoucherPackageDto>,
)

@JsonClass(generateAdapter = true)
data class TenantVoucherPackagesMutationResponse(
    val saved: Int,
)

@JsonClass(generateAdapter = true)
data class TenantVouchersResponse(
    val vouchers: List<TenantVoucherDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class TenantVoucherDto(
    val id: String,
    val username: String,
    @Json(name = "package_id") val packageId: String?,
    @Json(name = "created_at_utc_ms") val createdAtUtcMs: Long,
    @Json(name = "expires_at_utc_ms") val expiresAtUtcMs: Long,
    @Json(name = "activated_at_utc_ms") val activatedAtUtcMs: Long?,
    @Json(name = "is_banned") val isBanned: Int,
    @Json(name = "device_fingerprint_short") val deviceFingerprintShort: String?,
)

@JsonClass(generateAdapter = true)
data class TenantVoucherRenewRequest(
    @Json(name = "voucher_code") val voucherCode: String,
    val nonce: String,
)

@JsonClass(generateAdapter = true)
data class TenantVoucherRenewResponse(
    val renewed: Boolean,
    val replayed: Boolean = false,
    @Json(name = "tenant_id") val tenantId: String,
    @Json(name = "expires_at_utc_ms") val expiresAtUtcMs: Long,
    @Json(name = "extended_by_ms") val extendedByMs: Long,
    @Json(name = "consumed_voucher_hint") val consumedVoucherHint: String,
    @Json(name = "server_utc_ms") val serverUtcMs: Long,
)

/**
 * POST /v2/vouchers/refresh revalidates the current tenant buyer session and
 * returns the voucher's existing server expiry. It does not extend voucher TTL.
 */
@JsonClass(generateAdapter = true)
data class TenantVoucherRefreshResponse(
    @Json(name = "server_utc_ms") val serverUtcMs: Long,
    @Json(name = "expires_at_utc_ms") val expiresAtUtcMs: Long,
    @Json(name = "is_banned") val isBanned: Boolean = false,
)

/**
 * Buyer-visible tenant package catalog. The Worker returns is_active as a JSON boolean
 * and derives the tenant from the authenticated buyer session.
 */
@JsonClass(generateAdapter = true)
data class TenantClientVoucherPackagesResponse(
    val packages: List<VoucherPackageDto> = emptyList(),
    @Json(name = "server_utc_ms") val serverUtcMs: Long = 0L,
)
