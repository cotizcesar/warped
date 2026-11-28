package com.warped.domain.model

/**
 * A conversation together with its messages, used by chat export/import.
 * For imports [conversation].id is ignored: rows are always inserted as new
 * conversations (additive restore, never an overwrite).
 */
data class ConversationTranscript(
    val conversation: Conversation,
    val messages: List<ChatMessage>,
)
