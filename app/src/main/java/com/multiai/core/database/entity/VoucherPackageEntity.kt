package com.multiai.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

/**
 * Commercial metadata catalog for voucher packages.
 *
 * Package IDs are tenant-local. The composite key prevents one tenant's package
 * from replacing another tenant's package when both choose the same public ID.
 *
 * SECURITY INVARIANT:
 * - Stores ONLY public catalog metadata and its tenant owner.
 * - NEVER stores raw voucher codes, salts/peppers, HMAC secrets, or provider API keys.
 */
@Entity(
    tableName = "voucher_packages",
    primaryKeys = ["tenant_id", "id"],
    indices = [
        Index(value = ["tenant_id", "is_active", "sort_order"]),
    ],
)
data class VoucherPackageEntity(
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
    @ColumnInfo(name = "tenant_id", defaultValue = "'seller_001'")
    val tenantId: String = "seller_001",
)
