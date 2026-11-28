package com.warped.domain.repository

import com.warped.domain.model.ChatMessage
import com.warped.domain.model.Conversation
import com.warped.domain.model.ConversationTranscript
import com.warped.domain.model.GroundedSource
import com.warped.domain.model.ProviderType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.Instant

interface ChatRepository {
    fun observeConversations(): Flow<List<Conversation>>

    /** Conversations whose title or messages contain [query]. Default: title-only filter (fakes). */
    fun searchConversations(query: String): Flow<List<Conversation>> =
        observeConversations().map { list -> list.filter { it.title.contains(query, ignoreCase = true) } }
    suspend fun loadConversation(conversationId: Long): Pair<Conversation, List<ChatMessage>>?
    suspend fun createConversation(title: String, providerType: ProviderType, modelId: String?, endpointId: Long): Long
    suspend fun saveMessage(conversationId: Long, message: ChatMessage)
    suspend fun updateConversationTitle(conversationId: Long, title: String)
    /** 2026-10-04 title-heal: raw title read (no message load). */
    suspend fun getConversationTitle(conversationId: Long): String?

    /**
     * Streaming persistence: insert (rowId == null) or update the text of the
     * in-progress assistant row, so an answer survives process death.
     * Returns the row id (or -1 when unsupported, e.g. test fakes).
     */
    suspend fun upsertAssistantDraft(conversationId: Long, rowId: Long?, content: String): Long = -1L

    /** Completes a draft row with the final message (and its sources). */
    suspend fun finalizeAssistantDraft(
        conversationId: Long,
        rowId: Long,
        message: ChatMessage,
        sources: List<GroundedSource>,
    ) = Unit

    /** Deletes every message of [conversationId] created at/after [fromMillis]. */
    suspend fun deleteMessagesFrom(conversationId: Long, fromMillis: Long) = Unit

    /** Removes a draft row (turn ended in error). */
    suspend fun deleteAssistantDraft(rowId: Long) = Unit

    /** Per-chat system prompt (null/blank = none). Defaults keep fakes compiling. */
    suspend fun setSystemPrompt(conversationId: Long, prompt: String?) = Unit

    /** Id of an existing empty, model-less conversation to reuse for New Chat (null if none). */
    suspend fun findReusableEmptyConversation(): Long? = null
    /**
     * 2026-10-04: bind a fresh (model-less) row to the model chosen on
     * the first send. Never changes anything else.
     */
    suspend fun updateConversationBinding(
        conversationId: Long,
        providerType: ProviderType,
        modelId: String?,
        endpointId: Long,
    )
    suspend fun deleteConversation(conversationId: Long)
    suspend fun deleteAllConversations()
    suspend fun deleteMessage(messageId: Long)
    /**
     * Phase 68 (VMSG-06, WR-05): source-of-truth audio path for one row.
     * Delete cleanup resolves here first so unloaded-row deletes still
     * remove their clips; null when the row is gone or carries no audio.
     */
    suspend fun getMessageAudioPath(messageId: Long): String?
    // Phase 53 (SRC-01/TOGGLE-01): source + override contracts. Implementation in 53-02.
    /** Inserts the message plus its source rows; returns the assistant row id. */
    suspend fun saveMessageWithSources(
        conversationId: Long,
        message: ChatMessage,
        sources: List<GroundedSource>,
    ): Long
    /** Source rows for one assistant message, in source_index order. */
    suspend fun getSourcesByMessage(messageId: Long): List<GroundedSource>
    /** Tri-state override: null = inherit global default-ON. */
    suspend fun getWebOverride(conversationId: Long): Boolean?
    suspend fun setWebOverride(conversationId: Long, override: Boolean?)
    /**
     * Phase 54 (RETRY-01): row-reuse write for offline retry. Resolves the
     * assistant row by (conversationId, assistantCreatedAt), then
     * delete-then-inserts the source rows keyed by that row id. NEVER
     * re-saves the message — MessageDao.insert uses REPLACE and would
     * CASCADE-wipe the rows just written. Null row id (message deleted) is
     * a silent no-op that never inserts orphan rows. No schema change.
     */
    suspend fun replaceSources(
        conversationId: Long,
        assistantCreatedAt: Instant,
        sources: List<GroundedSource>,
    )

    /**
     * Chat export: one conversation with its messages (sources hydrated),
     * or null when it no longer exists. Default delegates to [loadConversation].
     */
    suspend fun exportConversation(conversationId: Long): ConversationTranscript? =
        loadConversation(conversationId)?.let { (conv, msgs) -> ConversationTranscript(conv, msgs) }

    /** Chat backup: every conversation, most recently updated first. */
    suspend fun exportAllConversations(): List<ConversationTranscript> =
        observeConversations().first().mapNotNull { exportConversation(it.id) }

    /**
     * Additive restore: inserts each transcript as a NEW conversation (ids in
     * the input are ignored, existing chats are never touched). Returns the
     * number of conversations imported. The default is a non-transactional
     * fallback for fakes; ChatRepositoryImpl runs one Room transaction.
     */
    suspend fun importConversations(transcripts: List<ConversationTranscript>): Int {
        for (t in transcripts) {
            val c = t.conversation
            val id = createConversation(c.title, c.providerType, c.modelId, c.endpointId)
            setSystemPrompt(id, c.systemPrompt)
            if (c.webOverride != null) setWebOverride(id, c.webOverride)
            for (m in t.messages) saveMessageWithSources(id, m, m.groundedSourceDetails)
        }
        return transcripts.size
    }
}
