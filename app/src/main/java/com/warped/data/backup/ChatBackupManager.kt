package com.warped.data.backup

import android.content.Context
import android.net.Uri
import com.warped.BuildConfig
import com.warped.R
import com.warped.domain.model.ConversationTranscript
import com.warped.domain.repository.ChatRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** Single-chat export formats. */
enum class ChatExportFormat(val extension: String, val mimeType: String) {
    MARKDOWN("md", "text/markdown"),
    JSON("json", "application/json"),
    JSON_WITH_IMAGES("json", "application/json"),
}

sealed interface BackupOutcome {
    data class Exported(val conversations: Int) : BackupOutcome
    data class Imported(val conversations: Int) : BackupOutcome
    data class Failed(val error: BackupError?) : BackupOutcome
}

/**
 * Android glue for chat export / backup: reads the repository, formats via
 * the pure [ChatBackupCodec], and streams to / from Storage Access Framework
 * URIs. All work runs on [Dispatchers.IO]; never throws to the caller.
 */
@Singleton
class ChatBackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val chatRepository: ChatRepository,
) {

    /** Markdown transcript of one chat (share sheet / export), or null if gone. */
    suspend fun conversationMarkdown(conversationId: Long): String? = withContext(Dispatchers.IO) {
        try {
            chatRepository.exportConversation(conversationId)?.let(::markdownOf)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "ChatBackup: markdown export failed")
            null
        }
    }

    suspend fun exportConversation(
        uri: Uri,
        conversationId: Long,
        format: ChatExportFormat,
    ): BackupOutcome = withContext(Dispatchers.IO) {
        try {
            val transcript = chatRepository.exportConversation(conversationId)
                ?: return@withContext BackupOutcome.Failed(null)
            when (format) {
                ChatExportFormat.MARKDOWN -> writeText(uri, markdownOf(transcript))
                ChatExportFormat.JSON -> writeBackupStream(uri, listOf(transcript), includeImages = false)
                ChatExportFormat.JSON_WITH_IMAGES -> writeBackupStream(uri, listOf(transcript), includeImages = true)
            }
            BackupOutcome.Exported(1)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "ChatBackup: export of conversation failed")
            BackupOutcome.Failed(null)
        }
    }

    suspend fun backupAll(uri: Uri, includeImages: Boolean): BackupOutcome = withContext(Dispatchers.IO) {
        try {
            val all = chatRepository.exportAllConversations()
            writeBackupStream(uri, all, includeImages)
            BackupOutcome.Exported(all.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "ChatBackup: full backup failed")
            BackupOutcome.Failed(null)
        }
    }

    suspend fun restore(uri: Uri): BackupOutcome = withContext(Dispatchers.IO) {
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Cannot open $uri for reading")
            val decoded = input.use { raw ->
                val bounded = BoundedInputStream(raw, ChatBackupCodec.MAX_BACKUP_BYTES)
                try {
                    ChatBackupCodec.decodeFromStream(bounded)
                } catch (_: SizeLimitExceededException) {
                    return@withContext BackupOutcome.Failed(BackupError.TOO_LARGE)
                }
            }
            when (decoded) {
                is BackupDecodeResult.Failure -> BackupOutcome.Failed(decoded.error)
                is BackupDecodeResult.Success -> {
                    val imports = ChatBackupCodec.toImports(
                        decoded.file,
                        now = Instant.now(),
                        fallbackTitle = context.getString(R.string.backup_imported_chat_title),
                    )
                    BackupOutcome.Imported(chatRepository.importConversations(imports))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "ChatBackup: restore failed")
            BackupOutcome.Failed(null)
        }
    }

    private fun markdownOf(transcript: ConversationTranscript): String =
        ChatBackupCodec.toMarkdown(
            transcript,
            exportedAt = Instant.now(),
            labels = MarkdownLabels(
                user = context.getString(R.string.export_md_user),
                assistant = context.getString(R.string.export_md_assistant),
                system = context.getString(R.string.export_md_system),
                tool = context.getString(R.string.export_md_tool),
                systemPrompt = context.getString(R.string.system_prompt_title),
                model = context.getString(R.string.export_md_model),
                exported = context.getString(R.string.export_md_exported),
                imagesAttached = { n -> context.resources.getQuantityString(R.plurals.export_md_images, n, n) },
            ),
            zone = ZoneId.systemDefault(),
        )

    private fun writeBackupStream(uri: Uri, transcripts: List<ConversationTranscript>, includeImages: Boolean) {
        val file = ChatBackupCodec.toBackupFile(
            transcripts,
            includeImages = includeImages,
            exportedAt = Instant.now(),
            appVersion = BuildConfig.VERSION_NAME,
        )
        val out = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IOException("Cannot open $uri for writing")
        out.buffered().use { ChatBackupCodec.encodeToStream(file, it) }
    }

    private fun writeText(uri: Uri, text: String) {
        // "wt" truncates when the provider reuses an existing document.
        val out = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IOException("Cannot open $uri for writing")
        out.bufferedWriter(Charsets.UTF_8).use { it.write(text) }
    }

    private class SizeLimitExceededException : IOException("Backup exceeds size limit")

    private class BoundedInputStream(
        private val delegate: java.io.InputStream,
        private val maxBytes: Long,
    ) : java.io.InputStream() {
        private var readSoFar = 0L

        override fun read(): Int {
            val b = delegate.read()
            if (b >= 0 && ++readSoFar > maxBytes) throw SizeLimitExceededException()
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = delegate.read(b, off, len)
            if (n > 0) {
                readSoFar += n
                if (readSoFar > maxBytes) throw SizeLimitExceededException()
            }
            return n
        }
    }

    companion object {
        /** Filesystem-safe document name for the SAF create dialog. */
        fun suggestedFileName(title: String, extension: String): String {
            val base = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ")
                .trim().replace(Regex("\\s+"), " ").take(60).ifBlank { "warped-chat" }
            return "$base.$extension"
        }
    }
}
