package com.multiai.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "threads",
    indices = [
        Index(value = ["updated_at"]),
        Index(value = ["parent_thread_id"]),
    ],
)
data class ThreadEntity(
    @PrimaryKey
    val id: String,
    val title: String,
    @ColumnInfo(name = "model_id")
    val modelId: String,
    val summary: String? = null,
    @ColumnInfo(name = "parent_thread_id")
    val parentThreadId: String? = null,
    @ColumnInfo(name = "forked_from_message_id")
    val forkedFromMessageId: String? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)
