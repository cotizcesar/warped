package com.warped.data.repository

import com.warped.data.local.db.dao.ConversationDao
import com.warped.data.local.db.dao.GroundedSourceDao
import com.warped.data.local.db.dao.ImportedConversationRows
import com.warped.data.local.db.dao.MessageDao
import com.warped.data.local.db.entity.ConversationEntity
import com.warped.data.local.db.entity.toDomain
import com.warped.data.local.db.entity.toEntity
import com.warped.data.local.db.entity.toRoleSafe
import com.warped.domain.model.ChatMessage
import com.warped.domain.model.Conversation
import com.warped.domain.model.ConversationTranscript
import com.warped.domain.model.GroundedSource
import com.warped.domain.model.ProviderType
import com.warped.domain.model.Role
import com.warped.domain.repository.ChatRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import timber.log.Timber
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ChatRepositoryImpl @Inject constructor(
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val groundedSourceDao: GroundedSourceDao,
) : ChatRepository {

    override fun observeConversations(): Flow<List<Conversation>> =
        conversationDao.observeAll().map { list -> list.map { it.toDomain() } }

    override fun searchConversations(query: String): Flow<List<Conversation>> {
        val escaped = query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return conversationDao.observeSearch(escaped).map { list -> list.map { it.toDomain() } }
    }

    override suspend fun loadConversation(conversationId: Long): Pair<Conversation, List<ChatMessage>>? {
        val conv = conversationDao.getById(conversationId) ?: return null
        val entities = messageDao.getByConversation(conversationId)
        val hasAssistant = entities.any { it.role.toRoleSafe() == Role.ASSISTANT }
        val sourcesByMsgId = if (hasAssistant) {
            groundedSourceDao.getByConversation(conversationId)
                .groupBy { it.messageId }
                .mapValues { (_, list) -> list.map { it.toDomain() } }
        } else {
            emptyMap()
        }
        val msgs = entities.map { entity ->
            val base = entity.toDomain()
            if (base.role != Role.ASSISTANT) {
                base
            } else {
                val details = sourcesByMsgId[entity.id].orEmpty()
                base.copy(
                    groundedSources = details.map { it.url },
                    groundedSourceDetails = details,
                )
            }
        }
        return conv.toDomain() to msgs
    }

    override suspend fun createConversation(title: String, providerType: ProviderType, modelId: String?, endpointId: Long): Long {
        val now = System.currentTimeMillis()
        val entity = ConversationEntity(
            title = title,
            createdAt = now,
            updatedAt = now,
            providerType = providerType.name,
            endpointId = endpointId,
            modelId = modelId,
            systemPrompt = null
        )
        return conversationDao.upsert(entity)
    }

    override suspend fun saveMessage(conversationId: Long, message: ChatMessage) {
        messageDao.insert(message.toEntity(conversationId))
        conversationDao.updateTimestamp(conversationId, System.currentTimeMillis())
    }

    override suspend fun updateConversationTitle(conversationId: Long, title: String) {
        // Column update only — never re-insert the row (cascade-delete hazard).
        conversationDao.updateTitle(conversationId, title, System.currentTimeMillis())
    }

    override suspend fun findReusableEmptyConversation(): Long? = conversationDao.findEmptyUnboundId()

    override suspend fun upsertAssistantDraft(conversationId: Long, rowId: Long?, content: String): Long {
        return if (rowId == null || rowId <= 0) {
            val id = messageDao.insert(
                ChatMessage(role = com.warped.domain.model.Role.ASSISTANT, content = content).toEntity(conversationId)
            )
            conversationDao.updateTimestamp(conversationId, System.currentTimeMillis())
            id
        } else {
            messageDao.updateContent(rowId, content)
            rowId
        }
    }

    override suspend fun finalizeAssistantDraft(
        conversationId: Long,
        rowId: Long,
        message: ChatMessage,
        sources: List<GroundedSource>,
    ) {
        val existing = messageDao.getById(rowId)
        val entity = message.toEntity(conversationId).copy(
            id = rowId,
            createdAt = existing?.createdAt ?: message.toEntity(conversationId).createdAt,
        )
        messageDao.update(entity)
        groundedSourceDao.deleteByMessage(rowId)
        if (sources.isNotEmpty()) {
            groundedSourceDao.insertAll(sources.mapIndexed { i, src -> src.toEntity(rowId, i) })
        }
        conversationDao.updateTimestamp(conversationId, System.currentTimeMillis())
    }

    override suspend fun deleteMessagesFrom(conversationId: Long, fromMillis: Long) {
        messageDao.deleteFrom(conversationId, fromMillis)
    }

    override suspend fun deleteAssistantDraft(rowId: Long) {
        messageDao.deleteById(rowId)
    }

    override suspend fun setSystemPrompt(conversationId: Long, prompt: String?) {
        conversationDao.updateSystemPrompt(conversationId, prompt?.trim()?.takeIf { it.isNotEmpty() })
    }

    override suspend fun getConversationTitle(conversationId: Long): String? {
        return try {
            conversationDao.getTitle(conversationId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    override suspend fun updateConversationBinding(
        conversationId: Long,
        providerType: ProviderType,
        modelId: String?,
        endpointId: Long,
    ) {
        conversationDao.updateBinding(
            id = conversationId,
            providerType = providerType.name,
            modelId = modelId,
            endpointId = endpointId,
            timestamp = System.currentTimeMillis(),
        )
    }

    override suspend fun deleteConversation(conversationId: Long) {
        conversationDao.deleteById(conversationId)
    }

    override suspend fun deleteAllConversations() {
        messageDao.deleteAll()
        conversationDao.deleteAll()
    }

    override suspend fun deleteMessage(messageId: Long) {
        messageDao.deleteById(messageId)
    }

    override suspend fun getMessageAudioPath(messageId: Long): String? =
        try {
            messageDao.getById(messageId)?.audioPath
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "ChatRepository: getMessageAudioPath(%d) failed", messageId)
            null
        }

    // Phase 53 (SRC-02/TOGGLE-01): row-id save plus override read/write.
    //
    // WARNING for Phase 54 retry: MessageDao.insert uses REPLACE — re-saving
    // an already-persisted assistant message CASCADE-wipes its source rows.
    // Retry must READ rows via getSourcesByMessage, never re-save the message.
    //
    // Source rows key on the MessageDao.insert Long return — never on
    // ChatMessage.id, which is a UUID string unrelated to the DB row id
    // (toEntity drops it). Rows insert strictly AFTER the assistant insert.
    // Source-insert failure is Timber-logged and rethrown so the ViewModel
    // hook can surface the UI-SPEC persistence-failure Snackbar; the send
    // itself continues (transcript already updated).
    override suspend fun saveMessageWithSources(
        conversationId: Long,
        message: ChatMessage,
        sources: List<GroundedSource>,
    ): Long {
        val rowId = messageDao.insert(message.toEntity(conversationId))
        if (sources.isNotEmpty()) {
            try {
                // WR-03: delete-then-insert per message — REPLACE is a no-op
                // on autoGenerate ids, so a re-save would otherwise stack
                // duplicate (message_id, source_index) rows.
                groundedSourceDao.deleteByMessage(rowId)
                groundedSourceDao.insertAll(
                    sources.mapIndexed { index, source -> source.toEntity(rowId, index) },
                )
            } catch (e: Exception) {
                Timber.e(e, "ChatRepository: failed to persist %d grounded sources for message %d", sources.size, rowId)
                throw e
            }
        }
        conversationDao.updateTimestamp(conversationId, System.currentTimeMillis())
        return rowId
    }

    override suspend fun getSourcesByMessage(messageId: Long): List<GroundedSource> =
        groundedSourceDao.getByMessage(messageId).map { it.toDomain() }

    // Phase 54 (RETRY-01): row-reuse write — delete-then-insert on the
    // EXISTING assistant row, never a re-save (MessageDao.insert REPLACE
    // would CASCADE-wipe source rows per the warning above). Null row id
    // (message deleted after the turn) is a silent no-op: no delete, no
    // insert, no timestamp touch — orphan rows are never created.
    override suspend fun replaceSources(
        conversationId: Long,
        assistantCreatedAt: Instant,
        sources: List<GroundedSource>,
    ) {
        val rowId = messageDao.findAssistantRowId(
            conversationId,
            assistantCreatedAt.toEpochMilli(),
        ) ?: return
        groundedSourceDao.deleteByMessage(rowId)
        if (sources.isNotEmpty()) {
            groundedSourceDao.insertAll(
                sources.mapIndexed { index, source -> source.toEntity(rowId, index) },
            )
        }
        conversationDao.updateTimestamp(conversationId, System.currentTimeMillis())
    }

    override suspend fun getWebOverride(conversationId: Long): Boolean? =
        conversationDao.getWebOverride(conversationId)

    override suspend fun setWebOverride(conversationId: Long, override: Boolean?) {
        conversationDao.setWebOverride(conversationId, override)
    }

    override suspend fun exportAllConversations(): List<ConversationTranscript> =
        conversationDao.getAll().mapNotNull { exportConversation(it.id) }

    // Additive restore in a single Room transaction (ConversationDao.importConversations):
    // new ids for every row, original created/updated timestamps preserved.
    override suspend fun importConversations(transcripts: List<ConversationTranscript>): Int {
        if (transcripts.isEmpty()) return 0
        val rows = transcripts.map { t ->
            ImportedConversationRows(
                conversation = t.conversation.copy(id = 0).toEntity(),
                messages = t.messages.map { m ->
                    m.toEntity(conversationId = 0) to
                        m.groundedSourceDetails.mapIndexed { index, src -> src.toEntity(messageId = 0, sourceIndex = index) }
                },
            )
        }
        return conversationDao.importConversations(rows).size
    }
}
