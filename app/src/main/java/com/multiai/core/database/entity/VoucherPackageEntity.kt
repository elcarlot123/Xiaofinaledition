package com.multiai.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Commercial metadata catalog for voucher packages.
 *
 * SECURITY INVARIANT:
 * - Stores ONLY public catalog metadata (name, duration, price, currency, quota note, sort order).
 * - NEVER stores raw voucher codes, salts/peppers, HMAC secrets, or provider API keys.
 */
@Entity(
    tableName = "voucher_packages",
    indices = [
        Index(value = ["is_active", "sort_order"]),
    ],
)
data class VoucherPackageEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "duration_days")
    val durationDays: Int,
    @ColumnInfo(name = "price_idr")
    val priceIdr: Long,
    @ColumnInfo(name = "currency", defaultValue = "'IDR'")
    val currency: String = "IDR",
    @ColumnInfo(name = "quota_note")
    val quotaNote: String = "",
    @ColumnInfo(name = "is_active", defaultValue = "1")
    val isActive: Boolean = true,
    @ColumnInfo(name = "sort_order", defaultValue = "0")
    val sortOrder: Int = 0,
    @ColumnInfo(name = "updated_at_utc_ms", defaultValue = "0")
    val updatedAtUtcMs: Long = 0L,
)
