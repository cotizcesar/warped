package com.warped.domain.model

/**
 * Sliding context window for stateful on-device engines.
 *
 * The native conversation accumulates every turn in its KV cache; with no
 * management, long chats eventually overflow the engine context (hard
 * error) — and on low-RAM devices the context is deliberately capped. This
 * keeps the engine content under budget with hysteresis: only when the
 * estimate passes [HIGH_WATER] of the budget is the conversation rebuilt
 * from the newest messages filling at most [LOW_WATER]. Between rebuilds
 * the native conversation is reused (no re-prefill per turn).
 *
 * Token counts are estimates (no tokenizer is exposed by the engine):
 * ~3 chars/token is conservative for Latin-script languages, plus a fixed
 * cost per carried image. Pure — unit-tested.
 */
object ContextWindow {
    const val HIGH_WATER = 0.75
    const val LOW_WATER = 0.40
    private const val CHARS_PER_TOKEN = 3
    private const val TOKENS_PER_IMAGE = 260
    private const val TOKENS_PER_MESSAGE_OVERHEAD = 4
    private const val MIN_INPUT_BUDGET = 256

    /**
     * Only USER images reach the engine (attachments carried as vision input);
     * images on ASSISTANT turns (locally generated pictures) are display-only
     * and never sent, so they cost nothing here.
     */
    fun estimateTokens(message: ChatMessage): Int =
        message.content.length / CHARS_PER_TOKEN +
            (if (message.role == Role.USER) message.imageUris.size * TOKENS_PER_IMAGE else 0) +
            TOKENS_PER_MESSAGE_OVERHEAD

    fun estimateTokens(messages: List<ChatMessage>): Int = messages.sumOf { estimateTokens(it) }

    /** Tokens available for history + the new prompt: context minus the reply budget. */
    fun inputBudget(contextSize: Int, maxOutputTokens: Int): Int =
        (contextSize - maxOutputTokens.coerceAtMost(contextSize / 2)).coerceAtLeast(MIN_INPUT_BUDGET)

    /**
     * Index (into [messages]) of the first message to keep so the kept tail
     * fits in [targetTokens]. SYSTEM messages are excluded from the count —
     * callers re-prepend them. The LAST message (the current prompt) is
     * always kept, even when it alone exceeds the target.
     */
    fun startIndexFor(messages: List<ChatMessage>, targetTokens: Int): Int {
        if (messages.isEmpty()) return 0
        var used = 0
        var start = messages.size - 1
        used += estimateTokens(messages[start])
        var i = start - 1
        while (i >= 0) {
            val m = messages[i]
            if (m.role != Role.SYSTEM) {
                val cost = estimateTokens(m)
                if (used + cost > targetTokens) break
                used += cost
            }
            start = i
            i--
        }
        // Never start on an assistant reply without its user turn.
        while (start < messages.size - 1 && messages[start].role == Role.ASSISTANT) start++
        return start
    }

    /** Messages to send: SYSTEM messages before [start] are always kept, then the tail. */
    fun window(messages: List<ChatMessage>, start: Int): List<ChatMessage> {
        if (start <= 0) return messages
        val systems = messages.take(start).filter { it.role == Role.SYSTEM }
        return systems + messages.drop(start)
    }
}
