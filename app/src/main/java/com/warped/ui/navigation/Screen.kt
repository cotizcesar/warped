package com.warped.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.serialization.Serializable

sealed interface Screen {
    @Serializable
    data object Chat : Screen

    @Serializable
    data class ChatDetail(val conversationId: Long) : Screen

    @Serializable
    data class NewChat(
        val newChat: Boolean = true,
        /** Quick access (widget / tile / shortcut): focus the input once it unlocks. */
        val focusInput: Boolean = false,
    ) : Screen

    @Serializable
    data object Selector : Screen

    @Serializable
    data object Models : Screen

    @Serializable
    data object Endpoints : Screen

    @Serializable
    data object HuggingFace : Screen

    @Serializable
    data object Presets : Screen

    @Serializable
    data object Settings : Screen

    @Serializable
    data object Imagine : Screen

    @Serializable
    data object Help : Screen

    @Serializable
    data object Wizard : Screen

    @Serializable
    data class WizardReview(val review: Boolean = false) : Screen

    @Serializable
    data object PromptLab : Screen

    @Serializable
    data object Benchmark : Screen

    @Serializable
    data object Library : Screen
}

val Screen.route: String
    get() = when (this) {
        Screen.Chat -> "chat"
        is Screen.ChatDetail -> "chat/$conversationId"
        is Screen.NewChat -> "chat?newChat=$newChat"
        Screen.Selector -> "selector"
        Screen.Models -> "models"
        Screen.Endpoints -> "endpoints"
        Screen.HuggingFace -> "huggingface"
        Screen.Presets -> "presets"
        Screen.Settings -> "settings"
        Screen.Imagine -> "imagine"
        Screen.Help -> "help"
        Screen.Wizard -> "wizard"
        is Screen.WizardReview -> "wizard?review=$review"
        Screen.PromptLab -> "promptlab"
        Screen.Benchmark -> "benchmark"
        Screen.Library -> "library"
    }

val Screen.label: String
    get() = when (this) {
        Screen.Chat -> "Chat"
        is Screen.ChatDetail -> "Chat"
        is Screen.NewChat -> "Chat"
        Screen.Selector -> "Models & Endpoints"
        Screen.Models -> "Models"
        Screen.Endpoints -> "Endpoints"
        Screen.HuggingFace -> "Model catalog"
        Screen.Presets -> "Presets"
        Screen.Settings -> "Settings"
        Screen.Imagine -> "Generate image"
        Screen.Help -> "Help"
        Screen.Wizard -> "Wizard"
        is Screen.WizardReview -> "Wizard"
        Screen.PromptLab -> "Prompt Lab"
        Screen.Benchmark -> "Benchmark"
        Screen.Library -> "Library"
    }

val Screen.icon: ImageVector
    get() = when (this) {
        Screen.Chat -> Icons.AutoMirrored.Filled.Chat
        is Screen.ChatDetail -> Icons.AutoMirrored.Filled.Chat
        is Screen.NewChat -> Icons.AutoMirrored.Filled.Chat
        Screen.Selector -> Icons.Filled.Dns
        Screen.Models -> Icons.Filled.Memory
        Screen.Endpoints -> Icons.Filled.Dns
        Screen.HuggingFace -> Icons.Filled.Download
        Screen.Presets -> Icons.Filled.Settings
        Screen.Settings -> Icons.Filled.Settings
        Screen.Imagine -> Icons.Filled.AutoAwesome
        Screen.Help -> Icons.Filled.Info
        Screen.Wizard -> Icons.Filled.Explore
        is Screen.WizardReview -> Icons.Filled.Explore
        Screen.PromptLab -> Icons.Filled.Science
        Screen.Benchmark -> Icons.Filled.Science
        Screen.Library -> Icons.AutoMirrored.Filled.LibraryBooks
    }
