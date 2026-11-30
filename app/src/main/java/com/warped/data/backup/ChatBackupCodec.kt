package com.warped.data.backup

import com.warped.data.local.db.entity.toGroundedSourceStatusSafe
import com.warped.data.local.db.entity.toRoleSafe
import com.warped.data.local.db.entity.toStorage
import com.warped.domain.model.ChatMessage
import com.warped.domain.model.Conversation
import com.warped.domain.model.ConversationTranscript
import com.warped.domain.model.GroundedSource
import com.warped.domain.model.ProviderType
import com.warped.domain.model.Role
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

// ---------------------------------------------------------------------------
// Wire format (schema v1). Every field has a default so older/newer files
// with missing or extra keys still decode (ignoreUnknownKeys below).
// Timestamps are epoch millis — exact round-trip with the Room columns.
// ---------------------------------------------------------------------------

@Serializable
data class ChatBackupFile(
    val format: String = "",
    val schemaVersion: Int = 0,
    val exportedAt: Long = 0,
    val appVersion: String? = null,
    val conversations: List<BackupConversation> = emptyList(),
)

@Serializable
data class BackupConversation(
    val title: String = "",
    val providerType: String = "",
    val endpointId: Long = 0,
    val modelId: String? = null,
    val systemPrompt: String? = null,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val webOverride: Boolean? = null,
    val messages: List<BackupMessage> = emptyList(),
)

@Serializable
data class BackupMessage(
    val role: String = "",
    val content: String = "",
    val tokenCount: Int = 0,
    val createdAt: Long = 0,
    val reasoning: String? = null,
    val stats: String? = null,
    val transcript: String? = null,
    val audioDurationMs: Long = 0,
    /** Base64 `data:image/...` URLs; only present when exported with images. */
    val images: List<String> = emptyList(),
    val sources: List<BackupSource> = emptyList(),
)

@Serializable
data class BackupSource(
    val url: String = "",
    val status: String = "ok",
    val extractedText: String? = null,
    val ogTitle: String? = null,
    val ogDescription: String? = null,
    val ogImageUrl: String? = null,
    val snippet: String? = null,
)

enum class BackupError {
    /** Not valid JSON / wrong shape. */
    MALFORMED,

    /** Valid JSON but not a Warped chat backup. */
    NOT_A_BACKUP,

    /** Written by a newer app with a schema this build cannot read. */
    UNSUPPORTED_VERSION,

    /** File exceeds the safe read limit. */
    TOO_LARGE,
}

sealed interface BackupDecodeResult {
    data class Success(val file: ChatBackupFile) : BackupDecodeResult
    data class Failure(val error: BackupError) : BackupDecodeResult
}

/** Localized role headers for the Markdown export (English defaults for tests). */
data class MarkdownLabels(
    val user: String = "User",
    val assistant: String = "Assistant",
    val system: String = "System",
    val tool: String = "Tool",
    val systemPrompt: String = "System prompt",
    val model: String = "Model",
    val exported: String = "Exported",
    val imagesAttached: (Int) -> String = { n -> if (n == 1) "1 image attached" else "$n images attached" },
)

/**
 * Pure (Android-free) chat export/import format. JSON is lossless for the
 * persisted message fields; Markdown is a human-readable transcript that
 * omits reasoning. Import mapping is additive: every conversation is mapped
 * with id 0 so the repository always inserts new rows.
 */
object ChatBackupCodec {
    const val FORMAT = "warped.chats"
    const val SCHEMA_VERSION = 1

    /** Hard cap on backup bytes read into memory (low-RAM devices). */
    const val MAX_BACKUP_BYTES: Long = 32L * 1024 * 1024

    private const val MAX_TITLE_CHARS = 200
    private const val DATA_IMAGE_PREFIX = "data:image/"

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
        coerceInputValues = true
    }

    private val prettyJson = Json(json) { prettyPrint = true }

    // ----------------------------------------------------------------- export

    fun toBackupFile(
        transcripts: List<ConversationTranscript>,
        includeImages: Boolean,
        exportedAt: Instant,
        appVersion: String? = null,
    ): ChatBackupFile = ChatBackupFile(
        format = FORMAT,
        schemaVersion = SCHEMA_VERSION,
        exportedAt = exportedAt.toEpochMilli(),
        appVersion = appVersion,
        conversations = transcripts.map { it.toBackup(includeImages) },
    )

    fun encode(file: ChatBackupFile, pretty: Boolean = true): String =
        (if (pretty) prettyJson else json).encodeToString(ChatBackupFile.serializer(), file)

    private fun ConversationTranscript.toBackup(includeImages: Boolean) = BackupConversation(
        title = conversation.title,
        providerType = conversation.providerType.name,
        endpointId = conversation.endpointId,
        modelId = conversation.modelId,
        systemPrompt = conversation.systemPrompt,
        createdAt = conversation.createdAt.toEpochMilli(),
        updatedAt = conversation.updatedAt.toEpochMilli(),
        webOverride = conversation.webOverride,
        messages = messages.map { it.toBackup(includeImages) },
    )

    private fun ChatMessage.toBackup(includeImages: Boolean) = BackupMessage(
        role = role.name,
        content = content,
        tokenCount = tokenCount,
        createdAt = createdAt.toEpochMilli(),
        reasoning = reasoning,
        stats = stats,
        transcript = transcript,
        audioDurationMs = audioDurationMs,
        images = if (includeImages) imageUris else emptyList(),
        sources = groundedSourceDetails.map { src ->
            BackupSource(
                url = src.url,
                status = src.status.toStorage(),
                extractedText = src.extractedText,
                ogTitle = src.ogTitle,
                ogDescription = src.ogDescription,
                ogImageUrl = src.ogImageUrl,
                snippet = src.snippet,
            )
        },
    )

    // ----------------------------------------------------------------- import

    private fun isSafeSourceUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("doc:", ignoreCase = true)
    }

    private fun safeHttpUrlOrNull(url: String?): String? {
        val trimmed = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return trimmed.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }
    }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    fun encodeToStream(file: ChatBackupFile, output: java.io.OutputStream) {
        kotlinx.serialization.json.Json.encodeToStream(ChatBackupFile.serializer(), file, output)
    }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    fun decodeFromStream(input: java.io.InputStream): BackupDecodeResult {
        val file = try {
            json.decodeFromStream(ChatBackupFile.serializer(), input)
        } catch (_: SerializationException) {
            return BackupDecodeResult.Failure(BackupError.MALFORMED)
        } catch (_: IllegalArgumentException) {
            return BackupDecodeResult.Failure(BackupError.MALFORMED)
        }
        if (file.format != FORMAT) return BackupDecodeResult.Failure(BackupError.NOT_A_BACKUP)
        if (file.schemaVersion < 1) return BackupDecodeResult.Failure(BackupError.NOT_A_BACKUP)
        if (file.schemaVersion > SCHEMA_VERSION) return BackupDecodeResult.Failure(BackupError.UNSUPPORTED_VERSION)
        return BackupDecodeResult.Success(file)
    }

    fun decode(text: String): BackupDecodeResult {
        val file = try {
            json.decodeFromString(ChatBackupFile.serializer(), text)
        } catch (_: SerializationException) {
            return BackupDecodeResult.Failure(BackupError.MALFORMED)
        } catch (_: IllegalArgumentException) {
            return BackupDecodeResult.Failure(BackupError.MALFORMED)
        }
        if (file.format != FORMAT) return BackupDecodeResult.Failure(BackupError.NOT_A_BACKUP)
        if (file.schemaVersion < 1) return BackupDecodeResult.Failure(BackupError.NOT_A_BACKUP)
        if (file.schemaVersion > SCHEMA_VERSION) return BackupDecodeResult.Failure(BackupError.UNSUPPORTED_VERSION)
        return BackupDecodeResult.Success(file)
    }

    /**
     * Maps a decoded file to new-row transcripts. Untrusted input is
     * normalized: unknown roles/providers/statuses degrade safely, blank
     * titles get [fallbackTitle], missing timestamps use [now], and only
     * inline `data:image/` URLs are accepted as images (never file:// or
     * content:// pointers into another app's storage).
     */
    fun toImports(
        file: ChatBackupFile,
        now: Instant,
        fallbackTitle: String = "Imported chat",
    ): List<ConversationTranscript> = file.conversations.map { c ->
        val provider = c.providerType.toProviderTypeOrNull()
        val created = c.createdAt.toInstantOr(now)
        val updated = c.updatedAt.toInstantOr(created)
        ConversationTranscript(
            conversation = Conversation(
                id = 0,
                title = c.title.trim().take(MAX_TITLE_CHARS).ifBlank { fallbackTitle },
                // Unknown provider: import unbound so the user picks a model on first send.
                providerType = provider ?: ProviderType.LITE_RT_LM,
                endpointId = if (provider == null) 0 else c.endpointId,
                modelId = if (provider == null) null else c.modelId?.takeIf { it.isNotBlank() },
                systemPrompt = c.systemPrompt?.trim()?.takeIf { it.isNotEmpty() },
                createdAt = created,
                updatedAt = updated,
                webOverride = c.webOverride,
            ),
            messages = c.messages
                .filter { it.content.isNotEmpty() || it.images.isNotEmpty() || !it.transcript.isNullOrEmpty() }
                .map { m ->
                    val details = m.sources.filter { isSafeSourceUrl(it.url) }.map { s ->
                        GroundedSource(
                            url = s.url.trim(),
                            extractedText = s.extractedText,
                            status = s.status.toGroundedSourceStatusSafe(),
                            ogTitle = s.ogTitle,
                            ogDescription = s.ogDescription,
                            ogImageUrl = safeHttpUrlOrNull(s.ogImageUrl),
                            snippet = s.snippet,
                        )
                    }
                    ChatMessage(
                        role = m.role.toRoleSafe(),
                        content = m.content,
                        tokenCount = m.tokenCount.coerceAtLeast(0),
                        createdAt = m.createdAt.toInstantOr(created),
                        reasoning = m.reasoning,
                        stats = m.stats,
                        imageUris = m.images.filter { it.startsWith(DATA_IMAGE_PREFIX) },
                        groundedSources = details.map { it.url },
                        groundedSourceDetails = details,
                        audioDurationMs = m.audioDurationMs.coerceAtLeast(0),
                        transcript = m.transcript,
                    )
                },
        )
    }

    // --------------------------------------------------------------- markdown

    fun toMarkdown(
        transcript: ConversationTranscript,
        exportedAt: Instant,
        labels: MarkdownLabels = MarkdownLabels(),
        zone: ZoneId = ZoneOffset.UTC,
    ): String = buildString {
        val conv = transcript.conversation
        append("# ").append(conv.title.ifBlank { "Chat" }.replace('\n', ' ')).append("\n\n")
        val meta = buildList {
            conv.modelId?.takeIf { it.isNotBlank() }?.let { add("${labels.model}: $it") }
            add("${labels.exported}: ${MINUTES.withZone(zone).format(exportedAt)}")
        }
        append("_").append(meta.joinToString(" · ")).append("_\n")
        conv.systemPrompt?.takeIf { it.isNotBlank() }?.let { prompt ->
            append("\n> **").append(labels.systemPrompt).append(":** ")
            append(prompt.trim().replace("\n", "\n> ")).append('\n')
        }
        for (msg in transcript.messages) {
            val header = when (msg.role) {
                Role.USER -> labels.user
                Role.ASSISTANT -> labels.assistant
                Role.SYSTEM -> labels.system
                Role.TOOL -> labels.tool
            }
            val body = msg.content.ifEmpty { msg.transcript.orEmpty() }.trim()
            append("\n## ").append(header).append("\n\n")
            if (body.isNotEmpty()) append(body).append('\n')
            if (msg.imageUris.isNotEmpty()) {
                if (body.isNotEmpty()) append('\n')
                append("_[").append(labels.imagesAttached(msg.imageUris.size)).append("]_\n")
            }
        }
    }

    private val MINUTES: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

    private fun String.toProviderTypeOrNull(): ProviderType? =
        ProviderType.entries.firstOrNull { it.name == this }

    private fun Long.toInstantOr(fallback: Instant): Instant =
        if (this > 0) Instant.ofEpochMilli(this) else fallback
}
