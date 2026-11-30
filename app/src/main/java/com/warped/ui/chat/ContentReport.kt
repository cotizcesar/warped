package com.warped.ui.chat

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.warped.BuildConfig

/**
 * Google Play "AI-generated content" policy: users must be able to report
 * offensive AI output from inside the app. Reports are composed as an email
 * to the developer (BuildConfig.SUPPORT_EMAIL) — or, when no address is
 * configured, handed to the share sheet. Nothing is sent automatically.
 */
object ContentReport {
    enum class Reason { HARMFUL, SEXUAL, HATE, MISINFORMATION, OTHER }

    /** Pure body builder (unit-tested). Message text is capped to keep emails sane. */
    fun buildBody(reason: Reason, comment: String, model: String?, message: String, appVersion: String): String =
        buildString {
            appendLine("Reason: ${reason.name}")
            if (comment.isNotBlank()) appendLine("Comment: ${comment.trim().take(1_000)}")
            appendLine("Model: ${model ?: "unknown"}")
            appendLine("App version: $appVersion")
            appendLine()
            appendLine("Reported AI output:")
            append(message.take(MAX_MESSAGE_CHARS))
            if (message.length > MAX_MESSAGE_CHARS) append("…")
        }

    fun open(context: Context, reason: Reason, comment: String, model: String?, message: String) {
        val subject = "Warped content report (${reason.name})"
        val body = buildBody(reason, comment, model, message, BuildConfig.VERSION_NAME)
        val email = BuildConfig.SUPPORT_EMAIL
        val intent = if (email.isNotBlank()) {
            Intent(Intent.ACTION_SENDTO, "mailto:".toUri()).apply {
                putExtra(Intent.EXTRA_EMAIL, arrayOf(email))
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, body)
            }
        } else {
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, subject)
                    putExtra(Intent.EXTRA_TEXT, body)
                },
                subject
            )
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    private const val MAX_MESSAGE_CHARS = 2_000
}
