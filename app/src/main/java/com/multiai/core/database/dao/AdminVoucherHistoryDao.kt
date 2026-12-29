package com.multiai.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.multiai.core.database.entity.AdminVoucherHistoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AdminVoucherHistoryDao {

    @Query("SELECT * FROM admin_voucher_history WHERE tenant_id = :tenantId ORDER BY created_at_utc_ms DESC LIMIT 500")
    fun observeHistory(tenantId: String): Flow<List<AdminVoucherHistoryEntity>>

    @Query("SELECT * FROM admin_voucher_history WHERE tenant_id = :tenantId AND voucher_id = :voucherId LIMIT 1")
    suspend fun findByVoucherId(tenantId: String, voucherId: String): AdminVoucherHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: AdminVoucherHistoryEntity)

    /** Tenant is explicit and authoritative; never trust a mismatched entity tenant. */
    @Transaction
    suspend fun upsert(tenantId: String, entry: AdminVoucherHistoryEntity) {
        require(tenantId.isNotBlank()) { "tenantId must not be blank" }
        insert(entry.copy(tenantId = tenantId))
    }

    @Query("DELETE FROM admin_voucher_history WHERE tenant_id = :tenantId AND voucher_id = :voucherId")
    suspend fun deleteLocalEntry(tenantId: String, voucherId: String)

    @Query("DELETE FROM admin_voucher_history WHERE tenant_id = :tenantId")
    suspend fun clearLocalHistory(tenantId: String)
}
