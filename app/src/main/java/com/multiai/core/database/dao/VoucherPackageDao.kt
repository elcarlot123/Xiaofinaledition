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

    @Query("SELECT * FROM voucher_packages WHERE tenant_id = :tenantId AND is_active = 1 ORDER BY sort_order ASC, price_idr ASC")
    fun observeActivePackages(tenantId: String): Flow<List<VoucherPackageEntity>>

    @Query("SELECT * FROM voucher_packages WHERE tenant_id = :tenantId ORDER BY sort_order ASC, updated_at_utc_ms DESC")
    fun observeAllPackages(tenantId: String): Flow<List<VoucherPackageEntity>>

    @Query("SELECT * FROM voucher_packages WHERE tenant_id = :tenantId ORDER BY sort_order ASC, updated_at_utc_ms DESC")
    suspend fun getAllPackagesSnapshot(tenantId: String): List<VoucherPackageEntity>

    @Query("SELECT * FROM voucher_packages WHERE tenant_id = :tenantId AND id = :packageId LIMIT 1")
    suspend fun getPackageById(tenantId: String, packageId: String): VoucherPackageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPackage(pkg: VoucherPackageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPackages(packages: List<VoucherPackageEntity>)

    @Query("UPDATE voucher_packages SET is_active = :active, updated_at_utc_ms = :updatedAt WHERE tenant_id = :tenantId AND id = :packageId")
    suspend fun setPackageActive(tenantId: String, packageId: String, active: Boolean, updatedAt: Long)

    @Query("DELETE FROM voucher_packages WHERE tenant_id = :tenantId AND id = :packageId")
    suspend fun deletePackage(tenantId: String, packageId: String)

    @Query("DELETE FROM voucher_packages WHERE tenant_id = :tenantId AND is_active = 1")
    suspend fun clearActivePackages(tenantId: String)

    @Query("DELETE FROM voucher_packages WHERE tenant_id = :tenantId")
    suspend fun clearAllPackages(tenantId: String)

    @Transaction
    suspend fun replaceActivePackages(tenantId: String, serverActive: List<VoucherPackageEntity>) {
        clearActivePackages(tenantId)
        if (serverActive.isNotEmpty()) {
            upsertPackages(serverActive.filter { it.tenantId == tenantId && it.isActive })
        }
    }

    @Transaction
    suspend fun replaceAllPackages(tenantId: String, packages: List<VoucherPackageEntity>) {
        clearAllPackages(tenantId)
        if (packages.isNotEmpty()) {
            upsertPackages(packages.filter { it.tenantId == tenantId })
        }
    }
}
