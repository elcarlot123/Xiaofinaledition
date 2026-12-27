package com.multiai.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.multiai.core.database.entity.VoucherPackageEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface VoucherPackageDao {

    @Query("SELECT * FROM voucher_packages WHERE is_active = 1 ORDER BY sort_order ASC, price_idr ASC")
    fun observeActivePackages(): Flow<List<VoucherPackageEntity>>

    @Query("SELECT * FROM voucher_packages ORDER BY sort_order ASC, updated_at_utc_ms DESC")
    fun observeAllPackages(): Flow<List<VoucherPackageEntity>>

    @Query("SELECT * FROM voucher_packages ORDER BY sort_order ASC, updated_at_utc_ms DESC")
    suspend fun getAllPackagesSnapshot(): List<VoucherPackageEntity>

    @Query("SELECT * FROM voucher_packages WHERE id = :packageId LIMIT 1")
    suspend fun getPackageById(packageId: String): VoucherPackageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPackage(pkg: VoucherPackageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPackages(packages: List<VoucherPackageEntity>)

    @Query("UPDATE voucher_packages SET is_active = :active, updated_at_utc_ms = :updatedAt WHERE id = :packageId")
    suspend fun setPackageActive(packageId: String, active: Boolean, updatedAt: Long)

    @Query("DELETE FROM voucher_packages WHERE id = :packageId")
    suspend fun deletePackage(packageId: String)

    @Query("DELETE FROM voucher_packages WHERE is_active = 1")
    suspend fun clearActivePackages()

    @Query("DELETE FROM voucher_packages")
    suspend fun clearAllPackages()

    @Transaction
    suspend fun replaceActivePackages(serverActive: List<VoucherPackageEntity>) {
        clearActivePackages()
        if (serverActive.isNotEmpty()) {
            upsertPackages(serverActive.filter { it.isActive })
        }
    }

    @Transaction
    suspend fun replaceAllPackages(packages: List<VoucherPackageEntity>) {
        clearAllPackages()
        if (packages.isNotEmpty()) {
            upsertPackages(packages)
        }
    }
}
