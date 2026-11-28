package com.warped.util

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Read-aloud for assistant replies via the platform TextToSpeech engine:
 * offline-capable, zero extra RAM next to the model (the system engine runs
 * out of process). Created lazily on first use and released by [shutdown]
 * so 2 GB phones pay nothing until the user taps the speaker.
 */
@Singleton
class SpeechReader @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: Pair<String, String>? = null

    private val _speakingId = MutableStateFlow<String?>(null)
    /** Id of the message being read, or null. */
    val speakingId: StateFlow<String?> = _speakingId.asStateFlow()

    /** Toggle: reads [text] for [id], or stops if that message is already playing. */
    fun toggle(id: String, text: String) {
        if (_speakingId.value == id) {
            stop()
            return
        }
        val clean = MarkdownStripper.toSpeech(text)
        if (clean.isBlank()) return
        _speakingId.value = id
        val engine = tts
        if (engine != null && ready) {
            speakNow(engine, id, clean)
        } else {
            pending = id to clean
            if (engine == null) init()
        }
    }

    fun stop() {
        pending = null
        tts?.stop()
        _speakingId.value = null
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
        ready = false
    }

    private fun init() {
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            val engine = tts
            if (!ready || engine == null) {
                Timber.w("SpeechReader: TTS init failed (%d)", status)
                _speakingId.value = null
                return@TextToSpeech
            }
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) {
                    if (_speakingId.value == utteranceId) _speakingId.value = null
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    if (_speakingId.value == utteranceId) _speakingId.value = null
                }
            })
            pending?.let { (id, text) -> speakNow(engine, id, text) }
            pending = null
        }
    }

    private fun speakNow(engine: TextToSpeech, id: String, text: String) {
        // Follow the app/device locale; the engine falls back if unsupported.
        runCatching { engine.language = Locale.getDefault() }
        // TTS has a per-utterance length limit: queue in chunks.
        val chunks = MarkdownStripper.chunk(text, TextToSpeech.getMaxSpeechInputLength() - 1)
        chunks.forEachIndexed { i, chunk ->
            val mode = if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            // Only the last chunk carries the message id, so onDone fires once at the end.
            val utterance = if (i == chunks.lastIndex) id else "$id#$i"
            engine.speak(chunk, mode, null, utterance)
        }
    }
}

/** Plain-text prep for speech: drops markdown syntax, code blocks and think tags. Pure. */
object MarkdownStripper {
    private val THINK = Regex("(?s)<think>.*?</think>")
    private val CODE_BLOCK = Regex("(?s)```.*?```")
    private val INLINE_CODE = Regex("`([^`]*)`")
    private val LINK = Regex("\\[([^\\]]+)]\\([^)]*\\)")
    private val CITATION = Regex("\\[\\d+(?:,\\s*\\d+)*]")
    private val MARKS = Regex("[*_#>~|]+")

    fun toSpeech(markdown: String): String = markdown
        .replace(THINK, " ")
        .replace(CODE_BLOCK, " ")
        .replace(INLINE_CODE, "$1")
        .replace(LINK, "$1")
        .replace(CITATION, "")
        .replace(MARKS, " ")
        .lines()
        .map { it.replace(Regex("[ \\t]+"), " ").trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n")

    /** Splits on sentence boundaries into pieces no longer than [max]. */
    fun chunk(text: String, max: Int): List<String> {
        if (text.length <= max) return listOf(text)
        val out = mutableListOf<String>()
        var rest = text
        while (rest.length > max) {
            val window = rest.substring(0, max)
            val cut = maxOf(window.lastIndexOf(". "), window.lastIndexOf('\n'), window.lastIndexOf(' '))
                .takeIf { it > max / 2 } ?: max
            out += rest.substring(0, cut + if (cut < max) 1 else 0).trim()
            rest = rest.substring(minOf(rest.length, cut + if (cut < max) 1 else 0))
        }
        if (rest.isNotBlank()) out += rest.trim()
        return out
    }
}
