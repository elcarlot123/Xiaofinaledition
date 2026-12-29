package com.multiai.core.database

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.multiai.core.database.entity.AdminVoucherHistoryEntity
import com.multiai.core.database.migration.DatabaseMigrations
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AdminVoucherHistoryTenantIsolationTest {

    private lateinit var database: MultiAiDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, MultiAiDatabase::class.java)
            .allowMainThreadQueries()
            .addMigrations(*DatabaseMigrations.ALL)
            .build()
    }

    @After
    fun tearDown() {
        if (::database.isInitialized) database.close()
    }

    @Test
    fun sameVoucherIdCanBeStoredIndependentlyForTwoTenants() = runBlocking {
        val dao = database.adminVoucherHistoryDao()
        dao.upsert("tenant-a", history("shared-id", "tenant-a"))
        // The DAO argument is authoritative even if a caller supplies a mismatched entity.
        dao.upsert("tenant-b", history("shared-id", "tenant-b"))
        dao.upsert("tenant-b", history("mismatch-id", "tenant-a"))

        assertEquals("tenant-a", dao.findByVoucherId("tenant-a", "shared-id")?.tenantId)
        assertEquals("tenant-b", dao.findByVoucherId("tenant-b", "shared-id")?.tenantId)
        assertEquals("ciphertext-tenant-a", dao.findByVoucherId("tenant-a", "shared-id")?.encryptedVoucherCode)
        assertEquals("ciphertext-tenant-b", dao.findByVoucherId("tenant-b", "shared-id")?.encryptedVoucherCode)
        assertEquals("tenant-b", dao.findByVoucherId("tenant-b", "mismatch-id")?.tenantId)
    }

    @Test
    fun deleteAndClearAreTenantScoped() = runBlocking {
        val dao = database.adminVoucherHistoryDao()
        dao.upsert("tenant-a", history("same-id", "tenant-a"))
        dao.upsert("tenant-a", history("a-only", "tenant-a"))
        dao.upsert("tenant-b", history("same-id", "tenant-b"))

        dao.deleteLocalEntry("tenant-a", "same-id")
        assertEquals(null, dao.findByVoucherId("tenant-a", "same-id"))
        assertNotNull(dao.findByVoucherId("tenant-b", "same-id"))

        dao.clearLocalHistory("tenant-a")
        assertEquals(null, dao.findByVoucherId("tenant-a", "a-only"))
        assertNotNull(dao.findByVoucherId("tenant-b", "same-id"))
    }

    @Test
    fun migrationSixToSevenPreservesRowsAndMapsLegacyTenant() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "admin-voucher-history-v6-v7-test.db"
        context.deleteDatabase(name)
        val factory = FrameworkSQLiteOpenHelperFactory()

        val versionSix = factory.create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(6) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE admin_voucher_history (
                                voucher_id TEXT NOT NULL,
                                username TEXT NOT NULL,
                                package_id TEXT NOT NULL,
                                package_name TEXT NOT NULL,
                                duration_days INTEGER NOT NULL,
                                voucher_hint TEXT NOT NULL,
                                encrypted_voucher_code TEXT NOT NULL,
                                created_at_utc_ms INTEGER NOT NULL,
                                expires_at_utc_ms INTEGER NOT NULL,
                                tenant_id TEXT NOT NULL DEFAULT 'seller_001',
                                PRIMARY KEY(voucher_id)
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO admin_voucher_history
                            (voucher_id, username, package_id, package_name, duration_days,
                             voucher_hint, encrypted_voucher_code, created_at_utc_ms,
                             expires_at_utc_ms, tenant_id)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """.trimIndent(),
                            arrayOf<Any?>("legacy-id", "legacy-user", "pkg", "Package", 30,
                                "1234", "aes-gcm-ciphertext", 1000L, 2000L, "seller_001"),
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        versionSix.writableDatabase
        versionSix.close()

        val versionSeven = factory.create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(7) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        assertEquals(6, oldVersion)
                        assertEquals(7, newVersion)
                        DatabaseMigrations.MIGRATION_6_7.migrate(db)
                    }
                })
                .build(),
        )

        try {
            val cursor = versionSeven.readableDatabase.query(
                "SELECT tenant_id, voucher_id, encrypted_voucher_code FROM admin_voucher_history",
            )
            cursor.use {
                assertEquals(true, it.moveToFirst())
                assertEquals("seller_001", it.getString(0))
                assertEquals("legacy-id", it.getString(1))
                assertEquals("aes-gcm-ciphertext", it.getString(2))
                assertEquals(false, it.moveToNext())
            }

            val primaryKey = versionSeven.readableDatabase.query(
                "PRAGMA table_info(admin_voucher_history)",
            )
            primaryKey.use {
                var tenantPkOrder = 0
                var voucherPkOrder = 0
                while (it.moveToNext()) {
                    when (it.getString(it.getColumnIndexOrThrow("name"))) {
                        "tenant_id" -> tenantPkOrder = it.getInt(it.getColumnIndexOrThrow("pk"))
                        "voucher_id" -> voucherPkOrder = it.getInt(it.getColumnIndexOrThrow("pk"))
                    }
                }
                assertEquals(1, tenantPkOrder)
                assertEquals(2, voucherPkOrder)
            }
        } finally {
            versionSeven.close()
            context.deleteDatabase(name)
        }
    }

    private fun history(voucherId: String, tenantId: String) = AdminVoucherHistoryEntity(
        voucherId = voucherId,
        username = "user-$tenantId",
        packageId = "pkg",
        packageName = "Package",
        durationDays = 30,
        voucherHint = "1234",
        encryptedVoucherCode = "ciphertext-$tenantId",
        createdAtUtcMs = 1_000L,
        expiresAtUtcMs = 2_000L,
        tenantId = tenantId,
    )
}
