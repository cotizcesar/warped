package com.warped.data.agentic

import com.warped.data.local.db.dao.UserMemoryDao
import com.warped.data.local.db.entity.UserMemoryEntity
import kotlinx.coroutines.flow.Flow
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local Room-backed persistent memory store for `memory_save` and `memory_search` tools.
 * User-controlled: every saved fact is visible and deletable from Settings.
 */
@Singleton
class UserMemoryRepository @Inject constructor(
    private val dao: UserMemoryDao,
) {
    fun observeAll(): Flow<List<UserMemoryEntity>> = dao.observeAll()

    suspend fun save(keyRaw: String, factRaw: String): String {
        val key = keyRaw.trim().lowercase(Locale.US).replace(Regex("[^a-z0-9_\\- ]"), "").take(64)
        val fact = factRaw.trim().take(500)
        if (key.isEmpty() || fact.isEmpty()) {
            return "Invalid memory entry: provide both a non-empty key and fact."
        }
        val existing = dao.findByKey(key)
        val entity = UserMemoryEntity(
            id = existing?.id ?: 0L,
            memoryKey = key,
            fact = fact,
            updatedAt = System.currentTimeMillis(),
        )
        dao.upsert(entity)
        return if (existing != null) {
            "Updated memory [$key]: $fact"
        } else {
            "Saved memory [$key]: $fact"
        }
    }

    suspend fun search(queryRaw: String): String {
        val all = dao.getAll()
        if (all.isEmpty()) return "No saved user memories yet."
        val query = queryRaw.trim().lowercase(Locale.US)
        if (query.isEmpty() || query == "*" || query == "all") {
            return formatList(all.take(15))
        }
        val terms = query.split(Regex("\\s+")).filter { it.length >= 2 }
        val scored = all.map { mem ->
            val hay = "${mem.memoryKey} ${mem.fact}".lowercase(Locale.US)
            val hits = if (terms.isEmpty()) {
                if (query in hay) 1 else 0
            } else {
                terms.count { it in hay }
            }
            mem to hits
        }.filter { it.second > 0 }
            .sortedByDescending { it.second }
            .map { it.first }
            .take(10)

        return if (scored.isEmpty()) {
            "No saved memories matched '$queryRaw'. Available keys: " +
                all.take(10).joinToString(", ") { it.memoryKey }
        } else {
            formatList(scored)
        }
    }

    suspend fun delete(id: Long) = dao.deleteById(id)

    suspend fun clearAll() = dao.deleteAll()

    private fun formatList(items: List<UserMemoryEntity>): String =
        items.joinToString("\n") { "- [${it.memoryKey}]: ${it.fact}" }
}
