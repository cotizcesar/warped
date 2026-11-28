package com.warped.util

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SharedTextInboxTest {
    @Test
    fun `offer trims, ignores blanks, consume only clears the same text`() {
        val inbox = SharedTextInbox()
        inbox.offer("   ")
        assertThat(inbox.pending.value).isNull()
        inbox.offer("  hola  ")
        assertThat(inbox.pending.value).isEqualTo("hola")
        inbox.offer("nuevo")
        inbox.consume("hola") // stale consume must not drop the newer share
        assertThat(inbox.pending.value).isEqualTo("nuevo")
        inbox.consume("nuevo")
        assertThat(inbox.pending.value).isNull()
    }

    @Test
    fun `very long shares are capped`() {
        val inbox = SharedTextInbox()
        inbox.offer("x".repeat(50_000))
        assertThat(inbox.pending.value!!.length).isEqualTo(20_000)
    }
}
