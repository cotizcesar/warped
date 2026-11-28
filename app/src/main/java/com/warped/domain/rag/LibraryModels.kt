package com.warped.domain.rag

/** A document imported into the local Library (text only; the file itself is not kept). */
data class LibraryDocument(
    val id: Long,
    val name: String,
    val sizeBytes: Long,
    val charCount: Int,
    val chunkCount: Int,
    val createdAt: Long,
    val updatedAt: Long,
    /** True when the source exceeded the import cap and only its head was indexed. */
    val truncated: Boolean,
    /** SAF uri (persisted read grant when the provider allows it) used by re-index. */
    val sourceUri: String?,
)

/** A BM25 hit hydrated with its text and document name. */
data class RetrievedChunk(
    val chunkId: Long,
    val documentId: Long,
    val documentName: String,
    /** 0-based chunk position inside the document (shown 1-based). */
    val ordinal: Int,
    val text: String,
    val score: Double,
)

/** Outcome of importing / re-indexing one document. */
sealed interface LibraryImportResult {
    data class Ok(val document: LibraryDocument) : LibraryImportResult

    /** Not a plain-text file (same gate as the chat document attachment). */
    data class Unsupported(val name: String) : LibraryImportResult

    /** Unreadable, empty, or the source is gone (re-index). */
    data class Failed(val name: String) : LibraryImportResult
}

/**
 * Optional hook for a future embedding model: re-orders (or filters) the BM25
 * candidates before budget fitting. The shipped binding is [NONE] so the
 * Library stays lexical-only and light enough for 2 GB phones.
 */
fun interface ChunkReranker {
    suspend fun rerank(query: String, candidates: List<RetrievedChunk>): List<RetrievedChunk>

    companion object {
        val NONE = ChunkReranker { _, candidates -> candidates }
    }
}
