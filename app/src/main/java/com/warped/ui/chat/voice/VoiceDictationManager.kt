package com.warped.ui.chat.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import timber.log.Timber
import java.util.Locale

/**
 * Phase 65 (VOICE-01/VOICE-03): thin platform SpeechRecognizer wrapper for
 * voice dictation. Greenfield file — no codebase analog.
 *
 * Contract:
 * - Partial results stream through [onPartial], final text through [onFinal].
 * - Errors surface only as a code on [onError] with zero UI side effects;
 *   the owner (ChatViewModel) applies the silent-error policy.
 * - Recognition language follows the device locale explicitly
 *   (EXTRA_LANGUAGE = Locale.getDefault()), so Spanish-locale devices
 *   recognize Spanish instead of falling back to English. The platform
 *   has no multi-language auto-detect; the locale is the selector.
 * - All platform calls are async with no synchronous waits — never blocks
 *   the UI thread. Availability is resolved by the owner off the
 *   composition path (Dispatchers.IO) and cached.
 * - The owner MUST call [destroy] with the UI lifecycle (ChatViewModel
 *   onCleared) so no recognizer leaks past the screen.
 */
class VoiceDictationManager(
    private val context: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onError: (Int) -> Unit,
    private val onRmsChanged: (Float) -> Unit = {},
) {
    @Volatile
    private var recognizer: SpeechRecognizer? = null

    /** Monotonic session counter; suppresses stale async callbacks after stop()/destroy(). */
    @Volatile
    private var sessionGen: Long = 0L

    @Volatile
    private var stopped: Boolean = true

    /**
     * True when the platform can serve recognition on this device. The
     * caller resolves this off the main thread and caches the result.
     */
    fun isAvailable(): Boolean = try {
        SpeechRecognizer.isRecognitionAvailable(context)
    } catch (e: Exception) {
        Timber.w(e, "Voice: availability check failed")
        false
    }

    /**
     * Start listening. Creates the platform recognizer once, attaches the
     * listener, and issues the async start call. Recognition language
     * follows the device locale explicitly.
     *
     * NOTE (StackOverflow fix): the listener's onError MUST forward via
     * `this@VoiceDictationManager.onError` — a bare `onError(error)` call
     * inside the anonymous RecognitionListener resolves to the listener's
     * own override and recurses until StackOverflowError (crash log:
     * onError:88 repeated to SIG 9). Same qualification for onPartial /
     * onFinal for symmetry and safety.
     *
     * @return true when the platform accepted the start request. False
     * when the synchronous start threw (the async [onError] path also
     * fired, so the owner must NOT flip its listening flag on in this
     * case — WR-01). Async failures always surface via [onError].
     */
    fun start(): Boolean {
        val myGen = ++sessionGen
        stopped = false
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            // Device locale explicitly as BCP-47 tag String (Intent.getStringExtra
            // returns null if a raw Locale Serializable is passed).
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        val listener = object : RecognitionListener {
            private fun isStale(): Boolean = stopped || myGen != sessionGen

            override fun onReadyForSpeech(params: Bundle?) {
                if (isStale()) return
                Timber.d("Voice: ready for speech")
            }
            override fun onBeginningOfSpeech() {
                if (isStale()) return
                Timber.d("Voice: speech began")
            }
            override fun onRmsChanged(rmsdB: Float) {
                if (isStale()) return
                val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                this@VoiceDictationManager.onRmsChanged(normalized)
            }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                if (isStale()) return
                Timber.d("Voice: end of speech")
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit

            override fun onPartialResults(partialResults: Bundle?) {
                if (isStale()) return
                firstResult(partialResults)?.let {
                    Timber.d("Voice: partial (%d chars)", it.length)
                    this@VoiceDictationManager.onPartial(it)
                }
            }

            override fun onResults(results: Bundle?) {
                if (isStale()) return
                val text = firstResult(results).orEmpty()
                Timber.d("Voice: final (%d chars)", text.length)
                this@VoiceDictationManager.onFinal(text)
            }

            override fun onError(error: Int) {
                if (isStale()) return
                Timber.w("Voice: SpeechRecognizer onError(%d)", error)
                this@VoiceDictationManager.onError(error)
            }
        }
        try {
            // WR-02: reset any error/busy state before (re)starting.
            try {
                recognizer?.cancel()
            } catch (e: Exception) {
                Timber.w(e, "Voice: pre-start cancel failed")
            }
            var current = recognizer
            if (current == null) {
                current = SpeechRecognizer.createSpeechRecognizer(context)
                current.setRecognitionListener(listener)
                recognizer = current
            } else {
                current.setRecognitionListener(listener)
            }
            current.startListening(intent)
            return true
        } catch (e: Exception) {
            Timber.w(e, "Voice: startListening failed")
            stopped = true
            onError(SpeechRecognizer.ERROR_CLIENT)
            return false
        }
    }

    /** Stop listening and suppress any trailing async platform callbacks. */
    fun stop() {
        stopped = true
        sessionGen++
        try {
            recognizer?.stopListening()
        } catch (e: Exception) {
            Timber.w(e, "Voice: stopListening failed")
        }
        try {
            recognizer?.cancel()
        } catch (e: Exception) {
            Timber.w(e, "Voice: cancel failed")
        }
    }

    /**
     * Explicit teardown: stops listening and destroys the platform
     * recognizer. Must be called with the UI lifecycle (ViewModel
     * onCleared) so no recognizer leaks past the screen.
     */
    fun destroy() {
        stopped = true
        sessionGen++
        try {
            recognizer?.cancel()
        } catch (e: Exception) {
            Timber.w(e, "Voice: destroy cancel failed")
        }
        try {
            recognizer?.destroy()
        } catch (e: Exception) {
            Timber.w(e, "Voice: destroy failed")
        } finally {
            recognizer = null
        }
    }

    private fun firstResult(bundle: Bundle?): String? =
        bundle
            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            ?.takeIf { it.isNotBlank() }
}
