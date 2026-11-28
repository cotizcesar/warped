package com.warped.ui.chat.components

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * True when the chat was opened from a quick-access surface (home-screen
 * widget, Quick Settings tile, app shortcut): [ChatInputBar] focuses its
 * field and raises the keyboard once, as soon as the input unlocks.
 * Normal navigation leaves it false, so entering a chat never pops the
 * keyboard uninvited.
 */
val LocalInputAutoFocus = staticCompositionLocalOf { false }
