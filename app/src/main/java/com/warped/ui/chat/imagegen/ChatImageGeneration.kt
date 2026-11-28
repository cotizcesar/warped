package com.warped.ui.chat.imagegen

import android.content.Context
import android.util.Base64
import com.warped.R
import com.warped.data.local.imagegen.ImageBundles
import com.warped.data.local.imagegen.ImageGenProgress
import com.warped.data.local.imagegen.ImageGenerationEngine
import com.warped.data.local.imagegen.ImageProgressEstimator
import com.warped.data.local.imagegen.PromptSafety
import com.warped.domain.model.ChatMessage
import com.warped.domain.model.Role
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.Locale

/**
 * Image generation inside a chat, split out of ChatViewModel: image mode,
 * guided template questions, the time-aware progress card and the
 * generate → save flow. The chat supplies only what touches the
 * conversation through [Host].
 */
class ChatImageGeneration(
    private val engine: ImageGenerationEngine?,
    private val context: Context,
    private val host: Host,
) {
    /** The conversation-side operations an in-chat image needs. */
    interface Host {
        val isGenerating: Boolean
        val exceptionHandler: CoroutineExceptionHandler
        fun snackbar(message: String)
        /** User turn shown, composer cleared and locked. */
        fun onStarted(userMessage: ChatMessage)
        suspend fun ensureConversation(title: String): Long
        suspend fun saveMessage(conversationId: Long, message: ChatMessage)
        fun onAnswer(answer: ChatMessage)
        fun onFailed(message: String)
        /** Streaming flags reset, composer unlocked. */
        fun onFinished()
        /** Replaces the chat's single in-flight generation job (Stop cancels it). */
        fun replaceGenerationJob(job: Job)
    }

    /** Offered only where the device can run it (≥ 6 GB class). */
    val supported: Boolean = runCatching { engine?.isDeviceSupported() == true }.getOrDefault(false)

    private val rawProgress = MutableStateFlow<ImageGenProgress?>(null)
    private val _view = MutableStateFlow<ImageProgressEstimator.View?>(null)
    /** Time-aware progress for the in-chat image card (null when idle). */
    val view: StateFlow<ImageProgressEstimator.View?> = _view.asStateFlow()

    /** Last measured VAE decode on this device; seeds the time-based estimate. */
    private var lastDecodeMs = ImageProgressEstimator.DEFAULT_DECODE_MS

    private val _mode = MutableStateFlow(false)
    /** When on, the next sends generate an image in the chat instead of text. */
    val mode: StateFlow<Boolean> = _mode.asStateFlow()

    /** Guided template questions; finishing generates in this chat. */
    val wizard = ImageWizard { template, prompt, summary ->
        generate(prompt, displayText = summary, captionTitle = template.title.get())
    }

    val available: Boolean get() = engine != null

    /** True once the image model is on disk (else the download screen opens). */
    fun modelInstalled(): Boolean = engine?.isInstalled() == true

    /** Returns false when the image model still has to be downloaded. */
    fun toggleMode(): Boolean {
        val e = engine ?: return false
        if (_mode.value) {
            _mode.value = false
            return true
        }
        if (!e.isInstalled()) return false
        _mode.value = true
        return true
    }

    /**
     * Stop: LiteRT only honours the cancel flag between ops (up to a few
     * seconds inside the VAE), so the card is hidden right away rather than
     * when the native call finally returns.
     */
    fun cancel() {
        engine?.cancel()
        rawProgress.value = null
        _view.value = null
    }

    /**
     * Generates an image for [prompt] in the conversation: the user turn is
     * saved as usual, progress shows in the answer slot, and the answer is
     * an assistant message carrying the image (JPEG data URL), a caption and
     * the prompt (Regenerate reads it; it also gives the chat model context).
     * Runs in the engine's scope so backing out of the chat does not lose it.
     */
    fun generate(prompt: String, displayText: String = prompt, captionTitle: String? = null) {
        val e = engine ?: return
        if (PromptSafety.isBlocked(prompt)) {
            host.snackbar(context.getString(R.string.imagine_err_blocked))
            return
        }
        if (host.isGenerating) {
            Timber.w("ImageChat: ignored, a generation is already running")
            return
        }
        Timber.d("ImageChat: start")
        val userMessage = ChatMessage(role = Role.USER, content = displayText)
        host.onStarted(userMessage)
        rawProgress.value = ImageGenProgress(0, 1, "prepare", 0)
        _view.value = ImageProgressEstimator.View(0f, ImageProgressEstimator.Stage.PREPARE)
        val job = e.scope.launch(Dispatchers.Main.immediate + host.exceptionHandler) {
            var stepAt = System.currentTimeMillis()
            var decodeStartedAt = 0L
            val progressJob = launch {
                e.state.collect { st: ImageGenerationEngine.State ->
                    if (st is ImageGenerationEngine.State.Running) {
                        st.progress?.let {
                            rawProgress.value = it
                            stepAt = System.currentTimeMillis()
                            if (it.index == it.total - 1) decodeStartedAt = stepAt
                            if (it.index == it.total && decodeStartedAt > 0) lastDecodeMs = stepAt - decodeStartedAt
                        }
                    }
                }
            }
            // Ticks the bar during long steps (the decode is one ~minute-long step).
            val tickJob = launch {
                while (true) {
                    _view.value = ImageProgressEstimator.view(rawProgress.value, System.currentTimeMillis() - stepAt, lastDecodeMs)
                    delay(250)
                }
            }
            try {
                val conversationId = host.ensureConversation(captionTitle ?: prompt)
                host.saveMessage(conversationId, userMessage)
                val seed = kotlin.random.Random.nextLong(0, Int.MAX_VALUE.toLong())
                val started = System.currentTimeMillis()
                val file = e.generate(prompt, seed)
                val elapsed = System.currentTimeMillis() - started
                val dataUrl = withContext(Dispatchers.IO) { dataUrlOf(file) }
                val answer = ChatMessage(
                    role = Role.ASSISTANT,
                    content = context.getString(R.string.image_generated_caption, captionTitle ?: prompt) +
                        "\n\n" + PROMPT_PREFIX + prompt,
                    imageUris = listOf(dataUrl),
                    stats = "${ImageBundles.SD_TURBO.displayName} · seed $seed · " +
                        String.format(Locale.US, "%.1f s", elapsed / 1000.0),
                )
                host.onAnswer(answer)
                host.saveMessage(conversationId, answer)
            } catch (ce: CancellationException) {
                Timber.d("ImageChat: cancelled (%s)", ce.message)
                throw ce
            } catch (ex: Exception) {
                // Stop cancels this job AND interrupts LiteRT, which surfaces as an
                // IllegalArgumentException ("Client requested cancel"): a user
                // stop, not a failure — leave quietly instead of an error snackbar.
                if (!isActive || ex.message?.contains("requested cancel", ignoreCase = true) == true) {
                    Timber.d("ImageChat: stopped (%s)", ex.message)
                    throw CancellationException("image generation stopped")
                }
                Timber.e(ex, "Chat: image generation failed")
                host.onFailed(
                    context.getString(if (ex.message == "THERMAL") R.string.imagine_err_thermal else R.string.imagine_err_failed)
                )
            } finally {
                progressJob.cancel()
                tickJob.cancel()
                rawProgress.value = null
                _view.value = null
                host.onFinished()
            }
        }
        host.replaceGenerationJob(job)
    }

    companion object {
        /** Marks the SD prompt inside a generated-image answer. */
        const val PROMPT_PREFIX = "Prompt: "

        /** The prompt stored in a generated-image answer, or null for any other message. */
        fun promptOf(message: ChatMessage?): String? =
            message?.takeIf { it.role == Role.ASSISTANT && it.imageUris.isNotEmpty() }
                ?.content?.lineSequence()?.firstOrNull { it.startsWith(PROMPT_PREFIX) }
                ?.removePrefix(PROMPT_PREFIX)?.trim()?.takeIf { it.isNotEmpty() }

        /** PNG → JPEG (q90) data URL: ~10× smaller in Room than the PNG. */
        private fun dataUrlOf(file: java.io.File): String {
            val bitmap = android.graphics.BitmapFactory.decodeFile(file.path) ?: error("decode")
            val bytes = java.io.ByteArrayOutputStream().use { out ->
                bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out)
                out.toByteArray()
            }
            bitmap.recycle()
            return "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
        }
    }
}
