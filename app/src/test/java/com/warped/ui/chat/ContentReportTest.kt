package com.warped.ui.chat

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ContentReportTest {
    @Test
    fun `body carries reason, model, version and capped message`() {
        val body = ContentReport.buildBody(
            ContentReport.Reason.HARMFUL, "  bad  ", "Gemma", "x".repeat(3_000), "1.2.3"
        )
        assertThat(body).contains("Reason: HARMFUL")
        assertThat(body).contains("Comment: bad")
        assertThat(body).contains("Model: Gemma")
        assertThat(body).contains("App version: 1.2.3")
        assertThat(body).endsWith("…")
        assertThat(body.length).isLessThan(2_200)
    }
}
