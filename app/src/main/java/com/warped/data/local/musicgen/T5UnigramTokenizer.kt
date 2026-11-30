package com.warped.data.local.musicgen

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Pure JVM Kotlin SentencePiece Unigram tokenizer (Viterbi decoding) parsing
 * Hugging Face `tokenizer.json` for MusicGen's T5-base text encoder.
 */
class T5UnigramTokenizer(
    private val pieceToId: Map<String, Int>,
    private val pieceScores: DoubleArray,
    private val unkId: Int = 2,
    private val eosId: Int = 1,
    private val maxPieceLen: Int = 32,
) {
    /**
     * Encodes [text] into T5 token IDs ending with `</s>` ([eosId]), truncated
     * to [maxTokens] (keeping EOS at the end).
     */
    fun encode(text: String, maxTokens: Int = 128): LongArray {
        val cleaned = text.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) return longArrayOf(eosId.toLong())

        val ids = ArrayList<Long>(cleaned.length / 2 + 4)
        for (word in cleaned.split(' ')) {
            if (word.isEmpty()) continue
            val surface = METASPACE + word
            encodeWordViterbi(surface, ids)
            if (ids.size >= maxTokens - 1) break
        }
        if (ids.size >= maxTokens) {
            while (ids.size >= maxTokens) ids.removeAt(ids.lastIndex)
        }
        ids.add(eosId.toLong())
        return ids.toLongArray()
    }

    private fun encodeWordViterbi(surface: String, out: MutableList<Long>) {
        val n = surface.length
        val bestScore = DoubleArray(n + 1) { Double.NEGATIVE_INFINITY }
        val bestLen = IntArray(n + 1) { 1 }
        val bestId = IntArray(n + 1) { unkId }
        bestScore[0] = 0.0

        for (i in 0 until n) {
            val base = bestScore[i]
            if (!base.isFinite()) continue
            val maxEnd = minOf(n, i + maxPieceLen)
            var matchedAny = false
            for (end in (i + 1)..maxEnd) {
                val sub = surface.substring(i, end)
                val id = pieceToId[sub]
                if (id != null) {
                    matchedAny = true
                    val score = base + pieceScores[id]
                    if (score > bestScore[end]) {
                        bestScore[end] = score
                        bestLen[end] = end - i
                        bestId[end] = id
                    }
                }
            }
            if (!matchedAny) {
                val fallback = base + UNK_PENALTY
                if (fallback > bestScore[i + 1]) {
                    bestScore[i + 1] = fallback
                    bestLen[i + 1] = 1
                    bestId[i + 1] = unkId
                }
            }
        }

        val reversed = ArrayList<Int>()
        var pos = n
        while (pos > 0) {
            val id = bestId[pos]
            val len = bestLen[pos].coerceAtLeast(1)
            reversed.add(id)
            pos -= len
        }
        for (i in reversed.lastIndex downTo 0) {
            out.add(reversed[i].toLong())
        }
    }

    companion object {
        private const val METASPACE = "\u2581"
        private const val UNK_PENALTY = -20.0

        fun fromTokenizerJson(jsonText: String): T5UnigramTokenizer {
            val root = Json.parseToJsonElement(jsonText).jsonObject
            val model = root.getValue("model").jsonObject
            val unkId = model["unk_id"]?.jsonPrimitive?.int ?: 2
            val vocabArr = model.getValue("vocab").jsonArray
            val pieceToId = HashMap<String, Int>(vocabArr.size * 2)
            val scores = DoubleArray(vocabArr.size)
            var maxLen = 1
            for (i in vocabArr.indices) {
                val entry = vocabArr[i].jsonArray
                val piece = entry[0].jsonPrimitive.content
                val score = entry[1].jsonPrimitive.double
                pieceToId[piece] = i
                scores[i] = score
                if (piece.length > maxLen) maxLen = piece.length
            }
            return T5UnigramTokenizer(
                pieceToId = pieceToId,
                pieceScores = scores,
                unkId = unkId,
                eosId = 1,
                maxPieceLen = maxLen.coerceAtMost(48),
            )
        }
    }
}
