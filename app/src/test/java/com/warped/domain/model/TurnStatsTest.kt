package com.warped.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TurnStatsTest {
    @Test
    fun `formats tokens, decode speed and time to first token`() {
        var t = 0L
        val stats = TurnStats { t }
        t = 500_000_000L // first chunk after 500 ms
        stats.onDelta("abcdefg") // 7 chars = 2 tokens
        repeat(10) { t += 100_000_000L; stats.onDelta("abcdefg") } // 10 more chunks, 2 tokens each per 100 ms
        assertThat(stats.format()).isEqualTo("~22 tokens · 20.0 tok/s · 500ms first")
    }

    @Test
    fun `one-token deltas never undercount`() {
        var t = 0L
        val stats = TurnStats { t }
        repeat(5) { t += 10_000_000L; stats.onDelta("a") }
        assertThat(stats.tokens).isEqualTo(5)
    }

    @Test
    fun `nothing streamed yields no stats`() {
        assertThat(TurnStats { 0L }.format()).isNull()
    }
}
