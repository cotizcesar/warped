package com.warped.util

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class MarkdownStripperTest {
    @Test
    fun `strips markdown, code, think tags and citations for speech`() {
        val md = "<think>plan</think>## Título\n**Hola** `x` [enlace](http://a.b) [1]\n```kotlin\nval a = 1\n```\nFin."
        assertThat(MarkdownStripper.toSpeech(md)).isEqualTo("Título\nHola x enlace\nFin.")
    }

    @Test
    fun `chunks long text under the limit on word boundaries`() {
        val text = (1..400).joinToString(" ") { "palabra$it." }
        val chunks = MarkdownStripper.chunk(text, 100)
        assertThat(chunks.all { it.length <= 100 }).isTrue()
        assertThat(chunks.joinToString(" ").replace(Regex("\\s+"), " ")).isEqualTo(text)
    }
}
