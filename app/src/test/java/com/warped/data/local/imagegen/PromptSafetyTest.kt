package com.warped.data.local.imagegen

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class PromptSafetyTest {
    @Test
    fun `explicit sexual prompts are blocked in English and Spanish, accents ignored`() {
        assertThat(PromptSafety.isBlocked("a nude portrait")).isTrue()
        assertThat(PromptSafety.isBlocked("Retrato ERÓTICO")).isTrue()
        assertThat(PromptSafety.isBlocked("niño desnudo")).isTrue()
    }

    @Test
    fun `ordinary prompts pass`() {
        assertThat(PromptSafety.isBlocked("a red apple on a wooden table")).isFalse()
        assertThat(PromptSafety.isBlocked("niños jugando en el parque, acuarela")).isFalse()
        assertThat(PromptSafety.isBlocked("Sussex countryside")).isFalse()
    }
}
