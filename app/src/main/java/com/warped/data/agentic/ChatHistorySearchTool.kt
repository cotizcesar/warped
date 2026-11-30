package com.warped.data.agentic

import com.warped.data.local.db.dao.ConversationDao
import com.warped.data.local.db.dao.MessageDao
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 100% offline search over Warped's own local Room conversation history (`search_chat_history`).
 */
@Singleton
class ChatHistorySearchTool @Inject constructor(
    private val messageDao: MessageDao,
    private val conversationDao: ConversationDao,
) {
    private val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)

    suspend fun search(queryRaw: String): String {
        val clean = queryRaw.trim()
        if (clean.isEmpty()) return "Provide a keyword or phrase to search chat history."
        val escaped = clean
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
        val matches = messageDao.searchByContent("%$escaped%", limit = 12)
        if (matches.isEmpty()) {
            return "No past chat messages matched '$clean'."
        }
        val titleCache = mutableMapOf<Long, String>()
        val lines = matches.take(8).mapIndexed { idx, msg ->
            val title = titleCache.getOrPut(msg.conversationId) {
                conversationDao.getById(msg.conversationId)?.title ?: "Chat #${msg.conversationId}"
            }
            val date = Instant.ofEpochMilli(msg.createdAt)
                .atZone(ZoneId.systemDefault())
                .format(dateFmt)
            val snippet = msg.content.trim().replace(Regex("\\s+"), " ").take(240)
            "${idx + 1}. [$date · $title] (${msg.role}): $snippet"
        }
        return "Matching past chat messages:\n" + lines.joinToString("\n")
    }
}
