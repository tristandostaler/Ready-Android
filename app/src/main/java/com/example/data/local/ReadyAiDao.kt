package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.model.AiChatEntity
import com.example.data.model.AiMessageEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ReadyAiDao {
    @Query("SELECT * FROM ai_chats ORDER BY updatedAtMillis DESC LIMIT 50")
    fun observeChats(): Flow<List<AiChatEntity>>

    @Query("SELECT * FROM ai_chats ORDER BY updatedAtMillis ASC")
    suspend fun getAllChats(): List<AiChatEntity>

    @Query("SELECT * FROM ai_chats WHERE id = :chatId LIMIT 1")
    suspend fun getChat(chatId: Long): AiChatEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChat(chat: AiChatEntity): Long

    @Query("UPDATE ai_chats SET title = :title, updatedAtMillis = :updatedAt WHERE id = :chatId")
    suspend fun updateChatMeta(chatId: Long, title: String, updatedAt: Long)

    @Query("UPDATE ai_chats SET hubChatId = :hubChatId, updatedAtMillis = :updatedAt WHERE id = :chatId")
    suspend fun updateHubChatId(chatId: Long, hubChatId: Long?, updatedAt: Long)

    @Query("UPDATE ai_chats SET hubChatId = NULL WHERE hubChatId IS NOT NULL")
    suspend fun forgetHubChats()

    @Query("DELETE FROM ai_chats WHERE id = :chatId")
    suspend fun deleteChat(chatId: Long)

    @Query("SELECT * FROM ai_messages WHERE chatId = :chatId ORDER BY createdAtMillis ASC, id ASC")
    fun observeMessages(chatId: Long): Flow<List<AiMessageEntity>>

    @Query("SELECT * FROM ai_messages WHERE chatId = :chatId ORDER BY createdAtMillis ASC, id ASC")
    suspend fun getMessagesOnce(chatId: Long): List<AiMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: AiMessageEntity): Long

    /** Removes a message and everything after it, in the order [getMessagesOnce] lists them. */
    @Query("DELETE FROM ai_messages WHERE chatId = :chatId AND (createdAtMillis > :createdAt OR (createdAtMillis = :createdAt AND id >= :messageId))")
    suspend fun deleteMessagesFrom(chatId: Long, messageId: Long, createdAt: Long)

    @Query("DELETE FROM ai_messages WHERE chatId = :chatId")
    suspend fun deleteMessagesForChat(chatId: Long)
}
