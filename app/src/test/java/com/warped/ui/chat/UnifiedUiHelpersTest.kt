package com.warped.ui.chat

import com.warped.R
import com.warped.domain.model.Conversation
import com.warped.domain.model.ProviderType
import com.warped.ui.chat.components.splitGeneratedImageCaption
import com.warped.ui.chat.voice.LiveVoicePhase
import com.warped.ui.chat.voice.formatLiveSpeechRate
import com.warped.ui.chat.voice.resolveLiveVoicePhase
import com.warped.ui.navigation.groupConversationsForDrawer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class UnifiedUiHelpersTest {

    @Test
    fun `splitGeneratedImageCaption separates caption and prompt block`() {
        val raw = "Generated image: Neon cyberpunk\n\nPrompt: cinematic cyberpunk alley, amber & teal lights"
        val (caption, prompt) = splitGeneratedImageCaption(raw)
        assertEquals("Generated image: Neon cyberpunk", caption)
        assertEquals("cinematic cyberpunk alley, amber & teal lights", prompt)
    }

    @Test
    fun `splitGeneratedImageCaption leaves normal assistant text untouched`() {
        val raw = "Here is a normal explanation without an image prompt."
        val (caption, prompt) = splitGeneratedImageCaption(raw)
        assertEquals(raw, caption)
        assertNull(prompt)
    }

    @Test
    fun `slash commands match prefixes and hide on spaces or non-slash`() {
        assertTrue(SlashCommands.match("hello").isEmpty())
        assertTrue(SlashCommands.match("/image a cat").isEmpty())

        val all = SlashCommands.match("/")
        assertEquals(6, all.size)

        val img = SlashCommands.match("/im")
        assertEquals(listOf(SlashCommandId.IMAGE), img.map { it.id })

        val noImg = SlashCommands.match("/", imageSupported = false, voiceSupported = false, hasMessages = false)
        assertEquals(listOf(SlashCommandId.INSTRUCTIONS, SlashCommandId.NEW_CHAT), noImg.map { it.id })
    }

    @Test
    fun `groupConversationsForDrawer groups into Pinned, Today, Yesterday, Week, and Older`() {
        val zone = ZoneOffset.UTC
        val today = LocalDate.of(2026, 11, 29)
        fun conv(id: Long, daysAgo: Long) = Conversation(
            id = id,
            title = "Chat $id",
            providerType = ProviderType.LITE_RT_LM,
            endpointId = 0L,
            createdAt = today.minusDays(daysAgo).atStartOfDay(zone).toInstant(),
            updatedAt = today.minusDays(daysAgo).atStartOfDay(zone).toInstant(),
        )

        val list = listOf(
            conv(1, 0),   // Today
            conv(2, 1),   // Yesterday
            conv(3, 4),   // Previous 7 days
            conv(4, 20),  // Older (pinned!)
            conv(5, 30),  // Older
        )

        val groups = groupConversationsForDrawer(
            conversations = list,
            pinnedIds = setOf(4L),
            isSearching = false,
            today = today,
            zone = zone,
        )

        assertEquals(
            listOf(
                R.string.drawer_group_pinned to listOf(4L),
                R.string.drawer_group_today to listOf(1L),
                R.string.drawer_group_yesterday to listOf(2L),
                R.string.drawer_group_week to listOf(3L),
                R.string.drawer_group_older to listOf(5L),
            ),
            groups.map { (res, items) -> res to items.map { it.id } }
        )

        val searching = groupConversationsForDrawer(list, setOf(4L), isSearching = true, today = today, zone = zone)
        assertEquals(1, searching.size)
        assertNull(searching.first().first)
        assertEquals(5, searching.first().second.size)
    }

    @Test
    fun `resolveLiveVoicePhase follows Thinking over Speaking over Paused over Listening`() {
        assertEquals(
            LiveVoicePhase.THINKING,
            resolveLiveVoicePhase(isPaused = true, isGenerating = true, isCreatingImage = false, isSpeaking = true, isListening = true),
        )
        assertEquals(
            LiveVoicePhase.THINKING,
            resolveLiveVoicePhase(isPaused = false, isGenerating = false, isCreatingImage = true, isSpeaking = false, isListening = false),
        )
        assertEquals(
            LiveVoicePhase.SPEAKING,
            resolveLiveVoicePhase(isPaused = true, isGenerating = false, isCreatingImage = false, isSpeaking = true, isListening = false),
        )
        assertEquals(
            LiveVoicePhase.PAUSED,
            resolveLiveVoicePhase(isPaused = true, isGenerating = false, isCreatingImage = false, isSpeaking = false, isListening = true),
        )
        assertEquals(
            LiveVoicePhase.LISTENING,
            resolveLiveVoicePhase(isPaused = false, isGenerating = false, isCreatingImage = false, isSpeaking = false, isListening = true),
        )
        assertEquals(
            LiveVoicePhase.IDLE,
            resolveLiveVoicePhase(isPaused = false, isGenerating = false, isCreatingImage = false, isSpeaking = false, isListening = false),
        )
    }

    @Test
    fun `formatLiveSpeechRate formats tenths cleanly and keeps hundredths when needed`() {
        assertEquals("0.9", formatLiveSpeechRate(0.9f))
        assertEquals("1.0", formatLiveSpeechRate(1.0f))
        assertEquals("1.15", formatLiveSpeechRate(1.15f))
        assertEquals("1.3", formatLiveSpeechRate(1.3f))
        assertEquals("1.5", formatLiveSpeechRate(1.5f))
    }
}
