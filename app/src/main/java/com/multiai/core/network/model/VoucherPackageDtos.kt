package com.multiai.core.network.model

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class VoucherPackageDto(
    val id: String,
    val name: String,
    @Json(name = "duration_days") val durationDays: Int,
    @Json(name = "price_idr") val priceIdr: Long,
    val currency: String = "IDR",
    @Json(name = "quota_note") val quotaNote: String = "",
    @Json(name = "is_active") val isActive: Boolean = true,
    @Json(name = "sort_order") val sortOrder: Int = 0,
    @Json(name = "updated_at_utc_ms") val updatedAtUtcMs: Long = 0L,
)

@JsonClass(generateAdapter = true)
data class VoucherPackageCatalogResponse(
    val packages: List<VoucherPackageDto>,
    @Json(name = "server_utc_ms") val serverUtcMs: Long = 0L,
)

@JsonClass(generateAdapter = true)
data class SaveVoucherPackagesRequest(
    val packages: List<VoucherPackageDto>,
)

@JsonClass(generateAdapter = true)
data class SaveVoucherPackagesResponse(
    val saved: Int,
    @Json(name = "server_utc_ms") val serverUtcMs: Long,
    val packages: List<VoucherPackageDto>,
)
