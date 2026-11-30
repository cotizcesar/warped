package com.warped.data.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.net.toUri
import androidx.sqlite.db.SimpleSQLiteQuery
import com.warped.data.grounding.DocumentPrompt
import com.warped.data.grounding.DocumentReader
import com.warped.data.local.db.dao.LibraryDao
import com.warped.data.local.db.entity.LibraryChunkEntity
import com.warped.data.local.db.entity.LibraryDocumentEntity
import com.warped.data.local.db.entity.toDomain
import com.warped.domain.rag.Bm25Ranker
import com.warped.domain.rag.IndexedChunk
import com.warped.domain.rag.LibraryDocument
import com.warped.domain.rag.LibraryImportResult
import com.warped.domain.rag.LibraryIndexing
import com.warped.domain.rag.RetrievedChunk
import com.warped.domain.rag.TextChunk
import com.warped.domain.rag.TextChunker
import com.warped.domain.repository.LibraryRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Library RAG repository: SAF import (same text gate + sanitizer as the chat
 * document attachment), chunking/indexing into Room (SQLCipher), and BM25
 * search with an SQL prefilter + keyset paging so memory stays bounded on
 * 2 GB phones. All work runs off the main thread.
 */
@Singleton
class LibraryRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: LibraryDao,
) : LibraryRepository {

    override fun observeDocuments(): Flow<List<LibraryDocument>> =
        dao.observeDocuments().map { rows -> rows.map { it.toDomain() } }

    override suspend fun importDocument(uri: String): LibraryImportResult = withContext(Dispatchers.IO) {
        val parsed = uri.toUri()
        when (val read = read(parsed)) {
            is Read.Ok -> {
                val chunks = LibraryIndexing.index(read.text)
                if (chunks.isEmpty()) return@withContext LibraryImportResult.Failed(read.name)
                val now = System.currentTimeMillis()
                val doc = LibraryDocumentEntity(
                    name = read.name,
                    sourceUri = uri,
                    mimeType = read.mime,
                    sizeBytes = read.sizeBytes,
                    charCount = read.text.length,
                    chunkCount = chunks.size,
                    truncated = read.truncated,
                    createdAt = now,
                    updatedAt = now,
                )
                val id = dao.insertDocumentWithChunks(doc, chunks.map { it.toEntity() })
                persistGrant(parsed)
                LibraryImportResult.Ok(doc.copy(id = id).toDomain())
            }
            is Read.Unsupported -> LibraryImportResult.Unsupported(read.name)
            is Read.Failed -> LibraryImportResult.Failed(read.name)
        }
    }

    override suspend fun reindex(documentId: Long): LibraryImportResult = withContext(Dispatchers.IO) {
        val doc = dao.getDocument(documentId) ?: return@withContext LibraryImportResult.Failed("")
        // Fresh source first (picks up edits to the file); otherwise rebuild
        // from the stored chunks (exact substrings → lossless).
        val fresh = doc.sourceUri?.let { read(it.toUri()) as? Read.Ok }
        val text = fresh?.text ?: TextChunker.reconstruct(
            dao.getChunks(documentId).map { TextChunk(it.ordinal, it.startOffset, it.text) },
        )
        val chunks = LibraryIndexing.index(text)
        if (chunks.isEmpty()) return@withContext LibraryImportResult.Failed(doc.name)
        val updated = doc.copy(
            sizeBytes = fresh?.sizeBytes ?: doc.sizeBytes,
            charCount = text.length,
            chunkCount = chunks.size,
            truncated = fresh?.truncated ?: doc.truncated,
            updatedAt = System.currentTimeMillis(),
        )
        dao.replaceChunks(updated, chunks.map { it.toEntity() })
        LibraryImportResult.Ok(updated.toDomain())
    }

    override suspend fun delete(documentId: Long) = withContext(Dispatchers.IO) {
        val doc = dao.getDocument(documentId)
        dao.deleteDocument(documentId)
        val uri = doc?.sourceUri
        if (uri != null && dao.countBySourceUri(uri) == 0) {
            releaseGrant(uri.toUri())
        }
        Unit
    }

    override suspend fun search(query: String, topK: Int): List<RetrievedChunk> = withContext(Dispatchers.IO) {
        val terms = LibraryIndexing.queryTerms(query)
        if (terms.isEmpty() || topK <= 0) return@withContext emptyList()
        val stats = dao.corpusStats()
        if (stats.chunkCount == 0) return@withContext emptyList()
        val ranker = Bm25Ranker(terms, corpusSize = stats.chunkCount, corpusTotalTerms = stats.totalTerms)
        var afterId = 0L
        while (true) {
            val (sql, args) = LibraryIndexing.scanSql(terms, afterId, PAGE_SIZE)
            val page = dao.scanMatching(SimpleSQLiteQuery(sql, args))
            for (row in page) ranker.add(row.id, LibraryIndexing.unpad(row.terms))
            if (page.size < PAGE_SIZE) break
            afterId = page.last().id
        }
        val top = ranker.top(topK)
        if (top.isEmpty()) return@withContext emptyList()
        val hits = dao.hits(top.map { it.chunkId }).associateBy { it.id }
        top.mapNotNull { scored ->
            hits[scored.chunkId]?.let {
                RetrievedChunk(it.id, it.documentId, it.documentName, it.ordinal, it.text, scored.score)
            }
        }
    }

    // -- SAF read -----------------------------------------------------------

    private sealed interface Read {
        data class Ok(
            val name: String,
            val mime: String?,
            val sizeBytes: Long,
            val text: String,
            val truncated: Boolean,
        ) : Read

        data class Unsupported(val name: String) : Read
        data class Failed(val name: String) : Read
    }

    /** Bounded, total read (never throws); same gate + sanitizer as chat attachments. */
    private fun read(uri: Uri): Read {
        var name = "document.txt"
        var sizeBytes = -1L
        var mime: String? = null
        try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIdx != -1) cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                    if (sizeIdx != -1 && !cursor.isNull(sizeIdx)) sizeBytes = cursor.getLong(sizeIdx)
                }
            }
            mime = context.contentResolver.getType(uri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Library: metadata query failed")
        }
        name = DocumentPrompt.sanitizeFilename(name)
        if (!DocumentReader.gate(mime, name)) return Read.Unsupported(name)
        return try {
            val sb = StringBuilder(4096)
            val chunk = CharArray(16 * 1024)
            var total = 0
            var truncated = false
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                while (true) {
                    val n = reader.read(chunk, 0, chunk.size)
                    if (n == -1) break
                    val remaining = MAX_IMPORT_CHARS - total
                    if (remaining <= 0) {
                        truncated = true
                        break
                    }
                    val toCopy = minOf(n, remaining)
                    sb.append(chunk, 0, toCopy)
                    total += toCopy
                    if (n > remaining) {
                        truncated = true
                        break
                    }
                }
            } ?: return Read.Failed(name)
            val text = DocumentPrompt.sanitize(sb.toString().replace("\r\n", "\n").replace('\r', '\n'))
            if (text.isBlank()) return Read.Failed(name)
            if (sizeBytes < 0) sizeBytes = total.toLong()
            Read.Ok(name, mime, sizeBytes, text, truncated)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Library: document read failed")
            Read.Failed(name)
        }
    }

    /** Keep read access across restarts so re-index can re-read the file (best-effort). */
    private fun persistGrant(uri: Uri) {
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            Timber.d(e, "Library: provider does not offer persistable grants")
        }
    }

    private fun releaseGrant(uri: Uri) {
        try {
            context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            Timber.d(e, "Library: no persisted grant to release")
        }
    }

    private fun IndexedChunk.toEntity() = LibraryChunkEntity(
        documentId = 0,
        ordinal = ordinal,
        startOffset = start,
        text = text,
        terms = paddedTerms,
        termCount = termCount,
    )

    private companion object {
        /** ~400 KB of text ≈ 600 chunks; caps heap use on 2 GB phones. */
        const val MAX_IMPORT_CHARS = 400_000
        const val PAGE_SIZE = 500
    }
}
