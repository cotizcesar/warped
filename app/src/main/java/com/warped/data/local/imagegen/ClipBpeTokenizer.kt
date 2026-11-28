package com.warped.data.local.imagegen

import java.text.Normalizer

/**
 * CLIP byte-level BPE tokenizer (same algorithm as HF CLIPTokenizer):
 * NFC + whitespace collapse + lowercase, CLIP pre-token regex, byte→unicode
 * mapping, BPE with the `</w>` end-of-word marker, then BOS/EOS framing,
 * truncation and right padding to [ClipTokenizerSpec.length].
 * Parity with the bundle's reference ids is checked via [verifyFixtures].
 */
class ClipBpeTokenizer(private val spec: ClipTokenizerSpec) {

    private val ranks: Map<Pair<String, String>, Int> = HashMap<Pair<String, String>, Int>(spec.merges.size * 2).apply {
        spec.merges.forEachIndexed { i, line ->
            val sp = line.indexOf(' ')
            if (sp > 0) put(line.substring(0, sp) to line.substring(sp + 1), i)
        }
    }
    private val cache = HashMap<String, List<String>>()

    fun encode(text: String): IntArray {
        val ids = ArrayList<Int>(spec.length)
        ids += spec.bos
        // Added special tokens (e.g. "!" as the pad token, id 0) are split out
        // of the raw text first and never go through BPE — HF tokenizers parity.
        for ((segment, specialId) in splitSpecial(spec.prefix + text + spec.suffix)) {
            if (specialId != null) {
                if (specialId != spec.bos && specialId != spec.eos) ids += specialId
                continue
            }
            for (token in pretokenize(segment)) {
                val mapped = token.toByteArray(Charsets.UTF_8).joinToString("") { BYTE_TO_UNICODE[it.toInt() and 0xFF].toString() }
                for (piece in bpe(mapped)) {
                    spec.vocab[piece]?.let { ids += it }
                }
            }
        }
        val body = ids.take(spec.length - 1).toMutableList()
        body += spec.eos
        val out = IntArray(spec.length) { spec.pad }
        body.take(spec.length).forEachIndexed { i, v -> out[i] = v }
        return out
    }

    /** True when every reference fixture tokenizes to exactly its ids. */
    fun verifyFixtures(): Boolean = spec.fixtures.all { f -> encode(f.prompt).toList() == f.ids }

    private val specials = spec.specialTokens.sortedByDescending { it.text.length }

    /** Splits [text] into (plain segment, null) and (special text, id) parts. */
    private fun splitSpecial(text: String): List<Pair<String, Int?>> {
        if (specials.isEmpty()) return listOf(text to null)
        val out = ArrayList<Pair<String, Int?>>()
        var i = 0
        val plain = StringBuilder()
        while (i < text.length) {
            val hit = specials.firstOrNull { text.startsWith(it.text, i) }
            if (hit != null) {
                if (plain.isNotEmpty()) { out += plain.toString() to null; plain.clear() }
                out += hit.text to hit.id
                i += hit.text.length
            } else {
                plain.append(text[i]); i++
            }
        }
        if (plain.isNotEmpty()) out += plain.toString() to null
        return out
    }

    private fun pretokenize(text: String): List<String> {
        val cleaned = Normalizer.normalize(text, Normalizer.Form.NFC)
            .replace(WHITESPACE, " ").trim().lowercase()
        return PATTERN.findAll(cleaned).map { it.value }.toList()
    }

    private fun bpe(token: String): List<String> {
        cache[token]?.let { return it }
        if (token.isEmpty()) return emptyList()
        var word: MutableList<String> = token.map { it.toString() }.toMutableList()
        word[word.lastIndex] = word.last() + "</w>"
        while (word.size > 1) {
            var best: Pair<String, String>? = null
            var bestRank = Int.MAX_VALUE
            for (i in 0 until word.size - 1) {
                val r = ranks[word[i] to word[i + 1]] ?: continue
                if (r < bestRank) { bestRank = r; best = word[i] to word[i + 1] }
            }
            val (a, b) = best ?: break
            val merged = ArrayList<String>(word.size)
            var i = 0
            while (i < word.size) {
                if (i < word.size - 1 && word[i] == a && word[i + 1] == b) {
                    merged += a + b; i += 2
                } else {
                    merged += word[i]; i++
                }
            }
            word = merged
        }
        if (cache.size < 10_000) cache[token] = word
        return word
    }

    companion object {
        private val WHITESPACE = Regex("\\s+")
        private val PATTERN = Regex(
            "<\\|startoftext\\|>|<\\|endoftext\\|>|'s|'t|'re|'ve|'m|'ll|'d|[\\p{L}]+|[\\p{N}]|[^\\s\\p{L}\\p{N}]+",
            RegexOption.IGNORE_CASE
        )

        /** GPT-2/CLIP reversible byte → printable unicode table. */
        internal val BYTE_TO_UNICODE: CharArray = run {
            val bs = ArrayList<Int>()
            bs += ('!'.code..'~'.code); bs += ('¡'.code..'¬'.code); bs += ('®'.code..'ÿ'.code)
            val cs = ArrayList(bs)
            var n = 0
            for (b in 0..255) if (b !in bs) { bs += b; cs += 256 + n; n++ }
            val table = CharArray(256)
            bs.forEachIndexed { i, b -> table[b] = cs[i].toChar() }
            table
        }
    }
}
