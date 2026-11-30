package com.warped.ui.chat

import androidx.annotation.StringRes
import com.warped.R

enum class SlashCommandId {
    IMAGE,
    TEMPLATES,
    SPEAK,
    MUSIC,
    VOICE,
    INSTRUCTIONS,
    NEW_CHAT,
    EXPORT,
}

data class SlashCommand(
    val id: SlashCommandId,
    val command: String,
    @param:StringRes val descriptionRes: Int,
)

/**
 * Pure matcher for in-chat `/` slash commands (ChatGPT / Claude / Slack style).
 * Returns matching commands only when the composer starts with `/` and has no
 * spaces yet (so once the user starts typing arguments after a command, the
 * popup stays out of their way).
 */
object SlashCommands {
    val all: List<SlashCommand> = listOf(
        SlashCommand(SlashCommandId.IMAGE, "/image", R.string.slash_cmd_image_desc),
        SlashCommand(SlashCommandId.TEMPLATES, "/templates", R.string.slash_cmd_templates_desc),
        SlashCommand(SlashCommandId.SPEAK, "/speak", R.string.slash_cmd_speak_desc),
        SlashCommand(SlashCommandId.MUSIC, "/music", R.string.slash_cmd_music_desc),
        SlashCommand(SlashCommandId.VOICE, "/voice", R.string.slash_cmd_voice_desc),
        SlashCommand(SlashCommandId.INSTRUCTIONS, "/instructions", R.string.slash_cmd_instructions_desc),
        SlashCommand(SlashCommandId.NEW_CHAT, "/new", R.string.slash_cmd_new_desc),
        SlashCommand(SlashCommandId.EXPORT, "/export", R.string.slash_cmd_export_desc),
    )

    fun match(
        input: String,
        imageSupported: Boolean = true,
        voiceSupported: Boolean = true,
        hasMessages: Boolean = true,
    ): List<SlashCommand> {
        if (!input.startsWith("/") || input.contains('\n') || input.contains(' ')) return emptyList()
        val query = input.lowercase()
        return all.filter { cmd ->
            val enabled = when (cmd.id) {
                SlashCommandId.IMAGE, SlashCommandId.TEMPLATES -> imageSupported
                SlashCommandId.SPEAK, SlashCommandId.MUSIC -> true
                SlashCommandId.VOICE -> voiceSupported
                SlashCommandId.EXPORT -> hasMessages
                SlashCommandId.INSTRUCTIONS, SlashCommandId.NEW_CHAT -> true
            }
            enabled && cmd.command.startsWith(query)
        }
    }
}
