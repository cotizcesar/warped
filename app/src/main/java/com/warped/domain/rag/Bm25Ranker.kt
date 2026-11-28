package com.warped.domain.rag

import kotlin.math.ln

/** A ranked chunk id with its BM25 score (higher is better). */
data class ScoredChunk(val chunkId: Long, val score: Double)

/**
 * Library RAG: streaming Okapi BM25 (Lucene-style non-negative IDF).
 *
 * Built for 2 GB phones: chunks are fed one at a time via [add] (the
 * repository pages rows out of Room), and only the query-term frequencies of
 * MATCHING chunks are retained — memory is O(matches), not O(corpus). When
 * the caller pre-filters to matching chunks only (SQL prefilter), it passes
 * the true corpus size / total term count as [corpusSize] /
 * [corpusTotalTerms] so N and avgdl stay corpus-wide. [top] then scores.
 *
 * Terms must come from [TextTokenizer.tokenize] on both sides. Pure Kotlin.
 */
class Bm25Ranker(
    queryTerms: Collection<String>,
    private val corpusSize: Int? = null,
    private val corpusTotalTerms: Long? = null,
    private val k1: Double = 1.2,
    private val b: Double = 0.75,
) {
    private val query: Set<String> = queryTerms.toSet()
    private var docCount = 0
    private var totalLength = 0L
    private val docFreq = HashMap<String, Int>()
    private class Match(val id: Long, val length: Int, val tf: Map<String, Int>)
    private val matches = ArrayList<Match>()

    val isEmptyQuery: Boolean get() = query.isEmpty()

    /** Feeds one corpus chunk ([terms] = its tokenized text). */
    fun add(chunkId: Long, terms: List<String>) {
        docCount++
        totalLength += terms.size
        if (query.isEmpty()) return
        var tf: HashMap<String, Int>? = null
        for (t in terms) {
            if (t in query) {
                val m = tf ?: HashMap<String, Int>().also { tf = it }
                m[t] = (m[t] ?: 0) + 1
            }
        }
        val found = tf ?: return
        for (t in found.keys) docFreq[t] = (docFreq[t] ?: 0) + 1
        matches += Match(chunkId, terms.size, found)
    }

    /** Top [k] chunks by score, ties broken by lower id (stable, deterministic). */
    fun top(k: Int): List<ScoredChunk> {
        if (matches.isEmpty() || k <= 0) return emptyList()
        val n = maxOf(corpusSize ?: docCount, matches.size)
        val total = corpusTotalTerms ?: totalLength
        val avgdl = (total.toDouble() / n).coerceAtLeast(1.0)
        val idf = docFreq.mapValues { (_, df) -> ln(1.0 + (n - df + 0.5) / (df + 0.5)) }
        return matches.asSequence()
            .map { m ->
                var s = 0.0
                for ((t, f) in m.tf) {
                    val norm = f + k1 * (1 - b + b * m.length / avgdl)
                    s += (idf[t] ?: 0.0) * (f * (k1 + 1)) / norm
                }
                ScoredChunk(m.id, s)
            }
            .sortedWith(compareByDescending<ScoredChunk> { it.score }.thenBy { it.chunkId })
            .take(k)
            .toList()
    }
}
