package com.warped.data.local.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.warped.domain.rag.LibraryDocument

/**
 * Library RAG (v19): one imported document. Only extracted, sanitized text is
 * kept (as chunks, inside the SQLCipher DB) — never a copy of the file.
 */
@Entity(tableName = "library_documents")
data class LibraryDocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "source_uri") val sourceUri: String? = null,
    @ColumnInfo(name = "mime_type") val mimeType: String? = null,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    @ColumnInfo(name = "char_count") val charCount: Int,
    @ColumnInfo(name = "chunk_count") val chunkCount: Int,
    @ColumnInfo(name = "truncated") val truncated: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * Library RAG (v19): one chunk. [text] is the exact source substring starting
 * at [startOffset] (overlap included) so the document can be rebuilt from its
 * chunks; [terms] is the pre-tokenized BM25 form (`TextTokenizer` output,
 * space-joined AND space-padded: " t1 t2 ") so search never re-tokenizes
 * the corpus and SQL can prefilter with `LIKE '% term %'`.
 */
@Entity(
    tableName = "library_chunks",
    foreignKeys = [
        ForeignKey(
            entity = LibraryDocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["document_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["document_id"])],
)
data class LibraryChunkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "document_id") val documentId: Long,
    @ColumnInfo(name = "ordinal") val ordinal: Int,
    @ColumnInfo(name = "start_offset") val startOffset: Int,
    @ColumnInfo(name = "text") val text: String,
    @ColumnInfo(name = "terms") val terms: String,
    @ColumnInfo(name = "term_count") val termCount: Int,
)

/** Projection for the BM25 scan: no chunk text, just the indexed terms. */
data class LibraryChunkTerms(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "terms") val terms: String,
)

/** Corpus-wide BM25 statistics. */
data class LibraryCorpusStats(
    @ColumnInfo(name = "chunkCount") val chunkCount: Int,
    @ColumnInfo(name = "totalTerms") val totalTerms: Long,
)

/** Projection for hydrating hits. */
data class LibraryChunkHit(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "document_id") val documentId: Long,
    @ColumnInfo(name = "ordinal") val ordinal: Int,
    @ColumnInfo(name = "text") val text: String,
    @ColumnInfo(name = "name") val documentName: String,
)

fun LibraryDocumentEntity.toDomain(): LibraryDocument = LibraryDocument(
    id = id,
    name = name,
    sizeBytes = sizeBytes,
    charCount = charCount,
    chunkCount = chunkCount,
    createdAt = createdAt,
    updatedAt = updatedAt,
    truncated = truncated,
    sourceUri = sourceUri,
)
