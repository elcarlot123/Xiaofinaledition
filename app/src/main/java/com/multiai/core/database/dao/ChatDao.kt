package com.multiai.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.multiai.core.database.entity.MessageEntity
import com.multiai.core.database.entity.PromptPresetEntity
import com.multiai.core.database.entity.ThreadEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {

    @Query("SELECT * FROM threads ORDER BY updated_at DESC")
    fun observeThreads(): Flow<List<ThreadEntity>>

    @Query(
        """
        SELECT DISTINCT t.* FROM threads t
        LEFT JOIN messages m ON m.thread_id = t.id
        WHERE t.title LIKE '%' || :query || '%'
           OR m.content LIKE '%' || :query || '%'
        ORDER BY t.updated_at DESC
        """,
    )
    fun searchThreads(query: String): Flow<List<ThreadEntity>>

    @Query("SELECT * FROM threads WHERE id = :threadId LIMIT 1")
    suspend fun getThreadById(threadId: String): ThreadEntity?

    @Query("SELECT * FROM messages WHERE thread_id = :threadId ORDER BY created_at ASC")
    fun observeMessages(threadId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE thread_id = :threadId ORDER BY created_at ASC")
    suspend fun getMessagesSnapshot(threadId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE thread_id = :threadId AND is_pinned = 1 ORDER BY created_at ASC")
    fun observePinnedMessages(threadId: String): Flow<List<MessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertThread(thread: ThreadEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessage(message: MessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessages(messages: List<MessageEntity>)

    @Query("UPDATE messages SET is_pinned = :pinned WHERE id = :messageId")
    suspend fun setMessagePinned(messageId: String, pinned: Boolean)

    @Query("UPDATE threads SET title = :title, updated_at = :updatedAt WHERE id = :threadId")
    suspend fun updateThreadTitle(threadId: String, title: String, updatedAt: Long)

    @Query("UPDATE threads SET summary = :summary, updated_at = :updatedAt WHERE id = :threadId")
    suspend fun updateThreadSummary(threadId: String, summary: String, updatedAt: Long)

    @Query("UPDATE threads SET model_id = :modelId, updated_at = :updatedAt WHERE id = :threadId")
    suspend fun updateThreadModel(threadId: String, modelId: String, updatedAt: Long)

    @Query("DELETE FROM threads WHERE id = :threadId")
    suspend fun deleteThread(threadId: String)

    @Query("SELECT * FROM prompt_presets ORDER BY category ASC, title ASC")
    fun observePresets(): Flow<List<PromptPresetEntity>>

    @Query("SELECT COUNT(*) FROM prompt_presets")
    suspend fun countPresets(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPresets(presets: List<PromptPresetEntity>)

    @Transaction
    suspend fun insertForkedThread(
        newThread: ThreadEntity,
        copiedMessages: List<MessageEntity>,
    ) {
        upsertThread(newThread)
        upsertMessages(copiedMessages)
    }
}
