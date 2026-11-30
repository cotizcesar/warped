package com.warped.util

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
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
    private var focusRequest: AudioFocusRequest? = null

    private val _speakingId = MutableStateFlow<String?>(null)
    /** Id of the message being read, or null. */
    val speakingId: StateFlow<String?> = _speakingId.asStateFlow()

    private val _speechRate = MutableStateFlow(1.0f)
    /** Playback speed multiplier (0.75x .. 1.75x). */
    val speechRate: StateFlow<Float> = _speechRate.asStateFlow()

    fun setSpeechRate(rate: Float) {
        val clamped = rate.coerceIn(0.75f, 1.75f)
        _speechRate.value = clamped
        if (ready) runCatching { tts?.setSpeechRate(clamped) }
    }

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
        runCatching { tts?.stop() }
        _speakingId.value = null
        abandonAudioFocus()
    }

    fun shutdown() {
        stop()
        runCatching { tts?.shutdown() }
        tts = null
        ready = false
    }

    private fun init() {
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            val engine = tts
            if (!ready || engine == null) {
                Timber.w("SpeechReader: TTS init failed (%d)", status)
                // Fully tear down so future toggle() retries init instead of wedging _speakingId.
                runCatching { engine?.shutdown() }
                tts = null
                ready = false
                pending = null
                _speakingId.value = null
                abandonAudioFocus()
                return@TextToSpeech
            }
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) {
                    if (_speakingId.value == utteranceId) {
                        _speakingId.value = null
                        abandonAudioFocus()
                    }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    clearIfMatches(utteranceId)
                }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    Timber.w("SpeechReader: utterance error (%d) for %s", errorCode, utteranceId)
                    clearIfMatches(utteranceId)
                }
                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    clearIfMatches(utteranceId)
                }
            })
            val toSpeak = pending
            pending = null
            toSpeak?.let { (id, text) -> speakNow(engine, id, text) }
        }
    }

    private fun clearIfMatches(utteranceId: String?) {
        val current = _speakingId.value ?: return
        if (utteranceId == null || utteranceId == current || utteranceId.startsWith("$current#")) {
            _speakingId.value = null
            abandonAudioFocus()
        }
    }

    private fun speakNow(engine: TextToSpeech, id: String, text: String) {
        requestAudioFocus()
        runCatching { engine.language = Locale.getDefault() }
        runCatching { engine.setSpeechRate(_speechRate.value) }
        val chunks = MarkdownStripper.chunk(text, TextToSpeech.getMaxSpeechInputLength() - 1)
        if (chunks.isEmpty()) {
            _speakingId.value = null
            abandonAudioFocus()
            return
        }
        chunks.forEachIndexed { i, chunk ->
            val mode = if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val utterance = if (i == chunks.lastIndex) id else "$id#$i"
            val rc = runCatching { engine.speak(chunk, mode, null, utterance) }.getOrDefault(TextToSpeech.ERROR)
            if (rc == TextToSpeech.ERROR) {
                Timber.w("SpeechReader: engine.speak returned ERROR on chunk %d", i)
                _speakingId.value = null
                abandonAudioFocus()
                return
            }
        }
    }

    private fun requestAudioFocus() {
        runCatching {
            val am = context.getSystemService(AudioManager::class.java) ?: return
            val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .build()
                .also { focusRequest = it }
            am.requestAudioFocus(req)
        }
    }

    private fun abandonAudioFocus() {
        runCatching {
            val req = focusRequest ?: return
            val am = context.getSystemService(AudioManager::class.java) ?: return
            am.abandonAudioFocusRequest(req)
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
