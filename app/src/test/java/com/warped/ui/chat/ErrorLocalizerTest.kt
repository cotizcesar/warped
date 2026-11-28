package com.warped.ui.chat

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ErrorLocalizerTest {
    @Test
    fun `http codes map to actionable kinds`() {
        assertThat(ErrorLocalizer.classify("HTTP 401: invalid key").kind).isEqualTo(ErrorLocalizer.Kind.Unauthorized)
        assertThat(ErrorLocalizer.classify("HTTP 429: slow down").kind).isEqualTo(ErrorLocalizer.Kind.RateLimited)
        assertThat(ErrorLocalizer.classify("HTTP 404: no model").kind).isEqualTo(ErrorLocalizer.Kind.NotFound)
        assertThat(ErrorLocalizer.classify("HTTP 503").kind).isEqualTo(ErrorLocalizer.Kind.ServerError)
        assertThat(ErrorLocalizer.classify("HTTP 418: teapot").kind).isEqualTo(ErrorLocalizer.Kind.Http(418))
        assertThat(ErrorLocalizer.classify("HTTP 401: invalid key").detail).isEqualTo("invalid key")
    }

    @Test
    fun `known prefixes keep the technical detail`() {
        val c = ErrorLocalizer.classify("Connection failed: timeout after 15000ms")
        assertThat(c.kind).isEqualTo(ErrorLocalizer.Kind.ConnectionFailed)
        assertThat(c.detail).isEqualTo("timeout after 15000ms")
        assertThat(ErrorLocalizer.classify("Engine failed to recover. Please reload the model manually.").kind)
            .isEqualTo(ErrorLocalizer.Kind.EngineRecovery)
        assertThat(ErrorLocalizer.classify("something odd").kind).isEqualTo(ErrorLocalizer.Kind.Unknown)
    }
}
