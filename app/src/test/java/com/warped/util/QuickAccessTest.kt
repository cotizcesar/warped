package com.warped.util

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class QuickAccessTest {

    @Test
    fun `parse maps the explicit actions and ignores everything else`() {
        assertThat(QuickAccessIntents.parse("com.warped.action.NEW_CHAT", false, false))
            .isEqualTo(QuickAccessAction.NEW_CHAT)
        assertThat(QuickAccessIntents.parse("com.warped.action.OPEN_LAST_CHAT", false, false))
            .isEqualTo(QuickAccessAction.OPEN_LAST_CHAT)
        assertThat(QuickAccessIntents.parse("android.intent.action.MAIN", false, false)).isNull()
        assertThat(QuickAccessIntents.parse("android.intent.action.SEND", false, false)).isNull()
        assertThat(QuickAccessIntents.parse(null, false, false)).isNull()
    }

    @Test
    fun `relaunch from recents or a restored activity never re-navigates`() {
        assertThat(QuickAccessIntents.parse(QuickAccessIntents.ACTION_NEW_CHAT, true, false)).isNull()
        assertThat(QuickAccessIntents.parse(QuickAccessIntents.ACTION_OPEN_LAST_CHAT, false, true)).isNull()
    }

    @Test
    fun `action strings round-trip through parse`() {
        QuickAccessAction.entries.forEach { action ->
            assertThat(QuickAccessIntents.parse(QuickAccessIntents.actionString(action), false, false))
                .isEqualTo(action)
        }
    }

    @Test
    fun `new chat always resolves to a new chat without touching storage`() = runTest {
        val destination = QuickAccessRouter.resolve(
            action = QuickAccessAction.NEW_CHAT,
            lastConversationId = { error("must not read last conversation") },
            conversationExists = { error("must not query conversations") },
        )
        assertThat(destination).isEqualTo(QuickAccessDestination.NewChat)
    }

    @Test
    fun `last chat opens the remembered conversation when it still exists`() = runTest {
        val destination = QuickAccessRouter.resolve(
            action = QuickAccessAction.OPEN_LAST_CHAT,
            lastConversationId = { 42L },
            conversationExists = { it == 42L },
        )
        assertThat(destination).isEqualTo(QuickAccessDestination.Conversation(42L))
    }

    @Test
    fun `last chat falls back to a new chat when none is remembered or it was deleted`() = runTest {
        val none = QuickAccessRouter.resolve(
            action = QuickAccessAction.OPEN_LAST_CHAT,
            lastConversationId = { 0L },
            conversationExists = { error("must not query an invalid id") },
        )
        assertThat(none).isEqualTo(QuickAccessDestination.NewChat)

        val deleted = QuickAccessRouter.resolve(
            action = QuickAccessAction.OPEN_LAST_CHAT,
            lastConversationId = { 7L },
            conversationExists = { false },
        )
        assertThat(deleted).isEqualTo(QuickAccessDestination.NewChat)
    }

    @Test
    fun `inbox gives each tap a distinct request and consume never drops a newer one`() {
        val inbox = QuickAccessInbox()
        inbox.offer(null)
        assertThat(inbox.pending.value).isNull()

        inbox.offer(QuickAccessAction.NEW_CHAT)
        val first = inbox.pending.value!!
        inbox.offer(QuickAccessAction.NEW_CHAT)
        val second = inbox.pending.value!!
        assertThat(second).isNotEqualTo(first)
        assertThat(second.action).isEqualTo(QuickAccessAction.NEW_CHAT)

        inbox.consume(first) // stale consume
        assertThat(inbox.pending.value).isEqualTo(second)
        inbox.consume(second)
        assertThat(inbox.pending.value).isNull()
    }
}
