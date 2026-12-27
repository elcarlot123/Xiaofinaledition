package com.multiai.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "prompt_presets")
data class PromptPresetEntity(
    @PrimaryKey
    val id: String,
    val title: String,
    val category: String,
    val prompt: String,
    @ColumnInfo(name = "is_compact_recommended", defaultValue = "0")
    val isCompactRecommended: Boolean = false,
)
