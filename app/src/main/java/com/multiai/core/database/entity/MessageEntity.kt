package com.multiai.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ThreadEntity::class,
            parentColumns = ["id"],
            childColumns = ["thread_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["thread_id", "created_at"]),
        Index(value = ["is_pinned"]),
    ],
)
data class MessageEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "thread_id")
    val threadId: String,
    val role: String,
    val content: String,
    @ColumnInfo(name = "model_id")
    val modelId: String? = null,
    @ColumnInfo(name = "is_pinned", defaultValue = "0")
    val isPinned: Boolean = false,
    @ColumnInfo(name = "fallback_model_badge")
    val fallbackModelBadge: String? = null,
    @ColumnInfo(name = "is_error", defaultValue = "0")
    val isError: Boolean = false,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
)
