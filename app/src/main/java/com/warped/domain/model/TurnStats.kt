package com.warped.domain.model

import java.util.Locale

/**
 * Per-turn speed meter for on-device generation: token count, decode speed
 * and time-to-first-token — the numbers that define an "LM Studio" app.
 * The engine exposes no tokenizer and GPU backends stream multi-token
 * chunks, so tokens are estimated from characters (~3.5 chars/token for
 * Latin-script text, never fewer than the delta count) and shown with "~".
 * Formatted like the LM Studio
 * stats line so both paths render identically under the bubble.
 * Clock injectable for tests.
 */
class TurnStats(private val nanoTime: () -> Long = System::nanoTime) {
    private val startNs = nanoTime()
    private var firstNs = -1L
    private var lastNs = -1L
    private var deltas = 0
    private var chars = 0

    /** Estimated generated tokens. */
    val tokens: Int
        get() = maxOf(deltas, kotlin.math.round(chars / CHARS_PER_TOKEN).toInt())

    fun onDelta(text: String = "") {
        val now = nanoTime()
        if (firstNs < 0) firstNs = now
        lastNs = now
        deltas++
        chars += text.length
    }

    /** "~N tokens · X tok/s · Yms first", or null when nothing streamed. */
    fun format(): String? {
        if (deltas == 0 || firstNs < 0) return null
        val ttftMs = (firstNs - startNs) / 1_000_000.0
        val decodeSec = (lastNs - firstNs) / 1_000_000_000.0
        // Tokens after the first chunk over the time after the first chunk.
        val firstChunkTokens = if (deltas > 0) tokens.toDouble() / deltas else 0.0
        val tps = if (deltas > 1 && decodeSec > 0) (tokens - firstChunkTokens) / decodeSec else 0.0
        return "~$tokens tokens · ${String.format(Locale.US, "%.1f", tps)} tok/s · " +
            "${String.format(Locale.US, "%.0f", ttftMs)}ms first"
    }

    private companion object {
        const val CHARS_PER_TOKEN = 3.5
    }
}
