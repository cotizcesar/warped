package com.warped.data.local.apiserver

import com.google.common.truth.Truth.assertThat
import com.warped.domain.model.Role
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class OpenAiProtocolTest {

    private fun map(json: String) =
        OpenAiProtocol.toChatRequest(OpenAiProtocol.parseChatRequest(json.toByteArray()), historyId = "fixed")

    private fun invalid(json: String): OaiRequestException =
        assertThrows { map(json) }

    @Test
    fun `maps messages, sampling params and a fresh API historyKey`() {
        val req = map(
            """{"model":"x","temperature":0.2,"top_p":0.5,"max_tokens":64,"seed":7,"unknown_field":true,
               "messages":[{"role":"system","content":"Be brief"},{"role":"user","content":"Hi"},
               {"role":"assistant","content":"Hello"},{"role":"user","content":"How are you?"}]}""",
        )
        assertThat(req.messages.map { it.role }).containsExactly(Role.SYSTEM, Role.USER, Role.ASSISTANT, Role.USER).inOrder()
        assertThat(req.messages.last().content).isEqualTo("How are you?")
        assertThat(req.parameters.temperature).isEqualTo(0.2f)
        assertThat(req.parameters.topP).isEqualTo(0.5f)
        assertThat(req.parameters.maxTokens).isEqualTo(64)
        assertThat(req.parameters.seed).isEqualTo(7)
        assertThat(req.parameters.reasoningEnabled).isFalse()
        assertThat(req.webOverride).isFalse()
        assertThat(req.historyKey).isEqualTo("local-api:fixed")
        assertThat(OpenAiProtocol.isApiHistoryKey(req.historyKey)).isTrue()
    }

    @Test
    fun `every request gets a distinct historyKey by default`() {
        val parsed = OpenAiProtocol.parseChatRequest("""{"messages":[{"role":"user","content":"a"}]}""".toByteArray())
        val a = OpenAiProtocol.toChatRequest(parsed).historyKey
        val b = OpenAiProtocol.toChatRequest(parsed).historyKey
        assertThat(a).isNotEqualTo(b)
        assertThat(OpenAiProtocol.isApiHistoryKey("conversation-1:0")).isFalse()
        assertThat(OpenAiProtocol.isApiHistoryKey(null)).isFalse()
    }

    @Test
    fun `defaults and caps max tokens, prefers max_completion_tokens`() {
        assertThat(map("""{"messages":[{"role":"user","content":"a"}]}""").parameters.maxTokens)
            .isEqualTo(OpenAiProtocol.DEFAULT_OUTPUT_TOKENS)
        assertThat(map("""{"max_tokens":999999,"messages":[{"role":"user","content":"a"}]}""").parameters.maxTokens)
            .isEqualTo(OpenAiProtocol.MAX_OUTPUT_TOKENS)
        assertThat(map("""{"max_tokens":10,"max_completion_tokens":20,"messages":[{"role":"user","content":"a"}]}""").parameters.maxTokens)
            .isEqualTo(20)
    }

    @Test
    fun `developer role maps to system and text parts are joined`() {
        val req = map(
            """{"messages":[{"role":"developer","content":"rules"},
               {"role":"user","content":[{"type":"text","text":"one"},{"type":"text","text":"two"}]}]}""",
        )
        assertThat(req.messages[0].role).isEqualTo(Role.SYSTEM)
        assertThat(req.messages[1].content).isEqualTo("one\ntwo")
    }

    @Test
    fun `rejects invalid requests with param hints`() {
        assertThat(invalid("""{"messages":[]}""").param).isEqualTo("messages")
        assertThat(invalid("""{"messages":[{"role":"user","content":"a"},{"role":"assistant","content":"b"}]}""").param)
            .isEqualTo("messages")
        assertThat(invalid("""{"messages":[{"role":"wizard","content":"a"}]}""").param).isEqualTo("messages[0].role")
        assertThat(invalid("""{"messages":[{"role":"user","content":"  "}]}""").message).contains("empty")
        assertThat(invalid("""{"temperature":3,"messages":[{"role":"user","content":"a"}]}""").param).isEqualTo("temperature")
        assertThat(invalid("""{"top_p":0,"messages":[{"role":"user","content":"a"}]}""").param).isEqualTo("top_p")
        assertThat(invalid("""{"max_tokens":0,"messages":[{"role":"user","content":"a"}]}""").param).isEqualTo("max_tokens")
        assertThat(invalid("""{"n":2,"messages":[{"role":"user","content":"a"}]}""").param).isEqualTo("n")
        assertThat(
            invalid("""{"messages":[{"role":"user","content":[{"type":"image_url","image_url":{"url":"x"}}]}]}""").message,
        ).contains("image_url")
        assertThat(invalid("""{"messages":[{"role":"user","content":42}]}""").message).contains("string or an array")
    }

    @Test
    fun `malformed JSON and empty bodies are request errors`() {
        assertThrows<OaiRequestException> { OpenAiProtocol.parseChatRequest(ByteArray(0)) }
        assertThrows<OaiRequestException> { OpenAiProtocol.parseChatRequest("{not json".toByteArray()) }
        assertThrows<OaiRequestException> { OpenAiProtocol.parseChatRequest("""{"messages":"nope"}""".toByteArray()) }
        assertThrows<OaiRequestException> { OpenAiProtocol.parseChatRequest("[]".toByteArray()) }
    }

    @Test
    fun `SSE chunk uses OpenAI delta format`() {
        val event = OpenAiProtocol.sseChunk("chatcmpl-1", 100, "m", OaiDelta(content = "Hi"))
        assertThat(event).startsWith("data: ")
        assertThat(event).endsWith("\n\n")
        val obj = Json.parseToJsonElement(event.removePrefix("data: ").trim()).jsonObject
        assertThat(obj["object"]!!.jsonPrimitive.content).isEqualTo("chat.completion.chunk")
        assertThat(obj["id"]!!.jsonPrimitive.content).isEqualTo("chatcmpl-1")
        val choice = obj["choices"]!!.jsonArray[0].jsonObject
        assertThat(choice["delta"]!!.jsonObject["content"]!!.jsonPrimitive.content).isEqualTo("Hi")
        // Unset role is omitted, finish_reason explicitly null mid-stream.
        assertThat(choice["delta"]!!.jsonObject.containsKey("role")).isFalse()
        assertThat(choice["finish_reason"].toString()).isEqualTo("null")
        assertThat(OpenAiProtocol.SSE_DONE).isEqualTo("data: [DONE]\n\n")
    }

    @Test
    fun `final SSE chunk carries finish_reason stop and empty delta`() {
        val event = OpenAiProtocol.sseChunk("id", 1, "m", OaiDelta(), finishReason = "stop")
        val choice = Json.parseToJsonElement(event.removePrefix("data: ").trim())
            .jsonObject["choices"]!!.jsonArray[0].jsonObject
        assertThat(choice["finish_reason"]!!.jsonPrimitive.content).isEqualTo("stop")
        assertThat(choice["delta"]!!.jsonObject).isEmpty()
    }

    @Test
    fun `error JSON and model list match OpenAI shapes`() {
        val err = Json.parseToJsonElement(OpenAiProtocol.error("bad", "invalid_request_error", "c", "p")).jsonObject["error"]!!.jsonObject
        assertThat(err["message"]!!.jsonPrimitive.content).isEqualTo("bad")
        assertThat(err["type"]!!.jsonPrimitive.content).isEqualTo("invalid_request_error")
        assertThat(err["code"]!!.jsonPrimitive.content).isEqualTo("c")
        assertThat(err["param"]!!.jsonPrimitive.content).isEqualTo("p")
        assertThat(OpenAiProtocol.errorTypeFor(401)).isEqualTo("authentication_error")
        assertThat(OpenAiProtocol.errorTypeFor(429)).isEqualTo("rate_limit_error")
        assertThat(OpenAiProtocol.errorTypeFor(503)).isEqualTo("server_error")

        val list = Json.parseToJsonElement(OpenAiProtocol.modelList("gemma.litertlm", 5)).jsonObject
        assertThat(list["object"]!!.jsonPrimitive.content).isEqualTo("list")
        assertThat(list["data"]!!.jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content).isEqualTo("gemma.litertlm")
        assertThat(Json.parseToJsonElement(OpenAiProtocol.modelList(null, 5)).jsonObject["data"]!!.jsonArray).isEmpty()
    }
}
