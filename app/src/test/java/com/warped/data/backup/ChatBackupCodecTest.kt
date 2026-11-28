package com.warped.data.backup

import com.google.common.truth.Truth.assertThat
import com.warped.domain.model.ChatMessage
import com.warped.domain.model.Conversation
import com.warped.domain.model.ConversationTranscript
import com.warped.domain.model.GroundedSource
import com.warped.domain.model.GroundedSourceStatus
import com.warped.domain.model.ProviderType
import com.warped.domain.model.Role
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.Instant

class ChatBackupCodecTest {

    private val t0 = Instant.ofEpochMilli(1_700_000_000_000L)
    private val now = Instant.ofEpochMilli(1_800_000_000_000L)
    private val image = "data:image/png;base64,iVBORw0KGgo="

    private fun transcript(id: Long = 42L) = ConversationTranscript(
        conversation = Conversation(
            id = id,
            title = "Trip planning",
            providerType = ProviderType.OLLAMA,
            endpointId = 3L,
            modelId = "llama3:8b",
            systemPrompt = "Be brief.",
            createdAt = t0,
            updatedAt = t0.plusSeconds(60),
            webOverride = false,
        ),
        messages = listOf(
            ChatMessage(role = Role.USER, content = "Where to go?", createdAt = t0.plusSeconds(1), imageUris = listOf(image)),
            ChatMessage(
                role = Role.ASSISTANT,
                content = "Lisbon.",
                tokenCount = 12,
                createdAt = t0.plusSeconds(2),
                reasoning = "User wants a city.",
                stats = "12 tok · 4.1 tok/s",
                groundedSources = listOf("https://example.com/"),
                groundedSourceDetails = listOf(
                    GroundedSource(url = "https://example.com/", extractedText = "page", ogTitle = "Ex"),
                    GroundedSource(url = "https://gone.example/", status = GroundedSourceStatus.OMITIDA),
                ),
            ),
        ),
    )

    private fun roundTrip(includeImages: Boolean): List<ConversationTranscript> {
        val text = ChatBackupCodec.encode(ChatBackupCodec.toBackupFile(listOf(transcript()), includeImages, now))
        val decoded = ChatBackupCodec.decode(text)
        assertThat(decoded).isInstanceOf(BackupDecodeResult.Success::class.java)
        return ChatBackupCodec.toImports((decoded as BackupDecodeResult.Success).file, now)
    }

    @Nested
    inner class RoundTrip {
        @Test
        fun `json round-trip preserves conversation and message fields`() {
            val imported = roundTrip(includeImages = true).single()
            val src = transcript()

            with(imported.conversation) {
                assertThat(title).isEqualTo(src.conversation.title)
                assertThat(providerType).isEqualTo(ProviderType.OLLAMA)
                assertThat(endpointId).isEqualTo(3L)
                assertThat(modelId).isEqualTo("llama3:8b")
                assertThat(systemPrompt).isEqualTo("Be brief.")
                assertThat(createdAt).isEqualTo(src.conversation.createdAt)
                assertThat(updatedAt).isEqualTo(src.conversation.updatedAt)
                assertThat(webOverride).isFalse()
            }
            assertThat(imported.messages).hasSize(2)
            val (user, assistant) = imported.messages
            assertThat(user.role).isEqualTo(Role.USER)
            assertThat(user.imageUris).containsExactly(image)
            assertThat(assistant.role).isEqualTo(Role.ASSISTANT)
            assertThat(assistant.content).isEqualTo("Lisbon.")
            assertThat(assistant.tokenCount).isEqualTo(12)
            assertThat(assistant.createdAt).isEqualTo(src.messages[1].createdAt)
            assertThat(assistant.reasoning).isEqualTo("User wants a city.")
            assertThat(assistant.stats).isEqualTo("12 tok · 4.1 tok/s")
            assertThat(assistant.groundedSourceDetails).isEqualTo(src.messages[1].groundedSourceDetails)
        }

        @Test
        fun `images are omitted by default`() {
            val text = ChatBackupCodec.encode(ChatBackupCodec.toBackupFile(listOf(transcript()), includeImages = false, now))
            assertThat(text).doesNotContain("base64")
            val imported = roundTrip(includeImages = false).single()
            assertThat(imported.messages[0].imageUris).isEmpty()
        }

        @Test
        fun `envelope carries format and schema version`() {
            val file = ChatBackupCodec.toBackupFile(listOf(transcript()), includeImages = false, now, appVersion = "9.9")
            assertThat(file.format).isEqualTo(ChatBackupCodec.FORMAT)
            assertThat(file.schemaVersion).isEqualTo(ChatBackupCodec.SCHEMA_VERSION)
            assertThat(file.exportedAt).isEqualTo(now.toEpochMilli())
            assertThat(ChatBackupCodec.encode(file)).contains("\"appVersion\": \"9.9\"")
        }
    }

    @Nested
    inner class Validation {
        @Test
        fun `newer schema version is rejected`() {
            val text = """{"format":"warped.chats","schemaVersion":${ChatBackupCodec.SCHEMA_VERSION + 1},"conversations":[]}"""
            assertThat(ChatBackupCodec.decode(text))
                .isEqualTo(BackupDecodeResult.Failure(BackupError.UNSUPPORTED_VERSION))
        }

        @Test
        fun `missing or zero schema version is not a backup`() {
            assertThat(ChatBackupCodec.decode("""{"format":"warped.chats","conversations":[]}"""))
                .isEqualTo(BackupDecodeResult.Failure(BackupError.NOT_A_BACKUP))
        }

        @Test
        fun `foreign json is not a backup`() {
            assertThat(ChatBackupCodec.decode("""{"name":"package.json","version":"1.0.0"}"""))
                .isEqualTo(BackupDecodeResult.Failure(BackupError.NOT_A_BACKUP))
        }

        @Test
        fun `garbage and truncated input are malformed`() {
            assertThat(ChatBackupCodec.decode("not json"))
                .isEqualTo(BackupDecodeResult.Failure(BackupError.MALFORMED))
            assertThat(ChatBackupCodec.decode("""{"format":"warped.chats","schemaVersion":1,"conversations":[{"title":"x" """))
                .isEqualTo(BackupDecodeResult.Failure(BackupError.MALFORMED))
            assertThat(ChatBackupCodec.decode("[1,2,3]"))
                .isEqualTo(BackupDecodeResult.Failure(BackupError.MALFORMED))
        }

        @Test
        fun `unknown fields at every level are ignored`() {
            val text = """
                {"format":"warped.chats","schemaVersion":1,"futureTopLevel":{"a":[1]},
                 "conversations":[{"title":"T","providerType":"OPENAI","folder":"work","tags":["x"],
                   "messages":[{"role":"USER","content":"hi","createdAt":5,"pinned":true,
                     "sources":[{"url":"https://a.example/","status":"ok","favicon":"x"}]}]}]}
            """.trimIndent()
            val decoded = ChatBackupCodec.decode(text) as BackupDecodeResult.Success
            val imported = ChatBackupCodec.toImports(decoded.file, now).single()
            assertThat(imported.conversation.title).isEqualTo("T")
            assertThat(imported.messages.single().content).isEqualTo("hi")
            assertThat(imported.messages.single().groundedSourceDetails.single().url).isEqualTo("https://a.example/")
        }

        @Test
        fun `explicit nulls for non-null fields fall back to defaults`() {
            val text = """{"format":"warped.chats","schemaVersion":1,"conversations":[{"title":null,"messages":[{"role":"USER","content":"x","images":null}]}]}"""
            val decoded = ChatBackupCodec.decode(text) as BackupDecodeResult.Success
            val imported = ChatBackupCodec.toImports(decoded.file, now, fallbackTitle = "Imported").single()
            assertThat(imported.conversation.title).isEqualTo("Imported")
        }
    }

    @Nested
    inner class AdditiveImportMapping {
        @Test
        fun `imported conversations always get id 0 so the repository inserts new rows`() {
            val imported = roundTrip(includeImages = false)
            assertThat(imported.map { it.conversation.id }).containsExactly(0L)
        }

        @Test
        fun `unknown provider imports unbound and unknown role and status degrade safely`() {
            val text = """
                {"format":"warped.chats","schemaVersion":1,"conversations":[{"title":"  ","providerType":"QUANTUM",
                  "endpointId":9,"modelId":"m","messages":[
                    {"role":"wizard","content":"a","createdAt":10},
                    {"role":"tool","content":"b","createdAt":11,"sources":[{"url":"https://x/","status":"weird"},{"url":" "}]}
                  ]}]}
            """.trimIndent()
            val decoded = ChatBackupCodec.decode(text) as BackupDecodeResult.Success
            val imported = ChatBackupCodec.toImports(decoded.file, now, fallbackTitle = "Imported").single()
            with(imported.conversation) {
                assertThat(title).isEqualTo("Imported")
                assertThat(providerType).isEqualTo(ProviderType.LITE_RT_LM)
                assertThat(modelId).isNull()
                assertThat(endpointId).isEqualTo(0L)
                assertThat(createdAt).isEqualTo(now)
            }
            assertThat(imported.messages.map { it.role }).containsExactly(Role.ASSISTANT, Role.TOOL).inOrder()
            val sources = imported.messages[1].groundedSourceDetails
            assertThat(sources).hasSize(1)
            assertThat(sources.single().status).isEqualTo(GroundedSourceStatus.OMITIDA)
        }

        @Test
        fun `only inline data image urls are accepted`() {
            val text = """
                {"format":"warped.chats","schemaVersion":1,"conversations":[{"title":"T","providerType":"OPENAI",
                  "messages":[{"role":"USER","content":"x","images":["$image","file:///data/data/other/secret.png","content://evil/1"]}]}]}
            """.trimIndent()
            val decoded = ChatBackupCodec.decode(text) as BackupDecodeResult.Success
            val imported = ChatBackupCodec.toImports(decoded.file, now).single()
            assertThat(imported.messages.single().imageUris).containsExactly(image)
        }

        @Test
        fun `empty messages are dropped and missing message timestamps inherit the conversation`() {
            val text = """
                {"format":"warped.chats","schemaVersion":1,"conversations":[{"title":"T","providerType":"OPENAI","createdAt":1000,
                  "messages":[{"role":"USER","content":""},{"role":"USER","content":"kept"}]}]}
            """.trimIndent()
            val decoded = ChatBackupCodec.decode(text) as BackupDecodeResult.Success
            val imported = ChatBackupCodec.toImports(decoded.file, now).single()
            assertThat(imported.messages.single().content).isEqualTo("kept")
            assertThat(imported.messages.single().createdAt).isEqualTo(Instant.ofEpochMilli(1000))
            assertThat(imported.conversation.updatedAt).isEqualTo(Instant.ofEpochMilli(1000))
        }
    }

    @Nested
    inner class Markdown {
        @Test
        fun `markdown has title, role headers and omits reasoning`() {
            val md = ChatBackupCodec.toMarkdown(transcript(), exportedAt = now)
            assertThat(md).startsWith("# Trip planning\n")
            assertThat(md).contains("## User\n\nWhere to go?")
            assertThat(md).contains("## Assistant\n\nLisbon.")
            assertThat(md).contains("Model: llama3:8b")
            assertThat(md).contains("> **System prompt:** Be brief.")
            assertThat(md).contains("_[1 image attached]_")
            assertThat(md).doesNotContain("User wants a city.")
            assertThat(md).doesNotContain("base64")
        }

        @Test
        fun `markdown uses the supplied localized labels`() {
            val md = ChatBackupCodec.toMarkdown(
                transcript(),
                exportedAt = now,
                labels = MarkdownLabels(user = "Usuario", assistant = "Asistente"),
            )
            assertThat(md).contains("## Usuario")
            assertThat(md).contains("## Asistente")
        }
    }

    @Test
    fun `suggested file name strips path and reserved characters`() {
        assertThat(ChatBackupManager.suggestedFileName("a/b:c*?  d", "md")).isEqualTo("a b c d.md")
        assertThat(ChatBackupManager.suggestedFileName("   ", "json")).isEqualTo("warped-chat.json")
    }
}
