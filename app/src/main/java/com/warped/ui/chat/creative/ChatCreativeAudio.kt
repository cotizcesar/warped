package com.warped.ui.chat.creative

import android.content.Context
import com.warped.R
import com.warped.data.local.imagegen.L10n
import com.warped.data.local.imagegen.TemplateQuestion
import com.warped.data.local.musicgen.MusicGenProgress
import com.warped.data.local.musicgen.MusicGenerationEngine
import com.warped.data.local.musicgen.MusicTemplate
import com.warped.data.local.voicegen.VoiceGenProgress
import com.warped.data.local.voicegen.VoiceGenerationEngine
import com.warped.data.local.voicegen.VoiceTemplate
import com.warped.domain.model.ChatMessage
import com.warped.domain.model.Role
import com.warped.ui.chat.imagegen.ChatImageGeneration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.Locale

enum class CreativeAudioKind { VOICE, MUSIC }

data class CreativeAudioProgress(
    val kind: CreativeAudioKind,
    val progress: Float,
    val phase: String,
    val step: Int = 0,
    val totalSteps: Int = 0,
)

/**
 * Pure state-holder for guided "1 of N" template wizards shared by both
 * Voice Templates and Music Templates.
 */
class CreativeAudioWizard(
    private val onFinishVoice: (template: VoiceTemplate, script: String, summary: String) -> Unit,
    private val onFinishMusic: (template: MusicTemplate, prompt: String, summary: String) -> Unit,
) {
    sealed interface Target {
        val title: L10n
        val questions: List<TemplateQuestion>
        data class Voice(val template: VoiceTemplate) : Target {
            override val title: L10n get() = template.title
            override val questions: List<TemplateQuestion> get() = template.questions
        }
        data class Music(val template: MusicTemplate) : Target {
            override val title: L10n get() = template.title
            override val questions: List<TemplateQuestion> get() = template.questions
        }
    }

    data class State(
        val target: Target,
        val step: Int = 0,
        val values: Map<String, String> = emptyMap(),
        val labels: Map<String, String> = emptyMap(),
        val draft: String = "",
    ) {
        val question: TemplateQuestion get() = target.questions[step]
        val total: Int get() = target.questions.size
        val isLast: Boolean get() = step == total - 1
    }

    private val _state = MutableStateFlow<State?>(null)
    val state: StateFlow<State?> = _state.asStateFlow()

    fun startVoice(template: VoiceTemplate) {
        _state.value = State(Target.Voice(template))
    }

    fun startMusic(template: MusicTemplate) {
        _state.value = State(Target.Music(template))
    }

    fun close() {
        _state.value = null
    }

    fun setDraft(text: String) {
        _state.value = _state.value?.copy(draft = text)
    }

    fun choose(label: String, value: String) {
        val s = _state.value ?: return
        advance(
            s.copy(
                values = s.values + (s.question.id to value),
                labels = s.labels + (s.question.id to label),
                draft = "",
            )
        )
    }

    fun next() {
        val s = _state.value ?: return
        val typed = s.draft.trim()
        val updated = if (typed.isEmpty()) {
            s.copy(values = s.values - s.question.id, labels = s.labels - s.question.id)
        } else {
            s.copy(values = s.values + (s.question.id to typed), labels = s.labels + (s.question.id to typed))
        }
        advance(updated.copy(draft = ""))
    }

    fun back() {
        val s = _state.value ?: return
        if (s.step > 0) {
            val prev = s.step - 1
            _state.value = s.copy(step = prev, draft = s.labels[s.target.questions[prev].id].orEmpty())
        }
    }

    private fun advance(s: State) {
        if (s.isLast) {
            _state.value = null
            when (val t = s.target) {
                is Target.Voice -> onFinishVoice(
                    t.template,
                    t.template.buildScript(s.values),
                    t.template.summary(s.labels),
                )
                is Target.Music -> onFinishMusic(
                    t.template,
                    t.template.buildPrompt(s.values),
                    t.template.summary(s.labels),
                )
            }
        } else {
            val nextStep = s.step + 1
            _state.value = s.copy(step = nextStep, draft = s.labels[s.target.questions[nextStep].id].orEmpty())
        }
    }
}

/**
 * In-chat controller for on-device Neural Voice synthesis and MusicGen music
 * composition, mirroring [ChatImageGeneration]. Saves generated WAV files
 * directly onto Room-persisted assistant [ChatMessage.audioPath] bubbles.
 */
class ChatCreativeAudio(
    private val voiceEngine: VoiceGenerationEngine?,
    private val musicEngine: MusicGenerationEngine?,
    private val context: Context,
    private val host: ChatImageGeneration.Host,
) {
    private val _activeMode = MutableStateFlow<CreativeAudioKind?>(null)
    val activeMode: StateFlow<CreativeAudioKind?> = _activeMode.asStateFlow()

    private val _progress = MutableStateFlow<CreativeAudioProgress?>(null)
    val progress: StateFlow<CreativeAudioProgress?> = _progress.asStateFlow()

    private val _selectedVoiceStyle = MutableStateFlow("F1")
    val selectedVoiceStyle: StateFlow<String> = _selectedVoiceStyle.asStateFlow()

    private val _selectedVoiceSpeed = MutableStateFlow(1.0f)
    val selectedVoiceSpeed: StateFlow<Float> = _selectedVoiceSpeed.asStateFlow()

    private val _selectedMusicDurationSec = MutableStateFlow(MusicGenerationEngine.DEFAULT_DURATION_SEC)
    val selectedMusicDurationSec: StateFlow<Int> = _selectedMusicDurationSec.asStateFlow()

    val wizard = CreativeAudioWizard(
        onFinishVoice = { template, script, summary ->
            generateVoice(
                script = script,
                displayText = summary,
                captionTitle = template.title.get(),
                voiceStyleId = template.recommendedStyleId,
                speed = template.recommendedSpeed,
            )
        },
        onFinishMusic = { template, prompt, summary ->
            generateMusic(
                prompt = prompt,
                displayText = summary,
                captionTitle = template.title.get(),
                durationSec = template.recommendedDurationSec,
                isTemplatePrompt = true,
            )
        },
    )

    val voiceAvailable: Boolean get() = voiceEngine != null
    val musicAvailable: Boolean get() = musicEngine != null

    fun isVoiceModelInstalled(): Boolean = voiceEngine?.isInstalled() == true
    fun isMusicModelInstalled(): Boolean = musicEngine?.isInstalled() == true

    fun setVoiceStyle(styleId: String) {
        _selectedVoiceStyle.value = styleId
    }

    fun setVoiceSpeed(speed: Float) {
        _selectedVoiceSpeed.value = speed.coerceIn(0.75f, 1.35f)
    }

    fun setMusicDurationSec(sec: Int) {
        _selectedMusicDurationSec.value = sec.coerceIn(
            MusicGenerationEngine.MIN_DURATION_SEC,
            MusicGenerationEngine.MAX_DURATION_SEC,
        )
    }

    fun cycleMusicDuration() {
        val next = when (_selectedMusicDurationSec.value) {
            4 -> 6
            6 -> 10
            10 -> 15
            else -> 4
        }
        _selectedMusicDurationSec.value = next
    }

    fun clearMode() {
        _activeMode.value = null
    }

    /** Returns false when no model for [kind] is installed yet (caller should open Models Hub). */
    fun toggleMode(kind: CreativeAudioKind): Boolean {
        if (_activeMode.value == kind) {
            _activeMode.value = null
            return true
        }
        val installed = when (kind) {
            CreativeAudioKind.VOICE -> isVoiceModelInstalled()
            CreativeAudioKind.MUSIC -> isMusicModelInstalled()
        }
        if (!installed) return false
        _activeMode.value = kind
        return true
    }

    fun cancel() {
        voiceEngine?.cancel()
        musicEngine?.cancel()
        _progress.value = null
    }

    fun generateVoice(
        script: String,
        displayText: String = script,
        captionTitle: String? = null,
        voiceStyleId: String? = null,
        speed: Float? = null,
        language: String? = null,
    ) {
        val engine = voiceEngine ?: return
        val clean = script.trim()
        if (clean.isEmpty()) return
        if (host.isGenerating) {
            Timber.w("VoiceChat: ignored, a generation is already running")
            return
        }
        val style = voiceStyleId ?: _selectedVoiceStyle.value
        val rate = speed ?: _selectedVoiceSpeed.value
        val userMessage = ChatMessage(role = Role.USER, content = displayText)
        host.onStarted(userMessage)
        _progress.value = CreativeAudioProgress(CreativeAudioKind.VOICE, 0.05f, "loading")

        val job = engine.scope.launch(Dispatchers.Main.immediate + host.exceptionHandler) {
            val progressJob = launch {
                engine.state.collect { st ->
                    if (st is VoiceGenerationEngine.State.Running) {
                        val p: VoiceGenProgress = st.progress
                        _progress.value = CreativeAudioProgress(CreativeAudioKind.VOICE, p.progress, p.phase)
                    }
                }
            }
            try {
                val convId = host.ensureConversation(captionTitle ?: clean.take(40))
                host.saveMessage(convId, userMessage)
                val res = engine.synthesize(
                    text = clean,
                    language = language,
                    voiceStyleId = style,
                    speed = rate,
                )
                val answer = ChatMessage(
                    role = Role.ASSISTANT,
                    content = context.getString(R.string.voice_generated_caption, captionTitle ?: clean.take(60)) +
                        "\n\n" + SCRIPT_PREFIX + clean,
                    audioPath = res.file.absolutePath,
                    audioDurationMs = res.durationMs,
                    stats = "${res.bundle.displayName} · ${res.voiceStyleId} · ${res.quality.label.get()} · " +
                        String.format(Locale.US, "%.1f s", res.elapsedMs / 1000.0),
                )
                host.onAnswer(answer)
                host.saveMessage(convId, answer)
            } catch (ce: CancellationException) {
                Timber.d("VoiceChat: cancelled")
                throw ce
            } catch (ex: Exception) {
                if (!isActive) throw CancellationException("voice stopped")
                Timber.e(ex, "VoiceChat: synthesis failed")
                host.onFailed(
                    context.getString(
                        if (ex.message == "THERMAL") R.string.imagine_err_thermal else R.string.creative_voice_failed
                    )
                )
            } finally {
                progressJob.cancel()
                _progress.value = null
                host.onFinished()
            }
        }
        host.replaceGenerationJob(job)
    }

    fun generateMusic(
        prompt: String,
        displayText: String = prompt,
        captionTitle: String? = null,
        durationSec: Int? = null,
        isTemplatePrompt: Boolean = false,
    ) {
        val engine = musicEngine ?: return
        val clean = prompt.trim()
        if (clean.isEmpty()) return
        if (host.isGenerating) {
            Timber.w("MusicChat: ignored, a generation is already running")
            return
        }
        val dur = durationSec ?: _selectedMusicDurationSec.value
        val userMessage = ChatMessage(role = Role.USER, content = displayText)
        host.onStarted(userMessage)
        _progress.value = CreativeAudioProgress(CreativeAudioKind.MUSIC, 0.02f, "loading")

        val job = engine.scope.launch(Dispatchers.Main.immediate + host.exceptionHandler) {
            val progressJob = launch {
                engine.state.collect { st ->
                    if (st is MusicGenerationEngine.State.Running) {
                        val p: MusicGenProgress = st.progress
                        _progress.value = CreativeAudioProgress(
                            CreativeAudioKind.MUSIC, p.progress, p.phase, p.step, p.totalSteps
                        )
                    }
                }
            }
            try {
                val convId = host.ensureConversation(captionTitle ?: clean.take(40))
                host.saveMessage(convId, userMessage)
                val res = engine.generate(
                    prompt = clean,
                    durationSec = dur,
                    isTemplatePrompt = isTemplatePrompt,
                )
                val answer = ChatMessage(
                    role = Role.ASSISTANT,
                    content = context.getString(R.string.music_generated_caption, captionTitle ?: clean.take(60)) +
                        "\n\n" + MUSIC_PROMPT_PREFIX + clean,
                    audioPath = res.file.absolutePath,
                    audioDurationMs = res.durationMs,
                    stats = "${res.bundle.displayName} · ${res.quality.label.get()} · ${res.durationMs / 1000}s · seed ${res.seed} · " +
                        String.format(Locale.US, "%.1f s", res.elapsedMs / 1000.0),
                )
                host.onAnswer(answer)
                host.saveMessage(convId, answer)
            } catch (ce: CancellationException) {
                Timber.d("MusicChat: cancelled")
                throw ce
            } catch (ex: Exception) {
                if (!isActive) throw CancellationException("music stopped")
                Timber.e(ex, "MusicChat: generation failed")
                host.onFailed(
                    context.getString(
                        if (ex.message == "THERMAL") R.string.imagine_err_thermal else R.string.creative_music_failed
                    )
                )
            } finally {
                progressJob.cancel()
                _progress.value = null
                host.onFinished()
            }
        }
        host.replaceGenerationJob(job)
    }

    companion object {
        const val SCRIPT_PREFIX = "Script: "
        const val MUSIC_PROMPT_PREFIX = "Music prompt: "
    }
}
