package com.multiai.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Locally retained Admin voucher history.
 *
 * The raw voucher code is NEVER stored in Room. Only an AES-GCM ciphertext created
 * with the Android Keystore-backed EncryptedSessionStore is persisted.
 */
@Entity(
    tableName = "admin_voucher_history",
    indices = [
        Index(value = ["created_at_utc_ms"]),
        Index(value = ["tenant_id", "created_at_utc_ms"]),
    ],
)
data class AdminVoucherHistoryEntity(
    @PrimaryKey
    @ColumnInfo(name = "voucher_id")
    val voucherId: String,
    @ColumnInfo(name = "username")
    val username: String,
    @ColumnInfo(name = "package_id")
    val packageId: String,
    @ColumnInfo(name = "package_name")
    val packageName: String,
    @ColumnInfo(name = "duration_days")
    val durationDays: Int,
    @ColumnInfo(name = "voucher_hint")
    val voucherHint: String,
    // AES-256-GCM ciphertext only; the raw server-issued code is never stored in Room.
    @ColumnInfo(name = "encrypted_voucher_code")
    val encryptedVoucherCode: String,
    @ColumnInfo(name = "created_at_utc_ms")
    val createdAtUtcMs: Long,
    @ColumnInfo(name = "expires_at_utc_ms")
    val expiresAtUtcMs: Long,
    @ColumnInfo(name = "tenant_id", defaultValue = "'seller_001'")
    val tenantId: String = "seller_001",
)
