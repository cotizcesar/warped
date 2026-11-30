package com.warped.data.local.voicegen

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive

/**
 * Pure JVM Kotlin tokenizer for Meta MMS-TTS VITS ONNX models
 * (`Xenova/mms-tts-spa`, `Xenova/mms-tts-eng`).
 *
 * Maps normalized lowercase characters via `vocab.json` and intersperses the
 * blank token `0` between every token (`add_blank = true`), matching
 * Hugging Face `VitsTokenizer`.
 */
class MmsVitsTokenizer(
    private val vocab: Map<String, Int>,
    private val addBlank: Boolean = true,
) {
    fun encode(text: String): LongArray {
        val cleaned = text.lowercase()
            .replace(Regex("[\\r\\n\\t]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        val rawIds = ArrayList<Int>(cleaned.length)
        for (ch in cleaned) {
            val key = ch.toString()
            val id = vocab[key]
            if (id != null) {
                rawIds.add(id)
            } else if (ch == '.' || ch == ',' || ch == ';' || ch == ':' || ch == '!' || ch == '?') {
                // Convert punctuation into a brief pause via space token if present.
                vocab[" "]?.let { sp ->
                    if (rawIds.lastOrNull() != sp) rawIds.add(sp)
                }
            }
        }
        if (rawIds.isEmpty()) {
            vocab[" "]?.let { rawIds.add(it) } ?: rawIds.add(0)
        }
        if (!addBlank) {
            return LongArray(rawIds.size) { rawIds[it].toLong() }
        }
        val out = LongArray(rawIds.size * 2 + 1)
        for (i in rawIds.indices) {
            out[i * 2 + 1] = rawIds[i].toLong()
        }
        return out
    }

    companion object {
        fun fromVocabJson(vocabJson: String, addBlank: Boolean = true): MmsVitsTokenizer {
            val obj = Json.parseToJsonElement(vocabJson) as JsonObject
            val map = HashMap<String, Int>(obj.size)
            for ((k, v) in obj) {
                map[k] = v.jsonPrimitive.int
            }
            return MmsVitsTokenizer(map, addBlank)
        }
    }
}
