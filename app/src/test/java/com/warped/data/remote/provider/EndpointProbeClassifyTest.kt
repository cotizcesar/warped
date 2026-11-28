package com.warped.data.remote.provider

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.net.UnknownHostException

class EndpointProbeClassifyTest {

    @Test
    fun `auth failures map to unauthorized with the code`() {
        assertThat(EndpointProbe.classify(RemoteHttpException(401)))
            .isEqualTo(EndpointProbe.Outcome.Error(EndpointProbe.Failure.UNAUTHORIZED, 401))
        assertThat(EndpointProbe.classify(RemoteHttpException(403)).failure)
            .isEqualTo(EndpointProbe.Failure.UNAUTHORIZED)
    }

    @Test
    fun `status codes map to categories`() {
        assertThat(EndpointProbe.classifyCode(404)).isEqualTo(EndpointProbe.Failure.NOT_FOUND)
        assertThat(EndpointProbe.classifyCode(429)).isEqualTo(EndpointProbe.Failure.RATE_LIMITED)
        assertThat(EndpointProbe.classifyCode(503)).isEqualTo(EndpointProbe.Failure.SERVER)
        assertThat(EndpointProbe.classifyCode(400)).isEqualTo(EndpointProbe.Failure.HTTP)
    }

    @Test
    fun `legacy HTTP messages from other providers are parsed`() {
        assertThat(EndpointProbe.classify(Exception("HTTP 401")).failure)
            .isEqualTo(EndpointProbe.Failure.UNAUTHORIZED)
    }

    @Test
    fun `network and url errors`() {
        assertThat(EndpointProbe.classify(UnknownHostException("x")).failure)
            .isEqualTo(EndpointProbe.Failure.NETWORK)
        assertThat(EndpointProbe.classify(IllegalArgumentException("Expected URL scheme")).failure)
            .isEqualTo(EndpointProbe.Failure.INVALID_URL)
    }

    @Test
    fun `exception message never carries more than the status`() {
        assertThat(RemoteHttpException(401).message).isEqualTo("HTTP 401")
    }
}
