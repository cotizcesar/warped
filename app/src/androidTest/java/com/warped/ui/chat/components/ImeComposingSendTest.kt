package com.warped.ui.chat.components

import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.warped.ui.theme.WarpedTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Reproduces the Gboard "composing word comes back after Send" bug through
 * the same InputConnection calls a real IME makes: compose a word, tap
 * Send (the chat clears the composer via an external write), then the IME
 * finishes its now-stale composition. The composer must stay empty.
 */
class ImeComposingSendTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var text by mutableStateOf("")
    private var generation by mutableLongStateOf(0L)
    private var sent = ""

    private fun setContent() {
        rule.setContent {
            WarpedTheme {
                ChatInputBar(
                    text = text,
                    textGeneration = generation,
                    isGenerating = false,
                    canSend = true,
                    onTextChange = { text = it },
                    // Mirrors ChatViewModel: send captures the text, then clears
                    // the composer through an external write (stamp bump).
                    onSend = {
                        sent = text
                        text = ""
                        generation++
                    },
                    onStop = {},
                )
            }
        }
    }

    /** The IME-facing connection of the focused Compose view. */
    private fun inputConnection(): InputConnection {
        var ic: InputConnection? = null
        rule.runOnIdle {
            fun find(v: View): View? =
                if (v.onCheckIsTextEditor() && v.isFocused) v
                else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
            val root = rule.activity.window.decorView
            val editor = requireNotNull(find(root)) { "no focused text editor view" }
            ic = editor.onCreateInputConnection(EditorInfo())
        }
        return requireNotNull(ic) { "focused view returned no InputConnection" }
    }

    @Test
    fun composing_word_is_not_reinserted_after_send() {
        setContent()
        rule.onNode(hasSetTextAction()).performClick()
        val ic = inputConnection()

        rule.runOnIdle { ic.setComposingText("hola", 1) }
        rule.runOnIdle { assertEquals("hola", text) }

        rule.onNodeWithContentDescription("Send").performClick()
        rule.runOnIdle { assertEquals("hola", sent) }

        // What Gboard does next with the composition it still holds.
        rule.runOnIdle { ic.finishComposingText() }
        rule.waitForIdle()
        rule.runOnIdle { assertEquals("composer must stay empty after send", "", text) }
    }
}
