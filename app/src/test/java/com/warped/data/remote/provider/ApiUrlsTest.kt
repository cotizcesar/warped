package com.warped.data.remote.provider

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class ApiUrlsTest {

    @ParameterizedTest(name = "{0} + {1} -> {2}")
    @CsvSource(
        // Plain hosts keep the historic `/v1` insertion.
        "http://192.168.1.10:1234, chat/completions, http://192.168.1.10:1234/v1/chat/completions",
        "http://localhost:1234/, models, http://localhost:1234/v1/models",
        "https://api.openai.com, chat/completions, https://api.openai.com/v1/chat/completions",
        "https://api.deepseek.com, models, https://api.deepseek.com/v1/models",
        "https://api.anthropic.com/, messages, https://api.anthropic.com/v1/messages",
        // Bases that already carry a version path are not double-prefixed.
        "https://api.openai.com/v1, chat/completions, https://api.openai.com/v1/chat/completions",
        "https://api.openai.com/v1/, models, https://api.openai.com/v1/models",
        "https://api.moonshot.ai/v1, chat/completions, https://api.moonshot.ai/v1/chat/completions",
        "https://integrate.api.nvidia.com/v1/, models, https://integrate.api.nvidia.com/v1/models",
        "https://generativelanguage.googleapis.com/v1beta/openai/, chat/completions, https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
        "https://generativelanguage.googleapis.com/v1beta/openai, models, https://generativelanguage.googleapis.com/v1beta/openai/models",
        "https://opencode.ai/inference/openai/v1, chat/completions, https://opencode.ai/inference/openai/v1/chat/completions",
        // Non-versioned path prefix: `/v1` goes after it.
        "https://api.deepseek.com/anthropic, messages, https://api.deepseek.com/anthropic/v1/messages",
        "https://example.com/proxy/, chat/completions, https://example.com/proxy/v1/chat/completions",
        // Pasted full operation URLs collapse to the root.
        "https://api.openai.com/v1/chat/completions, chat/completions, https://api.openai.com/v1/chat/completions",
        "https://api.openai.com/v1/models, models, https://api.openai.com/v1/models",
        "https://api.openai.com/v1/chat/completions/, models, https://api.openai.com/v1/models",
        // Whitespace, queries and fragments are dropped.
        "'  https://api.openai.com/v1  ', models, https://api.openai.com/v1/models",
        "https://api.openai.com/v1?x=1#frag, models, https://api.openai.com/v1/models",
    )
    fun `endpoint builds the operation URL`(base: String, operation: String, expected: String) {
        assertThat(ApiUrls.endpoint(base, operation)).isEqualTo(expected)
    }

    @Test
    fun `host names that look like versions are not path segments`() {
        assertThat(ApiUrls.endpoint("http://v1:8080", "models")).isEqualTo("http://v1:8080/v1/models")
    }

    @Test
    fun `a server mounted at a models path keeps it when unversioned`() {
        assertThat(ApiUrls.endpoint("https://host/models", "models")).isEqualTo("https://host/models/v1/models")
    }

    @Test
    fun `operation slashes are tolerated`() {
        assertThat(ApiUrls.endpoint("https://api.openai.com/v1/", "/models/")).isEqualTo("https://api.openai.com/v1/models")
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(
        "http://localhost:1234, http://localhost:1234/",
        "http://localhost:1234/, http://localhost:1234/",
        "https://api.moonshot.ai/v1, https://api.moonshot.ai/",
        "https://generativelanguage.googleapis.com/v1beta/openai/, https://generativelanguage.googleapis.com/",
        "https://opencode.ai/inference/openai/v1, https://opencode.ai/",
    )
    fun `retrofitBase keeps only the origin with a trailing slash`(base: String, expected: String) {
        assertThat(ApiUrls.retrofitBase(base)).isEqualTo(expected)
    }

    @Test
    fun `retrofitBase is accepted by Retrofit for versioned bases`() {
        // Retrofit throws "baseUrl must end in /" for `…/v1`; the origin form must build.
        retrofit2.Retrofit.Builder().baseUrl(ApiUrls.retrofitBase("https://api.moonshot.ai/v1")).build()
    }
}
