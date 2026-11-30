package com.warped.ui.chat.imagegen

import android.content.Context
import android.util.Base64
import androidx.core.graphics.scale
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

    /** Photo waiting for its template questions to be answered. */
    @Volatile private var pendingPhoto: android.graphics.Bitmap? = null

    /** Guided template questions; finishing generates in this chat (from the photo for photo templates). */
    val wizard = ImageWizard { template, prompt, summary ->
        val photo = pendingPhoto
        pendingPhoto = null
        if (template.needsPhoto) {
            if (photo != null) generateFromPhoto(template, photo, prompt, summary)
        } else {
            generate(prompt, displayText = summary, captionTitle = template.title.get(), isTemplatePrompt = true)
        }
    }

    /** Photo template: keep the photo, then ask what is in it before restyling. */
    fun startPhotoTemplate(template: com.warped.data.local.imagegen.ImageTemplate, photo: android.graphics.Bitmap) {
        pendingPhoto = photo
        wizard.start(template)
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
    /**
     * Restyles the user's [photo] with a photo template (img2img). The user
     * turn shows the photo and the template name.
     */
    fun generateFromPhoto(
        template: com.warped.data.local.imagegen.ImageTemplate,
        photo: android.graphics.Bitmap,
        prompt: String = template.buildPrompt(emptyMap()),
        summary: String = template.title.get(),
    ) {
        val strength = template.photoStrength ?: return
        val photoUrl = jpegDataUrl(photo, maxEdge = 768)
        generate(
            prompt = prompt,
            displayText = summary,
            captionTitle = template.title.get(),
            source = photo,
            strength = strength,
            userImages = listOf(photoUrl),
            isTemplatePrompt = true,
        )
    }

    /**
     * Restyles a photo attached in the main chat composer (img2img) using a
     * content [photoUri]. Decodes off-main via [PhotoDecoder] and routes into
     * the same in-chat generation flow.
     */
    fun generateWithPhotoUri(
        prompt: String,
        displayText: String = prompt,
        photoUri: android.net.Uri,
        captionTitle: String? = null,
        strength: Float = 0.8f,
    ) {
        val e = engine ?: return
        if (PromptSafety.isBlocked(prompt)) {
            host.snackbar(context.getString(R.string.imagine_err_blocked))
            return
        }
        if (host.isGenerating) {
            Timber.w("ImageChat: ignored, a generation is already running")
            return
        }
        e.scope.launch(Dispatchers.Main.immediate + host.exceptionHandler) {
            val bitmap = withContext(Dispatchers.IO) {
                PhotoDecoder.decode(context, photoUri, maxEdge = 1024)
            }
            if (bitmap == null) {
                host.snackbar(context.getString(R.string.templates_photo_error))
                return@launch
            }
            val photoUrl = withContext(Dispatchers.IO) { jpegDataUrl(bitmap, maxEdge = 768) }
            generate(
                prompt = prompt,
                displayText = displayText,
                captionTitle = captionTitle ?: prompt,
                source = bitmap,
                strength = strength,
                userImages = listOf(photoUrl),
            )
        }
    }

    fun generate(
        prompt: String,
        displayText: String = prompt,
        captionTitle: String? = null,
        source: android.graphics.Bitmap? = null,
        strength: Float = 0.8f,
        userImages: List<String> = emptyList(),
        isTemplatePrompt: Boolean = false,
    ) {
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
        val userMessage = ChatMessage(role = Role.USER, content = displayText, imageUris = userImages)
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
                val quality = e.preferredQuality()
                val activeBundle = e.activeBundle()
                val started = System.currentTimeMillis()
                val file = e.generate(
                    prompt = prompt,
                    seed = seed,
                    source = source,
                    strength = strength,
                    quality = quality,
                    isTemplatePrompt = isTemplatePrompt,
                )
                val elapsed = System.currentTimeMillis() - started
                val dataUrl = withContext(Dispatchers.IO) { dataUrlOf(file) }
                val effectiveSteps = when (activeBundle.engine) {
                    ImageBundles.Engine.LITERT -> quality.steps
                    ImageBundles.Engine.GGML -> ImageGenerationEngine.stepsForGgml(activeBundle, quality)
                }
                val aspect = if (activeBundle.supportsAspectRatio) {
                    runCatching { e.preferredAspectRatio() }.getOrDefault(com.warped.data.local.imagegen.ImageAspectRatio.DEFAULT)
                } else {
                    com.warped.data.local.imagegen.ImageAspectRatio.SQUARE
                }
                val sizeTag = "${aspect.width}×${aspect.height}"
                val answer = ChatMessage(
                    role = Role.ASSISTANT,
                    content = context.getString(R.string.image_generated_caption, captionTitle ?: prompt) +
                        "\n\n" + PROMPT_PREFIX + prompt +
                        (if (source != null) "\n" + STRENGTH_PREFIX + strength else ""),
                    imageUris = listOf(dataUrl),
                    stats = "${activeBundle.displayName} · $sizeTag · ${effectiveSteps}× · seed $seed · " +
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

        /** Present on photo (img2img) answers: Regenerate restyles the user's photo again. */
        const val STRENGTH_PREFIX = "Photo strength: "

        /** img2img strength stored in a photo answer, or null for text-to-image answers. */
        fun strengthOf(message: ChatMessage?): Float? =
            message?.content?.lineSequence()?.firstOrNull { it.startsWith(STRENGTH_PREFIX) }
                ?.removePrefix(STRENGTH_PREFIX)?.trim()?.toFloatOrNull()

        /** Downscaled JPEG data URL for showing (and later re-using) a photo in the chat. */
        fun jpegDataUrl(bitmap: android.graphics.Bitmap, maxEdge: Int): String {
            val scale = minOf(1f, maxEdge.toFloat() / maxOf(bitmap.width, bitmap.height))
            val scaled = if (scale < 1f) {
                bitmap.scale((bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1))
            } else bitmap
            val bytes = try {
                java.io.ByteArrayOutputStream().use { out ->
                    scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out); out.toByteArray()
                }
            } finally {
                if (scaled !== bitmap) scaled.recycle()
            }
            return "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
        }

        /** Decodes a data URL stored in a message back into a bitmap (null when malformed). */
        fun bitmapOf(dataUrl: String): android.graphics.Bitmap? = runCatching {
            val bytes = Base64.decode(dataUrl.substringAfter("base64,"), Base64.DEFAULT)
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()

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
