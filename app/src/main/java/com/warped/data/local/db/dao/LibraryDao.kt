package com.warped.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Update
import androidx.sqlite.db.SupportSQLiteQuery
import com.warped.data.local.db.entity.LibraryChunkEntity
import com.warped.data.local.db.entity.LibraryChunkHit
import com.warped.data.local.db.entity.LibraryChunkTerms
import com.warped.data.local.db.entity.LibraryCorpusStats
import com.warped.data.local.db.entity.LibraryDocumentEntity
import kotlinx.coroutines.flow.Flow

/** Library RAG: documents + chunks. All I/O goes through LibraryRepository. */
@Dao
interface LibraryDao {

    @Query("SELECT * FROM library_documents ORDER BY updated_at DESC, id DESC")
    fun observeDocuments(): Flow<List<LibraryDocumentEntity>>

    @Query("SELECT * FROM library_documents WHERE id = :id")
    suspend fun getDocument(id: Long): LibraryDocumentEntity?

    @Query("SELECT COUNT(*) FROM library_documents WHERE source_uri = :sourceUri")
    suspend fun countBySourceUri(sourceUri: String): Int

    @Insert
    suspend fun insertDocument(document: LibraryDocumentEntity): Long

    @Update
    suspend fun updateDocument(document: LibraryDocumentEntity)

    @Insert
    suspend fun insertChunks(chunks: List<LibraryChunkEntity>)

    @Query("DELETE FROM library_chunks WHERE document_id = :documentId")
    suspend fun deleteChunks(documentId: Long)

    @Query("DELETE FROM library_documents WHERE id = :id")
    suspend fun deleteDocumentRow(id: Long)

    /** Explicit chunk delete too — never relies on FK enforcement being on. */
    @Transaction
    suspend fun deleteDocument(id: Long) {
        deleteChunks(id)
        deleteDocumentRow(id)
    }

    /** Insert a document with its chunks atomically; returns the new id. */
    @Transaction
    suspend fun insertDocumentWithChunks(document: LibraryDocumentEntity, chunks: List<LibraryChunkEntity>): Long {
        val id = insertDocument(document)
        insertChunks(chunks.map { it.copy(documentId = id) })
        return id
    }

    /** Swap a document's chunks atomically (re-index). */
    @Transaction
    suspend fun replaceChunks(document: LibraryDocumentEntity, chunks: List<LibraryChunkEntity>) {
        deleteChunks(document.id)
        insertChunks(chunks.map { it.copy(documentId = document.id) })
        updateDocument(document)
    }

    @Query("SELECT * FROM library_chunks WHERE document_id = :documentId ORDER BY ordinal ASC")
    suspend fun getChunks(documentId: Long): List<LibraryChunkEntity>

    /** Corpus-wide N and total term count for BM25 (N, avgdl). */
    @Query("SELECT COUNT(*) AS chunkCount, COALESCE(SUM(term_count), 0) AS totalTerms FROM library_chunks")
    suspend fun corpusStats(): LibraryCorpusStats

    /**
     * Keyset-paged prefiltered BM25 scan (terms only — bounded memory per
     * page). Built by the repository: `WHERE id > ? AND (terms LIKE '% t %'
     * OR …) ORDER BY id LIMIT ?` — SQLite does the substring filter natively.
     */
    @RawQuery
    suspend fun scanMatching(query: SupportSQLiteQuery): List<LibraryChunkTerms>

    @Query(
        "SELECT c.id, c.document_id, c.ordinal, c.text, d.name FROM library_chunks c " +
            "JOIN library_documents d ON d.id = c.document_id WHERE c.id IN (:ids)",
    )
    suspend fun hits(ids: List<Long>): List<LibraryChunkHit>
}
