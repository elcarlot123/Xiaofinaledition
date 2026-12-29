package com.multiai.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.multiai.core.database.dao.AdminVoucherHistoryDao
import com.multiai.core.database.dao.ChatDao
import com.multiai.core.database.dao.VoucherPackageDao
import com.multiai.core.database.entity.AdminVoucherHistoryEntity
import com.multiai.core.database.entity.MessageEntity
import com.multiai.core.database.entity.PromptPresetEntity
import com.multiai.core.database.entity.ThreadEntity
import com.multiai.core.database.entity.VoucherPackageEntity
import com.multiai.core.database.migration.DatabaseMigrations

@Database(
    entities = [
        ThreadEntity::class,
        MessageEntity::class,
        PromptPresetEntity::class,
        VoucherPackageEntity::class,
        AdminVoucherHistoryEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
abstract class MultiAiDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
    abstract fun voucherPackageDao(): VoucherPackageDao
    abstract fun adminVoucherHistoryDao(): AdminVoucherHistoryDao

    companion object {
        const val DB_NAME = "xiao_api_pro.db"

        fun create(context: Context): MultiAiDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                MultiAiDatabase::class.java,
                DB_NAME,
            )
                .addMigrations(*DatabaseMigrations.ALL)
                .build()
        }
    }
}
