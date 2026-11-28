package com.warped.domain.rag

/** A chunk ready to store: [TextChunk] plus its BM25 terms. */
data class IndexedChunk(
    val ordinal: Int,
    val start: Int,
    val text: String,
    /** Space-joined and space-padded terms (" t1 t2 ") — see LibraryChunkEntity. */
    val paddedTerms: String,
    val termCount: Int,
)

/** Library RAG: text → indexed chunks, and query → search terms. Pure. */
object LibraryIndexing {

    /** Query terms are capped so the SQL prefilter stays small. */
    const val MAX_QUERY_TERMS = 12

    fun index(text: String): List<IndexedChunk> = TextChunker.chunk(text).map { c ->
        val terms = TextTokenizer.tokenize(c.text)
        IndexedChunk(c.ordinal, c.start, c.text, pad(terms), terms.size)
    }

    fun queryTerms(query: String): List<String> =
        TextTokenizer.tokenize(query).distinct().take(MAX_QUERY_TERMS)

    fun pad(terms: List<String>): String = if (terms.isEmpty()) " " else terms.joinToString(" ", " ", " ")

    fun unpad(padded: String): List<String> = padded.split(' ').filter { it.isNotEmpty() }

    /**
     * Keyset-paged prefilter: rows after [afterId] containing ANY of [terms]
     * as a whole padded token. Tokens are letters/digits only (tokenizer
     * guarantee), so no LIKE wildcard escaping is needed; values are still
     * bound as arguments, never concatenated.
     */
    fun scanSql(terms: List<String>, afterId: Long, limit: Int): Pair<String, Array<Any>> {
        require(terms.isNotEmpty())
        val likes = terms.joinToString(" OR ") { "terms LIKE ?" }
        val sql = "SELECT id, terms FROM library_chunks WHERE id > ? AND ($likes) ORDER BY id ASC LIMIT ?"
        val args = buildList<Any> {
            add(afterId)
            terms.forEach { add("% $it %") }
            add(limit)
        }.toTypedArray()
        return sql to args
    }
}
