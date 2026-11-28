package com.warped.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ContextWindowTest {

    private fun msg(role: Role, chars: Int, id: String = "$role-$chars-${counter++}") =
        ChatMessage(id = id, role = role, content = "x".repeat(chars))

    private var counter = 0

    @Test
    fun `short history is kept whole`() {
        val messages = listOf(msg(Role.USER, 30), msg(Role.ASSISTANT, 30), msg(Role.USER, 30))
        assertThat(ContextWindow.startIndexFor(messages, 1000)).isEqualTo(0)
    }

    @Test
    fun `long history keeps only the newest turns within target`() {
        val messages = (0 until 20).flatMap { listOf(msg(Role.USER, 300), msg(Role.ASSISTANT, 300)) } +
            msg(Role.USER, 30)
        val start = ContextWindow.startIndexFor(messages, targetTokens = 500)
        val kept = messages.drop(start)
        assertThat(ContextWindow.estimateTokens(kept)).isAtMost(500)
        assertThat(kept.last()).isEqualTo(messages.last())
        assertThat(kept.first().role).isEqualTo(Role.USER) // never starts on an orphan reply
    }

    @Test
    fun `current prompt is kept even if it alone exceeds the target`() {
        val messages = listOf(msg(Role.USER, 300), msg(Role.ASSISTANT, 300), msg(Role.USER, 9000))
        val start = ContextWindow.startIndexFor(messages, targetTokens = 100)
        assertThat(start).isEqualTo(2)
    }

    @Test
    fun `system prompt survives trimming`() {
        val system = msg(Role.SYSTEM, 60)
        val messages = listOf(system) +
            (0 until 10).flatMap { listOf(msg(Role.USER, 600), msg(Role.ASSISTANT, 600)) } +
            msg(Role.USER, 30)
        val start = ContextWindow.startIndexFor(messages, targetTokens = 400)
        val window = ContextWindow.window(messages, start)
        assertThat(window.first()).isEqualTo(system)
        assertThat(window.last()).isEqualTo(messages.last())
        assertThat(window.size).isLessThan(messages.size)
    }

    @Test
    fun `input budget reserves the reply but never collapses`() {
        assertThat(ContextWindow.inputBudget(4096, 1024)).isEqualTo(3072)
        assertThat(ContextWindow.inputBudget(1024, 4096)).isEqualTo(512)
        assertThat(ContextWindow.inputBudget(100, 100)).isEqualTo(256)
    }

    @Test
    fun `images count toward the estimate`() {
        val withImage = ChatMessage(role = Role.USER, content = "", imageUris = listOf("data:x"))
        assertThat(ContextWindow.estimateTokens(withImage)).isAtLeast(260)
    }

    @Test
    fun `generated images on assistant turns are display-only and cost nothing`() {
        val generated = ChatMessage(role = Role.ASSISTANT, content = "", imageUris = listOf("data:x", "data:y"))
        val plain = ChatMessage(role = Role.ASSISTANT, content = "")
        assertThat(ContextWindow.estimateTokens(generated)).isEqualTo(ContextWindow.estimateTokens(plain))
    }
}
