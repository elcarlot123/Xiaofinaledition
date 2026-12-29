package com.multiai.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.multiai.core.database.entity.AdminVoucherHistoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AdminVoucherHistoryDao {

    @Query("SELECT * FROM admin_voucher_history ORDER BY created_at_utc_ms DESC LIMIT 500")
    fun observeHistory(): Flow<List<AdminVoucherHistoryEntity>>

    @Query("SELECT * FROM admin_voucher_history WHERE voucher_id = :voucherId LIMIT 1")
    suspend fun findByVoucherId(voucherId: String): AdminVoucherHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: AdminVoucherHistoryEntity)

    @Query("DELETE FROM admin_voucher_history WHERE voucher_id = :voucherId")
    suspend fun deleteLocalEntry(voucherId: String)

    @Query("DELETE FROM admin_voucher_history")
    suspend fun clearLocalHistory()
}
