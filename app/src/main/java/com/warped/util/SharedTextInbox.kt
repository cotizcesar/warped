package com.warped.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Hand-off for text shared INTO Warped from other apps (ACTION_SEND
 * text/plain, and the PROCESS_TEXT selection menu). The Activity offers it;
 * the chat consumes it once into the input box as a draft — never auto-sent.
 */
@Singleton
class SharedTextInbox @Inject constructor() {
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun offer(text: String?) {
        val clean = text?.trim()?.take(MAX_CHARS)
        if (!clean.isNullOrEmpty()) _pending.value = clean
    }

    /** Clears only if [text] is still the pending value (no lost newer share). */
    fun consume(text: String) {
        _pending.compareAndSet(text, null)
    }

    private companion object {
        /** Large pastes belong in document attachments, not the input box. */
        const val MAX_CHARS = 20_000
    }
}
