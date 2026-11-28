package com.warped.data.local.preferences

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class PersonaCodecTest {
    @Test
    fun `personas round-trip and bad data decodes to empty`() {
        val list = listOf("Tutor" to "Explain \"step\" by step", "Dev" to "Code\nonly")
        assertThat(decodePersonas(encodePersonas(list))).isEqualTo(list)
        assertThat(decodePersonas(null)).isEmpty()
        assertThat(decodePersonas("not json")).isEmpty()
    }
}
