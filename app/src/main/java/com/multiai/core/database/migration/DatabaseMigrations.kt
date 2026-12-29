package com.multiai.core.database.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Explicit Room migrations. Destructive migration fallback is strictly FORBIDDEN
 * in release builds to preserve user conversation threads, forks, pinned messages,
 * and manually configured voucher packages.
 */
object DatabaseMigrations {

    /**
     * Migrates schema v1 -> v2:
     * - Adds `parent_thread_id` and `forked_from_message_id` to `threads`
     * - Adds index `index_threads_parent_thread_id`
     * - Adds `is_pinned` and `fallback_model_badge` to `messages`
     * - Adds index `index_messages_is_pinned`
     */
    val MIGRATION_1_2: Migration = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE `threads` ADD COLUMN `parent_thread_id` TEXT DEFAULT NULL",
            )
            db.execSQL(
                "ALTER TABLE `threads` ADD COLUMN `forked_from_message_id` TEXT DEFAULT NULL",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_threads_parent_thread_id` ON `threads` (`parent_thread_id`)",
            )
            db.execSQL(
                "ALTER TABLE `messages` ADD COLUMN `is_pinned` INTEGER NOT NULL DEFAULT 0",
            )
            db.execSQL(
                "ALTER TABLE `messages` ADD COLUMN `fallback_model_badge` TEXT DEFAULT NULL",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_messages_is_pinned` ON `messages` (`is_pinned`)",
            )
        }
    }

    /**
     * Migrates schema v2 -> v3:
     * - Adds `voucher_packages` table matching `VoucherPackageEntity` verbatim.
     * - Adds composite index `index_voucher_packages_is_active_sort_order`.
     */
    val MIGRATION_2_3: Migration = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `voucher_packages` (
                    `id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `duration_days` INTEGER NOT NULL,
                    `price_idr` INTEGER NOT NULL,
                    `currency` TEXT NOT NULL DEFAULT 'IDR',
                    `quota_note` TEXT NOT NULL,
                    `is_active` INTEGER NOT NULL DEFAULT 1,
                    `sort_order` INTEGER NOT NULL DEFAULT 0,
                    `updated_at_utc_ms` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_voucher_packages_is_active_sort_order` ON `voucher_packages` (`is_active`, `sort_order`)",
            )
        }
    }

    /**
     * Migrates schema v3 -> v4:
     * - Adds Admin voucher history with only Android Keystore-encrypted voucher codes.
     */
    val MIGRATION_3_4: Migration = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `admin_voucher_history` (
                    `voucher_id` TEXT NOT NULL,
                    `username` TEXT NOT NULL,
                    `package_id` TEXT NOT NULL,
                    `package_name` TEXT NOT NULL,
                    `duration_days` INTEGER NOT NULL,
                    `voucher_hint` TEXT NOT NULL,
                    `encrypted_voucher_code` TEXT NOT NULL,
                    `created_at_utc_ms` INTEGER NOT NULL,
                    `expires_at_utc_ms` INTEGER NOT NULL,
                    PRIMARY KEY(`voucher_id`)
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_admin_voucher_history_created_at_utc_ms` ON `admin_voucher_history` (`created_at_utc_ms`)",
            )
        }
    }

    /**
     * Migrates schema v4 -> v5:
     * - Adds tenant ownership to locally persisted Admin voucher history.
     * - Existing history is assigned to the legacy seller_001 tenant for compatibility.
     */
    val MIGRATION_4_5: Migration = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE `admin_voucher_history` ADD COLUMN `tenant_id` TEXT NOT NULL DEFAULT 'seller_001'",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_admin_voucher_history_tenant_id_created_at_utc_ms` ON `admin_voucher_history` (`tenant_id`, `created_at_utc_ms`)",
            )
        }
    }

    /**
     * Migrates schema v5 -> v6:
     * - Rebuilds the local package catalog with tenant-local composite identity.
     * - Preserves every existing row under the legacy seller_001 tenant.
     */
    val MIGRATION_5_6: Migration = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `voucher_packages_tenant_scoped` (
                    `tenant_id` TEXT NOT NULL DEFAULT 'seller_001',
                    `id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `duration_days` INTEGER NOT NULL,
                    `price_idr` INTEGER NOT NULL,
                    `currency` TEXT NOT NULL DEFAULT 'IDR',
                    `quota_note` TEXT NOT NULL,
                    `is_active` INTEGER NOT NULL DEFAULT 1,
                    `sort_order` INTEGER NOT NULL DEFAULT 0,
                    `updated_at_utc_ms` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`tenant_id`, `id`)
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO `voucher_packages_tenant_scoped`
                    (`tenant_id`, `id`, `name`, `duration_days`, `price_idr`,
                     `currency`, `quota_note`, `is_active`, `sort_order`, `updated_at_utc_ms`)
                SELECT 'seller_001', `id`, `name`, `duration_days`, `price_idr`,
                       `currency`, `quota_note`, `is_active`, `sort_order`, `updated_at_utc_ms`
                FROM `voucher_packages`
                """.trimIndent(),
            )
            db.execSQL("DROP TABLE `voucher_packages`")
            db.execSQL("ALTER TABLE `voucher_packages_tenant_scoped` RENAME TO `voucher_packages`")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_voucher_packages_tenant_id_is_active_sort_order` ON `voucher_packages` (`tenant_id`, `is_active`, `sort_order`)",
            )
        }
    }

    val ALL: Array<Migration> = arrayOf(
        MIGRATION_1_2,
        MIGRATION_2_3,
        MIGRATION_3_4,
        MIGRATION_4_5,
        MIGRATION_5_6,
    )
}
