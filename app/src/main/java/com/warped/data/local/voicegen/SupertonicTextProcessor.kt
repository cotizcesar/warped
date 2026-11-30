package com.warped.data.local.voicegen

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.text.Normalizer

/**
 * Pure JVM Kotlin port of Supertone's official `UnicodeProcessor` and
 * sentence chunker for Supertonic 2 & Supertonic 3 ONNX pipelines.
 */
class SupertonicTextProcessor(private val indexer: LongArray) {

    data class EncodedText(
        val textIds: LongArray,
        val textMask: FloatArray,
        val length: Int,
    )

    fun encode(rawText: String, lang: String): EncodedText {
        val processed = preprocessText(rawText, lang)
        val codePoints = processed.codePoints().toArray()
        val ids = LongArray(codePoints.size) { i ->
            val cp = codePoints[i]
            val mapped = if (cp in indexer.indices) indexer[cp] else -1L
            if (mapped >= 0L) mapped else 0L
        }
        val mask = FloatArray(ids.size) { 1.0f }
        return EncodedText(textIds = ids, textMask = mask, length = ids.size)
    }

    companion object {
        private val SUPPORTED_LANGS = setOf(
            "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et", "fi",
            "fr", "hi", "hr", "hu", "id", "it", "lt", "lv", "nl", "pl", "pt", "ro",
            "ru", "sk", "sl", "sv", "tr", "uk", "vi", "na",
        )

        private val ABBREVIATIONS = listOf(
            "Dr.", "Mr.", "Mrs.", "Ms.", "Prof.", "Sr.", "Jr.", "Sra.", "Srta.",
            "St.", "Ave.", "Rd.", "Blvd.", "Dept.", "Inc.", "Ltd.", "Co.", "Corp.",
            "etc.", "vs.", "i.e.", "e.g.", "Ph.D.",
        )

        private val SENTENCE_SPLIT_REGEX = Regex(
            "(?<!(?:${ABBREVIATIONS.joinToString("|") { Regex.escape(it) }}))(?<=[.!?])\\s+"
        )

        private val TERMINAL_PUNCT = Regex(".*[.!?;:,'\"\\u201C\\u201D\\u2018\\u2019)\\]}…。」』】〉》›»]$")

        fun fromIndexerJson(jsonText: String): SupertonicTextProcessor {
            val arr = Json.parseToJsonElement(jsonText) as JsonArray
            val indexer = LongArray(arr.size) { i -> arr[i].jsonPrimitive.long }
            return SupertonicTextProcessor(indexer)
        }

        fun preprocessText(raw: String, lang: String): String {
            val normalizedLang = lang.lowercase().takeIf { it in SUPPORTED_LANGS } ?: "en"
            var text = expandSpokenSymbols(raw, normalizedLang)
            text = Normalizer.normalize(text, Normalizer.Form.NFKD)
            text = removeEmojis(text)

            val replacements = listOf(
                "–" to "-",
                "‑" to "-",
                "—" to "-",
                "_" to " ",
                "\u201C" to "\"",
                "\u201D" to "\"",
                "\u2018" to "'",
                "\u2019" to "'",
                "´" to "'",
                "`" to "'",
                "[" to " ",
                "]" to " ",
                "|" to " ",
                "/" to " ",
                "#" to " ",
                "→" to " ",
                "←" to " ",
                "*" to " ",
            )
            for ((k, v) in replacements) {
                text = text.replace(k, v)
            }
            text = text.replace(Regex("[♥☆♡©\\\\]"), "")
            text = text.replace("@", " at ")
                .replace("e.g.,", "for example, ")
                .replace("i.e.,", "that is, ")

            text = text.replace(" ,", ",")
                .replace(" .", ".")
                .replace(" !", "!")
                .replace(" ?", "?")
                .replace(" ;", ";")
                .replace(" :", ":")
                .replace(" '", "'")

            while (text.contains("\"\"")) text = text.replace("\"\"", "\"")
            while (text.contains("''")) text = text.replace("''", "'")
            while (text.contains("``")) text = text.replace("``", "`")

            text = text.replace(Regex("\\s+"), " ").trim()
            if (text.isEmpty()) text = "."
            if (!TERMINAL_PUNCT.matches(text)) {
                text += "."
            }

            return "<$normalizedLang>$text</$normalizedLang>"
        }

        private fun expandSpokenSymbols(raw: String, lang: String): String {
            val isEs = lang == "es"
            return raw
                .replace(Regex("(\\d+)\\s*%")) { m ->
                    "${m.groupValues[1]} ${if (isEs) "por ciento" else "percent"}"
                }
                .replace(Regex("(\\d+)\\s*°C\\b", RegexOption.IGNORE_CASE)) { m ->
                    "${m.groupValues[1]} ${if (isEs) "grados Celsius" else "degrees Celsius"}"
                }
                .replace(Regex("(\\d+)\\s*°F\\b", RegexOption.IGNORE_CASE)) { m ->
                    "${m.groupValues[1]} ${if (isEs) "grados Fahrenheit" else "degrees Fahrenheit"}"
                }
                .replace(Regex("€\\s*(\\d+(?:[.,]\\d+)?)")) { m ->
                    "${m.groupValues[1]} euros"
                }
                .replace(Regex("(\\d+(?:[.,]\\d+)?)\\s*€")) { m ->
                    "${m.groupValues[1]} euros"
                }
                .replace(Regex("\\$\\s*(\\d+(?:[.,]\\d+)?)")) { m ->
                    "${m.groupValues[1]} ${if (isEs) "dólares" else "dollars"}"
                }
                .replace(" & ", if (isEs) " y " else " and ")
        }

        fun chunkText(text: String, maxLen: Int = 280): List<String> {
            val cleaned = text.trim()
            if (cleaned.isEmpty()) return listOf(".")
            val chunks = mutableListOf<String>()
            val paragraphs = cleaned.split(Regex("\\n\\s*\\n"))
            for (rawPara in paragraphs) {
                val para = rawPara.trim()
                if (para.isEmpty()) continue
                if (para.length <= maxLen) {
                    chunks.add(para)
                    continue
                }
                val sentences = para.split(SENTENCE_SPLIT_REGEX)
                val current = StringBuilder()
                for (rawSent in sentences) {
                    val sent = rawSent.trim()
                    if (sent.isEmpty()) continue
                    if (sent.length > maxLen) {
                        if (current.isNotEmpty()) {
                            chunks.add(current.toString().trim())
                            current.setLength(0)
                        }
                        splitLongSentence(sent, maxLen, chunks)
                        continue
                    }
                    if (current.isNotEmpty() && current.length + sent.length + 1 > maxLen) {
                        chunks.add(current.toString().trim())
                        current.setLength(0)
                    }
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(sent)
                }
                if (current.isNotEmpty()) {
                    chunks.add(current.toString().trim())
                }
            }
            return chunks.ifEmpty { listOf(".") }
        }

        private fun splitLongSentence(sentence: String, maxLen: Int, out: MutableList<String>) {
            val words = sentence.split(Regex("\\s+"))
            val buf = StringBuilder()
            for (w in words) {
                if (buf.isNotEmpty() && buf.length + w.length + 1 > maxLen) {
                    out.add(buf.toString().trim())
                    buf.setLength(0)
                }
                if (buf.isNotEmpty()) buf.append(' ')
                buf.append(w)
            }
            if (buf.isNotEmpty()) out.add(buf.toString().trim())
        }

        private fun removeEmojis(text: String): String {
            val sb = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                i += Character.charCount(cp)
                val isEmoji = (cp in 0x1F600..0x1F64F) ||
                    (cp in 0x1F300..0x1F5FF) ||
                    (cp in 0x1F680..0x1F6FF) ||
                    (cp in 0x1F700..0x1F77F) ||
                    (cp in 0x1F780..0x1F7FF) ||
                    (cp in 0x1F800..0x1F8FF) ||
                    (cp in 0x1F900..0x1F9FF) ||
                    (cp in 0x1FA00..0x1FA6F) ||
                    (cp in 0x1FA70..0x1FAFF) ||
                    (cp in 0x2600..0x26FF) ||
                    (cp in 0x2700..0x27BF) ||
                    (cp in 0x1F1E6..0x1F1FF)
                if (!isEmoji) sb.appendCodePoint(cp)
            }
            return sb.toString()
        }
    }
}
