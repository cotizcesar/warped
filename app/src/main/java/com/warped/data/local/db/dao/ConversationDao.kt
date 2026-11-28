package com.warped.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.warped.data.local.db.entity.ConversationEntity
import com.warped.data.local.db.entity.GroundedSourceEntity
import com.warped.data.local.db.entity.MessageEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations ORDER BY updated_at DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    /**
     * Drawer search: conversations whose title OR any message contains
     * [query] (case-insensitive LIKE; `\` escapes the wildcards).
     */
    @Query(
        "SELECT * FROM conversations WHERE title LIKE '%' || :query || '%' ESCAPE '\\' " +
            "OR id IN (SELECT conversation_id FROM messages WHERE content LIKE '%' || :query || '%' ESCAPE '\\') " +
            "ORDER BY updated_at DESC"
    )
    fun observeSearch(query: String): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun getById(id: Long): ConversationEntity?

    @Query("SELECT * FROM conversations ORDER BY updated_at DESC")
    suspend fun getAll(): List<ConversationEntity>

    // @Upsert, NOT @Insert(REPLACE): SQLite REPLACE deletes the old row
    // first, and the ON DELETE CASCADE foreign key on messages then wiped
    // every message of the conversation (e.g. on retitle).
    @Upsert
    suspend fun upsert(conversation: ConversationEntity): Long

    @Query("UPDATE conversations SET system_prompt = :prompt WHERE id = :id")
    suspend fun updateSystemPrompt(id: Long, prompt: String?)

    @Query("UPDATE conversations SET title = :title, updated_at = :timestamp WHERE id = :id")
    suspend fun updateTitle(id: Long, title: String, timestamp: Long)

    @Query("UPDATE conversations SET updated_at = :timestamp WHERE id = :id")
    suspend fun updateTimestamp(id: Long, timestamp: Long)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteById(id: Long)

    // Phase 53 (TOGGLE-01): tri-state override read/write. Room maps nullable
    // INTEGER to Boolean? natively (null/0/1); the migration test proves it.
    // WR-02: the override is a preference, not recency — never bump
    // updated_at here (observeAll orders by updated_at DESC; a toggle on an
    // old conversation must not teleport it to the top of the list).
    @Query("SELECT web_override FROM conversations WHERE id = :id")
    suspend fun getWebOverride(id: Long): Boolean?

    // 2026-10-04 title-heal: read the raw title without loading messages.
    @Query("SELECT title FROM conversations WHERE id = :id")
    suspend fun getTitle(id: Long): String?

    @Query("UPDATE conversations SET web_override = :override WHERE id = :id")
    suspend fun setWebOverride(id: Long, override: Boolean?)

    // 2026-10-04: first send claims a fresh (unbound) row for the chosen
    // model — no schema change, plain column update.
    @Query("UPDATE conversations SET provider_type = :providerType, model_id = :modelId, endpoint_id = :endpointId, updated_at = :timestamp WHERE id = :id")
    suspend fun updateBinding(id: Long, providerType: String, modelId: String?, endpointId: Long, timestamp: Long)

    /**
     * Newest UNBOUND (no model) conversation without messages — the "fresh
     * row" New Chat can reuse. The in-memory id is lost on process death
     * (common on 2 GB phones), which littered one empty row per restart.
     */
    @Query(
        "SELECT c.id FROM conversations c WHERE c.model_id IS NULL AND NOT EXISTS " +
            "(SELECT 1 FROM messages m WHERE m.conversation_id = c.id) ORDER BY c.updated_at DESC LIMIT 1"
    )
    suspend fun findEmptyUnboundId(): Long?

    @Query("DELETE FROM conversations")
    suspend fun deleteAll()

    // ---- Chat backup import (additive). Plain @Insert (ABORT): ids are
    // always 0 here so every row is new — an import can never overwrite.
    @Insert
    suspend fun insertImportedConversation(conversation: ConversationEntity): Long

    @Insert
    suspend fun insertImportedMessage(message: MessageEntity): Long

    @Insert
    suspend fun insertImportedSources(sources: List<GroundedSourceEntity>)

    /**
     * Inserts every conversation, message and source row in ONE transaction:
     * a failing restore leaves the database untouched. Source rows are keyed
     * on the freshly generated message row id. Returns the new conversation ids.
     */
    @Transaction
    suspend fun importConversations(items: List<ImportedConversationRows>): List<Long> =
        items.map { item ->
            val conversationId = insertImportedConversation(item.conversation.copy(id = 0))
            for ((message, sources) in item.messages) {
                val messageId = insertImportedMessage(message.copy(id = 0, conversationId = conversationId))
                if (sources.isNotEmpty()) {
                    insertImportedSources(sources.map { it.copy(id = 0, messageId = messageId) })
                }
            }
            conversationId
        }
}

/** Row bundle for [ConversationDao.importConversations]; ids are placeholders. */
data class ImportedConversationRows(
    val conversation: ConversationEntity,
    val messages: List<Pair<MessageEntity, List<GroundedSourceEntity>>>,
)
