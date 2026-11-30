package com.warped.ui.navigation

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
        /** Keep the already-selected local/remote model (e.g. "Use in chat" from Selector). */
        val preserveSelection: Boolean = false,
    ) : Screen

    @Serializable
    data class Selector(val initialTab: Int = 0) : Screen

    @Serializable
    data object HuggingFace : Screen

    @Serializable
    data object Presets : Screen

    @Serializable
    data object Settings : Screen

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
