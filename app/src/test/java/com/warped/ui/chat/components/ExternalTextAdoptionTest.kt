package com.warped.ui.chat.components

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ExternalTextAdoptionTest {
    @Test
    fun `send clears the composer even while the IME is composing`() {
        // Regression: the composing word used to be re-inserted after send.
        assertThat(shouldAdoptExternalText(stampChanged = true, composing = true, externalText = "")).isTrue()
    }

    @Test
    fun `non-empty external writes still wait for the composition to end`() {
        assertThat(shouldAdoptExternalText(stampChanged = true, composing = true, externalText = "dictated")).isFalse()
        assertThat(shouldAdoptExternalText(stampChanged = true, composing = false, externalText = "dictated")).isTrue()
    }

    @Test
    fun `typing never adopts (no stamp change)`() {
        assertThat(shouldAdoptExternalText(stampChanged = false, composing = false, externalText = "")).isFalse()
        assertThat(shouldAdoptExternalText(stampChanged = false, composing = true, externalText = "abc")).isFalse()
    }
}
