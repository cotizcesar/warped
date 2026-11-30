package com.warped.ui.chat

import android.app.Activity
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.warped.data.grounding.DocumentPrompt
import com.warped.data.grounding.DocumentReader
import com.warped.data.grounding.DuckDuckGoSearchRepository
// Retained for Hilt/test-fixture stability: the VM no longer pre-searches
// (user decision 2026-10-03) — DDG serves the provider-side agentic loop.
import com.warped.data.grounding.GroundingPrecedence
import com.warped.data.grounding.GroundingPrompt
import com.warped.data.grounding.GroundingResult
import com.warped.data.grounding.MultiUrlFetcher
import com.warped.data.grounding.MultiUrlResult
import com.warped.data.grounding.UrlDetector
import com.warped.data.grounding.WebPageFetcher
import com.warped.data.local.inference.BackendType
import com.warped.data.local.inference.EngineManager
import com.warped.data.local.inference.MemoryChecker
import com.warped.data.local.preferences.AdvancedPreferences
import com.warped.data.local.preferences.VoicePreferences
import com.warped.data.remote.provider.LmStudioHelper
import com.warped.data.remote.provider.ProviderRouter
import com.warped.data.repository.ModelAllowlistRepository
import com.warped.domain.llm.LlmModelHelper
import com.warped.domain.review.ReviewHelper
import com.warped.domain.model.*
import com.warped.domain.repository.ChatRepository
import com.warped.domain.repository.EndpointRepository
import com.warped.domain.repository.LocalModelRepository
import com.warped.ui.chat.voice.VoiceDictationManager
import com.warped.ui.chat.voice.VoiceMessagePlayer
import com.warped.ui.chat.voice.VoiceMessageRecorder
import com.warped.ui.chat.voice.PcmTranscoder
import com.warped.ui.chat.voice.VoiceSendGate
import com.warped.ui.chat.voice.GateState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.warped.R
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val chatRepository: ChatRepository,
    private val endpointRepository: EndpointRepository,
    private val localModelRepository: LocalModelRepository,
    private val activeModelSelection: ActiveModelSelection,
    private val providerRouter: ProviderRouter,
    private val savedStateHandle: SavedStateHandle,
    private val parameterStore: ParameterStore,
    private val engineManager: EngineManager,
    private val memoryChecker: MemoryChecker,
    private val advancedPreferences: AdvancedPreferences,
    /**
     * Phase 69 Plan 03 (VMSG-03): first-use coachmark flag store. Nullable
     * default keeps the existing unit-test fixtures compiling without
     * churn — production Hilt always injects the real store (Dagger passes
     * every @Inject constructor arg explicitly; the default only applies to
     * direct Kotlin callers). A missing store reads as seen (coachmark never
     * shows) and dismissal is a no-op.
     */
    private val voicePreferences: VoicePreferences? = null,
    private val reviewHelper: ReviewHelper,
    private val fetcher: WebPageFetcher,
    private val multiUrlFetcher: MultiUrlFetcher,
    /**
     * Quick-task (DDG-default): the search branch goes through the
     * DDG-only repository (keyless outcome, same signatures in/out).
     */
    private val ddgSearchRepository: DuckDuckGoSearchRepository,
    /**
     * Quick-task (always-search): the VM no longer mirrors loop-arming —
     * the provider owns arming (computeArmSnapshot /
     * ConversationConfig.tools) and the DDG-primary pre-search runs on
     * every grounded turn including armed ones. Retained in the graph so
     * Hilt construction sites stay untouched.
     */
    @Suppress("unused")
    private val modelAllowlistRepository: ModelAllowlistRepository,
    @param:ApplicationContext private val context: Context,
    /** Text shared from other apps → input draft (optional: tests omit it). */
    private val sharedTextInbox: com.warped.util.SharedTextInbox? = null,
    /** Read-aloud (optional: tests omit it). */
    private val speechReader: com.warped.util.SpeechReader? = null,
    /** Foreground keep-alive during generation (optional: tests omit it). */
    private val generationKeepAlive: com.warped.data.local.generation.GenerationKeepAlive? = null,
    /** Device temperature (optional: tests omit it). */
    private val thermalMonitor: com.warped.data.local.inference.ThermalMonitor? = null,
    /** Library RAG retrieval (optional: tests omit it). */
    private val libraryContext: com.warped.domain.rag.RetrieveContextUseCase? = null,
    /** On-device image generation (optional: tests omit it). */
    private val imageEngine: com.warped.data.local.imagegen.ImageGenerationEngine? = null,
    /** On-device neural voice synthesis (optional: tests omit it). */
    private val voiceGenEngine: com.warped.data.local.voicegen.VoiceGenerationEngine? = null,
    /** On-device neural music generation (optional: tests omit it). */
    private val musicGenEngine: com.warped.data.local.musicgen.MusicGenerationEngine? = null,
    /** Inline user confirmation gate for ACTION tools (optional: tests omit it). */
    private val toolConfirmationGate: com.warped.data.agentic.ToolConfirmationGate? = null,
) : ViewModel() {

    val pendingToolConfirmation: StateFlow<com.warped.data.agentic.PendingToolConfirmation?> =
        toolConfirmationGate?.pending ?: MutableStateFlow(null)

    fun respondToToolConfirmation(id: String, approved: Boolean) {
        toolConfirmationGate?.respond(id, approved)
    }

    fun setToolConfirmationUiAttached(attached: Boolean) {
        toolConfirmationGate?.setUiAttached(attached)
    }

    // 48-01 (PERF-14): single-owner sub-states. Each field is written ONLY
    // by its owner updater (updateTranscript/updateInput/updateConnection);
    // reads spanning owners use snapshot(). uiState is the deprecated
    // combine-derived shim (no direct writes, ever).
    private val _transcript = MutableStateFlow(ChatTranscriptState())
    val transcriptState: StateFlow<ChatTranscriptState> = _transcript.asStateFlow()

    private val _input = MutableStateFlow(ChatInputState())
    val inputState: StateFlow<ChatInputState> = _input.asStateFlow()

    private val _connection = MutableStateFlow(ChatConnectionState())
    val connectionState: StateFlow<ChatConnectionState> = _connection.asStateFlow()

    /**
     * Phase 70 (70-02): per-turn document attachment. Null = no chip.
     * VM-owned (rotation keeps the chip + the already-read bounded block
     * in memory); never Room (per-turn only, cleared after send).
     */
    private val _attachedDocument = MutableStateFlow<AttachedDocument?>(null)
    val attachedDocument: StateFlow<AttachedDocument?> = _attachedDocument.asStateFlow()

    /**
     * Phase 69 Plan 01 (VMSG-04/08): derived voice-send gate. Combines the
     * connection selection (local id → LITE_RT_LM, else the remote provider)
     * with the allowlist-verified audio capability into one [GateState] —
     * the button, hint, and send-block all read this single source and flip
     * live on model switch. Computed off-composition in a combine transform
     * (no IO — the allowlist is in-memory); fail-open while unknown.
     */
    val voiceSendGate: StateFlow<GateState> = _connection
        .map { conn ->
            val providerType = if (conn.selectedLocalModelId != null) ProviderType.LITE_RT_LM
            else conn.selectedRemoteProvider
            VoiceSendGate.evaluate(
                providerType,
                verifiedLocalCapabilities(conn.selectedLocalModelId)?.audio,
            )
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, GateState.Allowed)

    /**
     * Phase 69 Plan 01 (VMSG-04/08): gate-reason copy for a blocked voice
     * send. Null when [voiceSendGate] is Allowed (callers check first).
     */
    private fun voiceGateReason(): String? = when (voiceSendGate.value) {
        GateState.GatedTextOnly -> context.getString(R.string.voice_msg_gate_audio)
        GateState.GatedRemote -> context.getString(R.string.voice_msg_gate_remote)
        GateState.Allowed -> null
    }

    /**
     * Phase 69 Plan 03 (VMSG-03): one-shot first-use coachmark state. True
     * only while the flag is unseen AND the voice button is enabled
     * (Allowed) — the coachmark never shows on a gated button. Computed
     * off-composition (combine transform, no IO); Eagerly started like
     * [voiceSendGate] so unit tests read a settled value after advancing.
     * The screen anchors the tooltip only where the button renders, so no
     * speech-availability term is needed here.
     */
    /** Dismissed in this session: hides at once, before the IO persist round-trips. */
    private val voiceCoachmarkDismissed = MutableStateFlow(false)

    val showVoiceCoachmark: StateFlow<Boolean> =
        combine(
            voicePreferences?.voiceCoachmarkSeen ?: flowOf(true),
            voiceSendGate,
            voiceCoachmarkDismissed,
        ) { seen, gate, dismissed -> !seen && !dismissed && gate == GateState.Allowed }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * Phase 69 Plan 03 (VMSG-03): persist coachmark seen=true. Best-effort
     * off-Main with catch-and-log (existing prefs-write discipline) — a
     * failed persist only re-shows once, never a crash.
     */
    fun dismissVoiceCoachmark() {
        voiceCoachmarkDismissed.value = true
        val prefs = voicePreferences ?: return
        viewModelScope.launch(Dispatchers.IO + coroutineExceptionHandler) {
            try {
                prefs.markVoiceCoachmarkSeen()
            } catch (e: Exception) {
                Timber.w(e, "Chat: dismissVoiceCoachmark persist failed")
            }
        }
    }

    @Deprecated("PERF-14 shim: collect transcriptState/inputState/connectionState instead")
    @Suppress("DEPRECATION")
    val uiState: StateFlow<ChatUiState> = combine(_transcript, _input, _connection, ::combineSnapshot)
        .stateIn(viewModelScope, SharingStarted.Lazily, combineSnapshot(ChatTranscriptState(), ChatInputState(), ChatConnectionState()))

    @Suppress("DEPRECATION")
    private fun snapshot(): ChatUiState =
        combineSnapshot(_transcript.value, _input.value, _connection.value)

    private fun updateTranscript(op: (ChatTranscriptState) -> ChatTranscriptState) {
        _transcript.update(op)
    }

    private fun updateInput(op: (ChatInputState) -> ChatInputState) {
        _input.update(op)
    }

    private fun updateConnection(op: (ChatConnectionState) -> ChatConnectionState) {
        _connection.update(op)
    }

    private var generationJob: Job? = null

    /**
     * Phase 54 (RETRY-01): foreground retry scope, sibling to
     * [generationJob]. A second tap while a retry is in flight is a no-op
     * (WR-02: synchronous `retryJob.isActive` guard on the caller thread —
     * the `isFetchingWeb` flag is set inside the coroutine and races).
     * Cancelled on new send (same pre-cancel position as [generationJob])
     * and in [stopGeneration]; the retry `finally` clears state only when
     * it still owns the job (stale-finally guard) so Stop/new-send state
     * is never clobbered. Stop-during-retry leaves the transcript
     * untouched — the queued OFFLINE banner survives.
     */
    private var retryJob: Job? = null

    /**
     * 46-01 RUNTIME-13/14: the helper serving the current turn, retained at
     * provider-resolution time so [stopGeneration] can reach `stopResponse()`
     * (transport-level halt). Nulled on stop and on turn completion (sequence-guarded
     * so a stale turn's `finally` never clears a follow-up turn's helper).
     */
    @Volatile
    private var activeHelper: LlmModelHelper? = null

    /** Monotonic turn counter backing the [activeHelper] stale-finally guard. */
    private val generationSeq = AtomicLong(0L)
    /** Phase 70 fix (WR-04): orders concurrent attachDocument reads. */
    private val attachSeq = AtomicLong(0L)

    /**
     * Phase 50 (WEB-06): grounding toggle snapshot, collected from
     * DataStore (default ON). Read at turn start; toggle takes effect on
     * the next sent message.
     */
    @Volatile
    private var webGroundingEnabled = true

    /**
     * Phase 53 (TOGGLE-01/SRC-02): one-shot Snackbar events for ChatScreen.
     * tryEmit only — the turn never suspends waiting for a collector.
     */
    private val _events = MutableSharedFlow<ChatEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<ChatEvent> = _events.asSharedFlow()

    /**
     * Phase 65 (VOICE-03): speech-recognition availability, resolved once at
     * init on Dispatchers.IO via the manager's isAvailable so the input bar
     * never pays the PackageManager cost on the main thread. The mic
     * affordance renders only while true (graceful no-recognizer fallback).
     */
    private val _speechAvailable = MutableStateFlow(false)
    val speechAvailable: StateFlow<Boolean> = _speechAvailable.asStateFlow()

    /**
     * Phase 65 (VOICE-01): true while the platform recognizer is listening.
     * Drives the mic/stop toggle plus the listening indicator (plan 65-02).
     */
    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    /**
     * Phase 65 (VOICE-03): lazily created platform recognizer wrapper.
     * Created on first startDictation (and once at init for the
     * availability probe, then reused). Destroyed in [onCleared] so no
     * recognizer leaks past the screen or ViewModel.
     */
    private var dictationManager: VoiceDictationManager? = null

    /**
     * Phase 65 fix (CR-01): single-insertion dictation tracking. Platform
     * partials are cumulative hypotheses ("hel" → "hello" → "hello world"),
     * not deltas, so each [onDictationPartial] REPLACES the previous
     * hypothesis in place instead of appending. [lastPartial] is the text
     * currently standing in the draft for this utterance; [partialAnchor]
     * is the draft offset where it starts. The final result replaces the
     * standing hypothesis once — one utterance yields exactly one insertion.
     */
    private var lastPartial: String = ""
    private var partialAnchor: Int? = null

    /**
     * Phase 65 fix (WR-03): last cursor position reported by the input bar.
     * -1 means unknown (fall back to end-of-text). Recorded on every
     * selection change so dictation inserts where the user is editing,
     * not always at the end.
     */
    private var lastKnownCursor: Int = -1

    /**
     * Phase 53 (TOGGLE-01): override chosen before the first send (no
     * conversation row yet). Applied once in [ensureConversation], then
     * cleared. Either this or hiding the control pre-conversation satisfies
     * RESEARCH open question 3 — holding pending keeps the control always
     * visible with zero new surfaces.
     */
    @Volatile
    private var pendingWebOverride: Boolean? = null

    private val coroutineExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        timber.log.Timber.e(throwable, "Unhandled coroutine exception")
    }

    /**
     * Phase 66 (RATE-01): Activity handle for the ambient Play review
     * flow. Set by ChatScreen from LocalContext (the ViewModel holds only
     * `@ApplicationContext Context`); cleared when the screen leaves, so
     * no Activity is ever retained. The turn-Done hook resolves it through
     * this provider at fire time — a null provider simply skips the
     * prompt (previews, tests).
     *
     * IN-03: privately settable — ChatScreen assigns via
     * [setReviewActivityProvider] so no arbitrary caller can overwrite
     * or leak a capturing lambda.
     */
    @Volatile
    var reviewActivityProvider: (() -> Activity?)? = null
        private set

    fun setReviewActivityProvider(provider: (() -> Activity?)?) {
        reviewActivityProvider = provider
    }

    init {
        // Hands-free loop: a finished answer is read aloud; when reading ends
        // (or there is nothing to read) listening resumes. Generated-image
        // turns announce a clean completion message instead of raw Prompt metadata.
        speechReader?.let { reader ->
            viewModelScope.launch(coroutineExceptionHandler) {
                var wasGenerating = false
                var lastSpokenId: String? = null
                _input.collect { st ->
                    if (wasGenerating && !st.isGenerating && _handsFree.value) {
                        if (suppressNextHandsFreeRead) {
                            suppressNextHandsFreeRead = false
                        } else {
                            val hasError = _connection.value.modelLoadError != null || _transcript.value.error != null
                            if (hasError) {
                                _liveVoicePaused.value = true
                            } else {
                                val last = _transcript.value.messages.lastOrNull()
                                if (last != null && last.role == Role.ASSISTANT && last.content.isNotBlank() && last.id != lastSpokenId) {
                                    lastSpokenId = last.id
                                    val isGeneratedImage = com.warped.ui.chat.imagegen.ChatImageGeneration.promptOf(last) != null
                                    val spokenText = if (isGeneratedImage) {
                                        context.getString(R.string.hands_free_image_ready)
                                    } else {
                                        last.content
                                    }
                                    reader.toggle(last.id, spokenText)
                                    // If speech stripped to empty, resume listening directly.
                                    if (reader.speakingId.value == null && !_liveVoicePaused.value && !_isListening.value) {
                                        startDictation()
                                    }
                                } else if (!_liveVoicePaused.value && !_isListening.value) {
                                    startDictation()
                                }
                            }
                        }
                    }
                    wasGenerating = st.isGenerating
                }
            }
            viewModelScope.launch(coroutineExceptionHandler) {
                var previous: String? = null
                reader.speakingId.collect { id ->
                    if (previous != null && id == null && _handsFree.value && !_liveVoicePaused.value && !_input.value.isGenerating) {
                        if (suppressNextHandsFreeAutoResume) {
                            suppressNextHandsFreeAutoResume = false
                        } else if (!_isListening.value) {
                            handsFreeRetries = 0
                            startDictation()
                        }
                    }
                    previous = id
                }
            }
        }
        // Thermal protection: stop a LOCAL generation when the phone reaches a
        // critical temperature (the UI warns earlier, at HOT).
        thermalMonitor?.let { monitor ->
            monitor.start()
            viewModelScope.launch(coroutineExceptionHandler) {
                monitor.level.collect { level ->
                    if (level == com.warped.data.local.inference.ThermalMonitor.Level.CRITICAL &&
                        _input.value.isGenerating && activeModelSelection.localSelection.value.modelId != null
                    ) {
                        Timber.w("Chat: critical temperature — stopping local generation")
                        stopGeneration()
                        _events.tryEmit(ChatEvent.Snackbar(context.getString(R.string.thermal_stopped)))
                    }
                }
            }
        }
        // Restore persisted loaded instance ID
        activeModelSelection.activeModel.value?.instanceId?.let {
            updateConnection { state -> state.copy(loadedInstanceId = it) }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            chatRepository.observeConversations().collect { conversations ->
                updateConnection { it.copy(conversations = conversations) }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            parameterStore.parameters.collect { params ->
                updateConnection { it.copy(generationParameters = params) }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            localModelRepository.observeModels().collect { models ->
                // Auto-select: a fresh download/import leaves no selection,
                // which disables the chat input (NoModelSelected) until the
                // user finds Models & Endpoints. Mark the newest model
                // pending so chat is immediately usable — the engine mounts
                // on the first send, never on selection.
                // The toggle this replaces is gone: unloading happens
                // implicitly on switch/delete, never by hand.
                val selectedId = _connection.value.selectedLocalModelId
                    ?: activeModelSelection.localSelection.value.modelId
                pickAutoSelectModel(models, selectedId)
                    ?.takeIf { it !in autoSelectSeenPaths && !suppressAutoSelect }
                    ?.let { autoPick ->
                        autoSelectSeenPaths += autoPick
                        // Lazy load: mark pending only — the engine mounts
                        // on the first send. Never preload on selection.
                        activeModelSelection.selectLocalPending(autoPick)
                    }
                updateConnection { state ->
                    val activeLocalId = state.selectedLocalModelId
                    if (activeLocalId != null) {
                        val selectedModel = models.firstOrNull { it.filePath == activeLocalId }
                        val selectedExists = selectedModel != null
                        state.copy(
                            localModels = models,
                            selectedLocalModelId = activeLocalId.takeIf { selectedExists },
                            isLocalModelLoaded = selectedExists && state.isLocalModelLoaded
                        )
                    } else {
                        state.copy(localModels = models)
                    }
                }
                // Recompute capability-driven input flags: the selection
                // collectors fail open while this list is empty, which would
                // otherwise stick (e.g. Thinking visible on a text-only
                // model selected before the repo emitted).
                updateInput {
                    it.copy(
                        supportsThinking = supportsThinkingFor(
                            _connection.value.selectedLocalModelId,
                            _connection.value.selectedRemoteModelId
                        )
                    )
                }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            activeModelSelection.localSelection.collect { local ->
                val modelId = local.modelId
                val connected = local.isConnected
                // Lazy load: the spinner is the explicit load signal
                // (LocalSelection.isLoading), never the
                // selected-but-unconnected derivation — a pending
                // selection (marked, engine not yet mounted) shows
                // selected-not-loaded with the input enabled.
                val loading = local.isLoading
                val justConnected = modelId != null && connected

                if (justConnected) {
                    autoApplySmartPreset(modelId)
                }
                if (modelId == null) {
                    lastAutoAppliedModelId = null
                }
                // 2026-10-04: NO cold-start auto-mount. A fresh start with
                // no chat to restore leaves the (rehydrated, pending)
                // selection untouched and mounts nothing — the user picks
                // from the selector (mount on pick / on send / on chat
                // open covers every path: Casos 1-3). Auto-mounting here
                // loaded a model before the user could choose.
                updateConnection {
                    it.copy(
                        selectedLocalModelId = modelId,
                        isLocalModelLoaded = connected,
                        isLoadingModel = loading,
                        loadingModelName = modelId?.substringAfterLast("/") ?: it.loadingModelName,
                        // First-time copy (user decision 2026-10-02): true
                        // only when this path never completed a load in this
                        // process and the engine isn't already serving it.
                        loadingFirstTime = loading && modelId != null &&
                            modelId !in everLoadedPaths &&
                            engineManager.getActiveEngine()?.modelPath != modelId,
                        loadedInstanceId = local.instanceId ?: it.loadedInstanceId,
                        activeModelSupportsTools = supportsToolsFor(
                            localId = modelId,
                            remoteProvider = it.selectedRemoteProvider,
                            remoteId = it.selectedRemoteModelId,
                        ),
                    )
                }
                updateInput {
                    it.copy(supportsThinking = supportsThinkingFor(modelId, _connection.value.selectedRemoteModelId))
                }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            activeModelSelection.remoteSelection.collect { remote ->
                updateConnection {
                    it.copy(
                        selectedRemoteModelId = remote.modelId,
                        selectedRemoteProvider = remote.providerType,
                        activeModelSupportsTools = supportsToolsFor(
                            localId = it.selectedLocalModelId,
                            remoteProvider = remote.providerType,
                            remoteId = remote.modelId,
                        ),
                    )
                }
                updateInput {
                    it.copy(supportsThinking = supportsThinkingFor(_connection.value.selectedLocalModelId, remote.modelId))
                }
                // Remote parity with the cold-start mount: probe once per
                // endpoint so the light turns green by itself. Failures
                // stay red with a snackbar; the next send surfaces the
                // real error. Retry happens on reselection (or send).
                val remoteEid = remote.endpointId
                if (remote.modelId != null && remoteEid != null && remoteEid != lastProbedEndpointId) {
                    lastProbedEndpointId = remoteEid
                    updateConnection { it.copy(connectionStatus = ConnectionStatus.Connecting) }
                    viewModelScope.launch(coroutineExceptionHandler) {
                        probeRemoteEndpoint(remoteEid, remote.modelId)
                    }
                }
                if (remote.modelId == null) {
                    lastProbedEndpointId = null
                }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            activeModelSelection.activeModel.collect { activeModel ->
                if (activeModel != null) {
                    updateConnection {
                        it.copy(
                            selectedModelId = activeModel.modelId,
                            selectedProvider = activeModel.providerType,
                        )
                    }
                    updateTranscript { it.copy(error = null) }
                }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            endpointRepository.observeEndpoints().collect { endpoints ->
                updateConnection { it.copy(endpoints = endpoints) }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.syntaxTheme.collect { theme ->
                updateConnection { it.copy(codeTheme = theme) }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.codeFontScale.collect { scale ->
                updateConnection { it.copy(codeFontScale = scale) }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.thinkingEnabled.collect { enabled ->
                updateInput { it.copy(enableThinking = enabled, reasoningEnabled = enabled) }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.webGroundingEnabled.collect { enabled ->
                webGroundingEnabled = enabled
                updateConnection { it.copy(webGroundingEnabled = enabled) }
            }
        }
        // Phase 54 (RETRY-01): seed the validated-online flag from the same
        // NET_CAPABILITY_VALIDATED gate the fetcher uses.
        refreshConnectivity()
        // Phase 65 (VOICE-03): resolve recognizer availability off the main
        // thread; the input bar reads the cached speechAvailable flow.
        viewModelScope.launch(Dispatchers.IO) {
            _speechAvailable.value = getDictationManager().isAvailable()
        }
    }

    /**
     * Phase 54 (RETRY-01): re-read the fetcher's validated-connectivity gate
     * into input state. Called on init, after each send completes, and after
     * each retry completes/fails — never a live observer (reconnect alone
     * must NOT fetch, per the no-auto-retry lock). Best-effort: a gate
     * failure reads as offline, never a crash.
     */
    fun refreshConnectivity() {
        val online = try {
            fetcher.hasValidatedInternet()
        } catch (e: Exception) {
            Timber.w(e, "Chat: connectivity check failed, treating as offline")
            false
        }
        updateInput { it.copy(isValidatedOnline = online) }
    }

    /**
     * Phase 65 fix (WR-04): re-probe recognizer availability. The init probe
     * runs once; if the service is installed/enabled/updated afterwards (or
     * the first probe raced a slow package load) the mic would never appear
     * for the process lifetime. Called on ON_RESUME next to
     * [refreshConnectivity] — cheap, off the main thread, never on the
     * composition hot path.
     */
    fun refreshSpeechAvailability() {
        viewModelScope.launch(Dispatchers.IO) {
            _speechAvailable.value = getDictationManager().isAvailable()
        }
    }

    /**
     * Phase 53 (TOGGLE-01): tri-state per-chat override write. Applies to the
     * next send only — history is never refetched. Before the first send
     * (no conversation row yet) the value is held as [pendingWebOverride]
     * and applied at [ensureConversation].
     */
    fun setWebOverride(override: Boolean?) {
        val conversationId = _transcript.value.conversationId
        if (conversationId == null) {
            pendingWebOverride = override
            updateConnection { it.copy(webOverride = override) }
            _events.tryEmit(
                ChatEvent.Snackbar(context.getString(R.string.snack_web_pref_updated)),
            )
            return
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                chatRepository.setWebOverride(conversationId, override)
                updateConnection { it.copy(webOverride = override) }
                _events.tryEmit(
                    ChatEvent.Snackbar(context.getString(R.string.snack_web_pref_updated)),
                )
            } catch (e: Exception) {
                Timber.e(e, "Chat: setWebOverride failed")
            }
        }
    }

    fun clearInput() {
        updateInputTextExternal { it.copy(inputText = "") }
    }

    fun sendMessage(text: String, images: List<Uri> = emptyList(), audioBytes: ByteArray? = null) {
        // Active creative audio modes (Voice Synthesis / Music Generation) route directly into their engines.
        val audioMode = creativeAudio.activeMode.value
        if (audioMode != null && text.isNotBlank() && !_input.value.isGenerating) {
            stopDictation()
            val trimmed = text.trim()
            when (audioMode) {
                com.warped.ui.chat.creative.CreativeAudioKind.VOICE -> {
                    if (!creativeAudio.isVoiceModelInstalled()) {
                        creativeAudio.clearMode()
                        _events.tryEmit(ChatEvent.Snackbar(context.getString(R.string.creative_voice_not_installed)))
                        return
                    }
                    creativeAudio.generateVoice(trimmed)
                }
                com.warped.ui.chat.creative.CreativeAudioKind.MUSIC -> {
                    if (!creativeAudio.isMusicModelInstalled()) {
                        creativeAudio.clearMode()
                        _events.tryEmit(ChatEvent.Snackbar(context.getString(R.string.creative_music_not_installed)))
                        return
                    }
                    creativeAudio.generateMusic(trimmed)
                }
            }
            return
        }
        // `this.images`: the attachment parameter shadows the image-generation delegate.
        if (this.images.mode.value && this.images.available && text.isNotBlank() && !_input.value.isGenerating) {
            if (!this.images.modelInstalled()) {
                this.images.toggleMode()
                _events.tryEmit(ChatEvent.Snackbar(context.getString(R.string.imagegen_not_installed_notice)))
                return
            }
            stopDictation()
            val trimmed = text.trim()
            if (images.isNotEmpty()) {
                this.images.generateWithPhotoUri(prompt = trimmed, displayText = trimmed, photoUri = images.first())
            } else {
                this.images.generate(trimmed)
            }
            return
        }
        // Explicit slash commands for voice (/speak, /voz) and music (/music, /musica).
        val trimmedForSlash = text.trim()
        if (audioMode == null && !this.images.mode.value && !_input.value.isGenerating && audioBytes == null) {
            val speakArg = listOf("/speak ", "/voz ").firstNotNullOfOrNull { pfx ->
                if (trimmedForSlash.startsWith(pfx, ignoreCase = true)) trimmedForSlash.substring(pfx.length).trim() else null
            }
            if (!speakArg.isNullOrBlank() && creativeAudio.voiceAvailable) {
                if (!creativeAudio.isVoiceModelInstalled()) {
                    _events.tryEmit(ChatEvent.Snackbar(context.getString(R.string.creative_voice_not_installed)))
                    return
                }
                stopDictation()
                creativeAudio.generateVoice(script = speakArg, displayText = trimmedForSlash)
                return
            }
            val musicArg = listOf("/music ", "/musica ").firstNotNullOfOrNull { pfx ->
                if (trimmedForSlash.startsWith(pfx, ignoreCase = true)) trimmedForSlash.substring(pfx.length).trim() else null
            }
            if (!musicArg.isNullOrBlank() && creativeAudio.musicAvailable) {
                if (!creativeAudio.isMusicModelInstalled()) {
                    _events.tryEmit(ChatEvent.Snackbar(context.getString(R.string.creative_music_not_installed)))
                    return
                }
                stopDictation()
                creativeAudio.generateMusic(prompt = musicArg, displayText = trimmedForSlash)
                return
            }
        }
        // Explicit slash commands (/imagine, /imagen, /image, /draw, /dibuja) remain direct user commands.
        // Natural-language chat turns are never regex-hijacked behind the model's back.
        val isExplicitImageSlash = trimmedForSlash.startsWith("/imagine ", ignoreCase = true) ||
            trimmedForSlash.startsWith("/imagen ", ignoreCase = true) ||
            trimmedForSlash.startsWith("/image ", ignoreCase = true) ||
            trimmedForSlash.startsWith("/draw ", ignoreCase = true) ||
            trimmedForSlash.startsWith("/dibuja ", ignoreCase = true)
        if (!this.images.mode.value &&
            isExplicitImageSlash &&
            this.images.available &&
            !_input.value.isGenerating &&
            audioBytes == null &&
            _attachedDocument.value?.takeIf { it.status == AttachStatus.READY } == null
        ) {
            if (!this.images.modelInstalled()) {
                _events.tryEmit(ChatEvent.Snackbar(context.getString(R.string.imagegen_not_installed_notice)))
                return
            }
            val detectedPrompt = com.warped.ui.chat.imagegen.ImageIntentDetector.extractPrompt(trimmedForSlash)
            if (detectedPrompt != null) {
                stopDictation()
                if (images.isNotEmpty()) {
                    this.images.generateWithPhotoUri(
                        prompt = detectedPrompt,
                        displayText = trimmedForSlash,
                        photoUri = images.first(),
                        captionTitle = detectedPrompt,
                    )
                } else {
                    this.images.generate(
                        prompt = detectedPrompt,
                        displayText = trimmedForSlash,
                        captionTitle = detectedPrompt,
                    )
                }
                return
            }
        }
        // CR-03: sending while listening tears the recognizer down first.
        // Otherwise it keeps listening with no on-screen stop affordance
        // (the mic hides while generating) and its late results pollute
        // the fresh empty draft. Defense in depth next to the
        // screen-level stop in ChatScreen onSend; committed partial text
        // stays in the draft and is sent normally.
        stopDictation()
        val state = snapshot()
        // Phase 70 (70-02): capture the attachment synchronously — the
        // turn consumes this instance (a mid-turn re-pick replaces state
        // for the NEXT send, never the in-flight one).
        val sentDocument = _attachedDocument.value
        val sendableDocument = sentDocument?.takeIf { it.status == AttachStatus.READY }

        val effectiveModelId = state.selectedLocalModelId ?: state.selectedRemoteModelId
        val effectiveProvider = state.selectedLocalModelId?.let { ProviderType.LITE_RT_LM }
            ?: state.selectedRemoteProvider

        if (text.isBlank() && images.isEmpty() && audioBytes == null && sendableDocument == null) return
        if (effectiveModelId == null || effectiveProvider == null) {
            updateTranscript { it.copy(error = ChatError.NoModelSelected) }
            return
        }

        if (state.modelUnavailable) {
            updateTranscript { it.copy(error = ChatError.ModelUnavailable) }
            return
        }

        val imageDataUrls = images.mapNotNull { uriToBase64(it) }
        // Phase 69 Plan 01 (VMSG-04/08): gated voice-send block. A voice
        // turn on a gated configuration is blocked with reason — this runs
        // BEFORE holder consumption so the holders and draft state are
        // untouched on block (draft kept, identical for text-only and
        // remote). Text/image turns bypass the block.
        if (audioBytes != null && voiceSendGate.value != GateState.Allowed) {
            voiceGateReason()?.let { _events.tryEmit(ChatEvent.Snackbar(it)) }
            return
        }
        // Phase 68 Plan 02 (VMSG-06): stamp the kept clip's path + duration
        // (captured by sendVoiceMessage into the send-time holders) onto the
        // user message so the persisted Room row carries playback metadata.
        // Text/image sends leave the fields null/0. Consumed only for audio
        // turns — a text send racing a voice send never steals the holders.
        val voicePath = if (audioBytes != null) lastSentVoicePath else null
        val voiceDuration = if (audioBytes != null) lastSentVoiceDurationMs else 0L
        // Phase 69 Plan 02 (VMSG-07): stamp the frozen transcript holder
        // onto voice turns (persisted by the existing EntityMappers into
        // the 17-18 transcript column, hydrated on history load for free).
        // Text/image sends leave it null. Consumed only for audio turns.
        val voiceTranscript = if (audioBytes != null) lastSentVoiceTranscript else null
        if (audioBytes != null) {
            lastSentVoicePath = null
            lastSentVoiceDurationMs = 0L
            lastSentVoiceTranscript = null
        }
        val userMessage = ChatMessage(
            role = Role.USER,
            content = text.trim(),
            imageUris = imageDataUrls,
            audioPath = voicePath,
            audioDurationMs = voiceDuration,
            transcript = voiceTranscript,
        )
        updateTranscript { it.copy(messages = it.messages + userMessage, isStreaming = true) }
        // 56-02: fresh turn clears any stale tool row (same position as the
        // 47 toolCallActive reset).
        updateInputTextExternal { it.copy(inputText = "", isGenerating = true, toolCallActive = null) }

        // CR-02: cancel any in-flight turn before starting a new one — otherwise
        // two collectors interleave tokens into one bubble and activeHelper is
        // clobbered (Stop then only halts the newest turn's transport).
        // Phase 50: also cancel any in-flight grounding fetch Call.
        try { fetcher.cancel() } catch (e: Exception) { Timber.e(e, "Chat: prior fetch cancel failed") }
        generationJob?.let {
            try { activeHelper?.stopResponse() } catch (e: Exception) { Timber.e(e, "Chat: prior stopResponse failed") }
            it.cancel()
        }
        generationJob = null
        activeHelper = null
        // Phase 54 (RETRY-01): a new send supersedes any in-flight retry —
        // same pre-cancel position as generationJob so a retry can never
        // write rows for a turn the new send is replacing.
        retryJob?.cancel()
        retryJob = null
        // WR-04: atomic increment — @Volatile ++ is a non-atomic read-modify-write.
        val turnId = generationSeq.incrementAndGet()
        generationJob = viewModelScope.launch(coroutineExceptionHandler) {
            // Phase 70 fix (WR-02): set immediately before runInference
            // collection; see the finally below.
            var consumed = false
            // Streaming persistence: the in-progress answer is written to a
            // draft row every few seconds and completed at Done, so a killed
            // process or a Stop never loses what was already generated.
            var draftRowId: Long? = null
            var draftConversationId: Long? = null
            var lastDraftSave = System.currentTimeMillis()
            var latestVisibleContent = ""
            var turnFinished = false
            // Foreground keep-alive (shortService) for the whole turn so a
            // backgrounded answer is not killed with the process.
            generationKeepAlive?.begin()
            try {
                // Lazy model load (quick-task lazy-model-load): selection
                // only marks pending — the engine mounts here on the first
                // send, then the turn generates. Remote path untouched.
                if (effectiveProvider == ProviderType.LITE_RT_LM) {
                    val modelFile = java.io.File(effectiveModelId)
                    if (!modelFile.exists()) {
                        updateTranscript {
                            it.copy(
                                messages = it.messages.filterNot { m -> m.id == userMessage.id },
                                error = ChatError.DownloadModelFirst,
                                isStreaming = false
                            )
                        }
                        updateInputTextExternal { it.copy(isGenerating = false, inputText = text) }
                        return@launch
                    }
                    if (engineManager.getActiveEngine()?.modelPath != effectiveModelId) {
                        activeModelSelection.markLocalLoading(effectiveModelId)
                        preloadLocalModel(effectiveModelId)
                    }
                    if (engineManager.getActiveEngine()?.modelPath != effectiveModelId) {
                        // Load failed: preloadLocalModel already reported it
                        // via the modelLoadError banner (memory guard
                        // included) — setting a transcript error too stacked
                        // a second identical Snackbar on top (device report:
                        // double "Not enough memory"). The transcript error
                        // stays only as a backstop for the impossible case
                        // where preload failed silently. The traffic light
                        // stays RED via selected-not-loaded either way.
                        val backstop = if (_connection.value.modelLoadError == null) {
                            ChatError.Unknown(context.getString(R.string.error_unknown_short))
                        } else {
                            null
                        }
                        updateTranscript {
                            it.copy(
                                messages = it.messages.filterNot { m -> m.id == userMessage.id },
                                error = backstop,
                                isStreaming = false
                            )
                        }
                        updateInputTextExternal { it.copy(isGenerating = false, inputText = text) }
                        return@launch
                    }
                }
                val conversationId = ensureConversation(
                    text,
                    hasMedia = images.isNotEmpty() || audioBytes != null || sendableDocument != null,
                )
                draftConversationId = conversationId
                chatRepository.saveMessage(conversationId, userMessage)
                // 2026-10-04: first send claims the fresh (model-less) row
                // for the chosen model — history keeps which model served
                // each chat. Best-effort: never breaks the turn.
                if (conversationId == freshConversationId) {
                    freshConversationId = null
                    try {
                        val bindEndpointId = if (effectiveProvider == ProviderType.LITE_RT_LM) {
                            0L
                        } else {
                            state.endpoints.firstOrNull {
                                it.apiType == effectiveProvider && it.modelId == effectiveModelId
                            }?.id
                                ?: endpointRepository.getActive()
                                    ?.takeIf { it.apiType == effectiveProvider && it.modelId == effectiveModelId }?.id
                                ?: 0L
                        }
                        chatRepository.updateConversationBinding(
                            conversationId,
                            effectiveProvider,
                            effectiveModelId,
                            bindEndpointId,
                        )
                    } catch (e: Exception) {
                        Timber.w(e, "Chat: fresh row bind failed")
                    }
                }

                // Phase 52 (FETCH-01..FETCH-03): multi-URL grounding fan-out —
                // detect → fan-out → augment. Same position as the v2.2 hook
                // (after save, before helper resolution). History keeps
                // persisted originals; only the outgoing request's current
                // message carries the augmented text. Providers/helpers stay
                // untouched (prompt-prefix augmentation only).
                var requestUserText = userMessage.content
                var groundedSources: List<String> = emptyList()
                var groundedSourceDetails: List<GroundedSource> = emptyList()
                // Quick-task (image-grid): ephemeral render list for the
                // image grid. Set on image-intent Grounded turns only;
                // never persisted (same ephemeral contract as the rows).
                var groundedImages: List<String> = emptyList()
                // Quick-task (agentic-rows): per-turn tool-source
                // accumulator. Loop drivers (local `runToolLoop`,
                // `CompatToolLoop`, OpenAI/Anthropic inline loops) emit one
                // `ToolCompleted` per executed search/fetch call carrying
                // the call's structured rows; they union here (first-seen
                // order, distinct by URL — same union semantics as the
                // fetch/search branches) and merge with the pre-search
                // details on Done below. The always-on VM pre-search runs
                // on every grounded turn INCLUDING armed ones (floor); loop
                // ToolCompleted rows union with the pre-search details on
                // Done, so armed turns normally carry both sources.
                val loopSourceDetails = mutableListOf<GroundedSource>()
                // Quick-task (loop-images): per-turn loop-image
                // accumulator. Loop drivers emit one `ToolCompleted` per
                // executed search call carrying the call's fused search
                // `images[]`; they union here (first-seen order, distinct)
                // and merge with the pre-search `groundedImages` on Done
                // below. The always-on VM pre-search runs on every grounded
                // turn INCLUDING armed ones, so armed turns normally carry
                // both pre-search and loop image sources.
                val loopImages = mutableListOf<String>()
                val loopToolRecords = mutableListOf<com.warped.domain.model.ToolCallRecord>()
                val generatedToolImages = mutableListOf<String>()
                var generatedToolAudioPath: String? = null
                var generatedToolAudioDurationMs = 0L
                var modelOnlyNotice: ModelOnlyNotice? = null
                var modelOnlySourceCount: Int = 1
                // Grounding precedence (threat T-53-05): single decision
                // at the top of the hook — the per-chat override read ONCE
                // for this send (never a hot Flow: avoids mid-turn flips and
                // recomposition storms), then the global default-ON. False
                // skips grounding entirely with the model-only behavior
                // unchanged.
                val perChatOverride = try {
                    chatRepository.getWebOverride(conversationId)
                } catch (e: Exception) {
                    Timber.w(e, "Chat: override read failed, falling back to global")
                    null
                }
                // Model-driven tooling contract: the app NEVER pre-fetches URLs or
                // pre-searches on the model's behalf. Only tool-capable models receive
                // tools (web_search, web_fetch, read_text_file, search_library,
                // calculate, get_current_datetime) and decide themselves when to call them.
                // Non-tool-capable models run purely on weights with zero spoofed tooling.

                val selectedProvider = effectiveProvider
                val modelId = effectiveModelId

                // Validate model capabilities (allowlist-verified — never the
                // raw LocalModel.capabilities all-true default).
                if (selectedProvider == ProviderType.LITE_RT_LM) {
                    val capabilities = verifiedLocalCapabilities(modelId)
                    if (capabilities == null) {
                        Timber.w("ChatVM: capabilities unknown for $modelId — skipping media gate")
                    } else {
                        if (images.isNotEmpty() && !capabilities.vision) {
                            updateTranscript {
                                it.copy(
                                    error = ChatError.Unknown(context.getString(R.string.error_no_vision)),
                                    isStreaming = false
                                )
                            }
                            updateInput { it.copy(isGenerating = false) }
                            return@launch
                        }
                        if (audioBytes != null && !capabilities.audio) {
                            updateTranscript {
                                it.copy(
                                    error = ChatError.Unknown(context.getString(R.string.error_no_audio)),
                                    isStreaming = false
                                )
                            }
                            updateInput { it.copy(isGenerating = false) }
                            return@launch
                        }
                    }
                }

                // (Lazy load above already mounted the engine when the
                // selection was pending, and rejected missing files before
                // persisting.)

                // The LOCAL branch below is a mandatory exhaustive reference to
                // the deprecated legacy entry (persisted rows may still carry
                // it) — not new use.
                @Suppress("DEPRECATION")
                val helper = when (selectedProvider) {
                    ProviderType.LOCAL,
                    ProviderType.LITE_RT_LM -> providerRouter.resolveLocalHelper(
                        selectedProvider,
                        modelId
                    )
                    else -> {
                        val selectedEndpointId = activeModelSelection.remoteSelection.value.endpointId
                        val activeEndpoint = (if (selectedEndpointId != null) {
                            state.endpoints.firstOrNull { it.id == selectedEndpointId }
                        } else null)
                            ?: state.endpoints.firstOrNull {
                                it.apiType == selectedProvider && it.modelId == modelId
                            }
                            ?: endpointRepository.getActive()?.takeIf {
                                it.apiType == selectedProvider
                            }
                            ?: state.endpoints.firstOrNull { it.apiType == selectedProvider }
                            ?: throw IllegalStateException("No endpoint selected")

                        providerRouter.resolveHelper(activeEndpoint, modelId)
                    }
                }

                // RUNTIME-04: initialize() is idempotent on the helper — if the helper
                // already serves this model, it is a no-op. We call it from sendMessage
                // so the unified chat path is self-contained.
                //
                // 46-01 RUNTIME-14: retain the serving helper so stopGeneration() can
                // reach stopResponse() (transport-level halt).
                activeHelper = helper
                helper.initialize(modelId)
                // Loading-flag heal, selected-but-unconnected ONLY: the
                // provider lazy-loads the engine without touching
                // selection, which would leave the traffic light spinning
                // ("Loading…") forever on an auto-selected model. Reconcile
                // engine truth into selection. Skipped when already
                // connected (the historically tested steady state) or
                // remote — refreshActiveBackend touches the engine manager,
                // which strict test doubles don't stub.
                if (selectedProvider == ProviderType.LITE_RT_LM &&
                    activeModelSelection.localSelection.value.let { it.modelId != null && !it.isConnected }
                ) {
                    refreshActiveBackend()
                }

                // Phase 50: the persisted history keeps original text; the
                // outgoing request's current message carries the augmented
                // text for BOTH local and remote paths — including the
                // always-on SYSTEM_PROMPT on grounded turns with no pasted
                // URLs (groundedSources is empty there, so the gate is
                // doGround, not source count).
                //
                // Quick-task (agentic-rows) HISTORY-SEMANTICS DECISION
                // (explicit — no silent choice): KEEP-AS-IS. Room keeps the
                // ORIGINAL user text (saved at send time) and only the
                // outgoing request's current message carries augmented text.
                // Trade-off: (a) history stays clean and remote replay stays
                // token-lean — no stale fused blocks are ever re-sent or
                // persisted; (b) the local native conversation DOES reuse
                // Message.tool results engine-side across turns (acquire),
                // so stale context can linger there, and stateless remote
                // replays see prior-turn citations without blocks; (c)
                // per-turn conversation resets would buy freshness at the
                // cost of multi-turn coherence + reload latency, and history
                // rewrites are forbidden. The re-search prompt rule
                // (TOOL_USE_SYSTEM_HINT + SYSTEM_PROMPT + web_search tool
                // description) is therefore the freshness mechanism: the
                // model must treat each new message independently and
                // re-search instead of answering from stale results.
                // On-device multi-turn confirmation still pending.
                // Phase 70 (70-02): document attachment fusion — the SAME
                // fused string feeds the local path and the remote
                // ChatRequest path below (provider differences stay behind
                // the capability matrix). READY fuses the block, registers
                // the Fuentes row (filename label + truncation metadata,
                // preview on the bounded text), and binds the turn block
                // for explicit `read_text_file` calls; UNSUPPORTED/FAILED
                // send text-only — the unsupported notice already fired at
                // pick time, the failed/empty notice fires here at send
                // time (UI-SPEC Surface 3 contract). Send is never
                // dead-ended.
                if (sentDocument?.status == AttachStatus.FAILED) {
                    _events.tryEmit(
                        ChatEvent.Snackbar(
                            context.getString(R.string.doc_reader_failed, sentDocument.filename),
                        ),
                    )
                }
                val modelCallsTools = supportsToolsFor(
                    localId = if (selectedProvider == ProviderType.LITE_RT_LM) modelId else null,
                    remoteProvider = if (selectedProvider != ProviderType.LITE_RT_LM) selectedProvider else null,
                    remoteId = if (selectedProvider != ProviderType.LITE_RT_LM) modelId else null,
                )
                val sentDocBlock: String? = sendableDocument?.block
                if (sendableDocument != null) {
                    if (modelCallsTools) {
                        // Tool-capable models receive a compact attachment pointer and call
                        // `read_text_file` themselves instead of stuffing raw text into the prompt.
                        requestUserText = buildString {
                            if (requestUserText.isNotBlank()) {
                                append(requestUserText)
                                append("\n\n")
                            }
                            append("[Attached document: \"${sendableDocument.filename}\". Call read_text_file with filename=\"${sendableDocument.filename}\" if you need to read its contents.]")
                        }
                    } else {
                        // Non-tool models receive bounded direct attachment text (user-attached file).
                        requestUserText = DocumentPrompt.augmentWithDocument(requestUserText, sendableDocument.block)
                    }
                    groundedSourceDetails = groundedSourceDetails + GroundedSource(
                        url = DOCUMENT_SOURCE_PREFIX + sendableDocument.filename,
                        extractedText = sendableDocument.text,
                        status = GroundedSourceStatus.OK,
                        snippet = sendableDocument.truncatedAt?.let {
                            context.getString(R.string.doc_reader_showing_first, it)
                        },
                    )
                    sendableDocument.truncatedAt?.let { n ->
                        _events.tryEmit(
                            ChatEvent.Snackbar(
                                context.getString(
                                    R.string.doc_reader_truncated,
                                    n,
                                    sendableDocument.filename,
                                ),
                            ),
                        )
                    }
                }
                // Library RAG: tool-capable local models call `search_library` on demand
                // instead of pre-stuffing BM25 chunks into every turn; non-tool/remote paths
                // keep direct library context fusion when enabled.
                if (!(modelCallsTools && selectedProvider == ProviderType.LITE_RT_LM)) {
                    libraryContext?.invoke(userMessage.content, state.generationParameters.contextSize, state.generationParameters.maxTokens)?.let { lib ->
                        requestUserText = lib.fuse(requestUserText, userMessage.content)
                        groundedSourceDetails = groundedSourceDetails + lib.sources
                    }
                }
                val historyMessages = _transcript.value.messages
                // Gate on "the user text was augmented" (grounding OR a fused
                // document), not on doGround alone — with web grounding off the
                // attached document was silently dropped from the request.
                val baseMessages = if (requestUserText != userMessage.content && historyMessages.isNotEmpty()) {
                    historyMessages.dropLast(1) + historyMessages.last().copy(content = requestUserText)
                } else {
                    historyMessages
                }
                // Per-chat system prompt leads the request (never persisted as
                // a transcript row). Stable id so the context window keeps it.
                val chatSystemPrompt = _systemPrompt.value
                val requestMessages = if (chatSystemPrompt != null) {
                    listOf(ChatMessage(id = "system-prompt", role = Role.SYSTEM, content = chatSystemPrompt)) + baseMessages
                } else baseMessages
                val request = ChatRequest(
                    messages = requestMessages,
                    parameters = _connection.value.generationParameters.copy(
                        reasoningEnabled = _input.value.reasoningEnabled
                    ),
                    images = imageDataUrls,
                    audioBytes = audioBytes,
                    // 56-02: per-chat override travels so the provider
                    // computes its own loop-arming (it has no
                    // conversationId to read the row itself).
                    webOverride = perChatOverride,
                    // 70-02: turn-bound document block for the
                    // `read_text_file` executor branch (all drivers).
                    documentBlock = sentDocBlock,
                    // System prompt is part of the identity: editing it rebuilds
                    // the local engine conversation (it only applies at creation).
                    historyKey = "$conversationId:${historyEpoch.get()}:${chatSystemPrompt?.hashCode() ?: 0}",
                )
                // Phase 49 (DEL-01): single-turn chat — no skills, no tool
                // loop, no no-tool-support notice. Legacy Role.TOOL history
                // rows replay provider-side as plain text.
                val tokenBuffer = mutableListOf<String>()
                var lastEmitTime = System.currentTimeMillis()

                val rawBuffer = StringBuilder()
                val reasoningActive = _input.value.reasoningEnabled
                val modelMayThink = state.localModels.firstOrNull { it.filePath == modelId }?.capabilities?.reasoning == true
                // Verified-only thinker gate (not the hardcoded
                // LocalModel.capabilities above, true for everything):
                // drives live think routing — provisional thought goes
                // to the Thinking panel mid-stream only for models with
                // observed in-band reasoning. R1 distills always think;
                // the toggle governs display, never generation.
                val modelThinks = modelId.substringAfterLast("/").let { fileName ->
                    try {
                        modelAllowlistRepository.findByModelFile(fileName)?.capabilities?.supportsThinking == true
                    } catch (e: Exception) {
                        Timber.w(e, "ChatVM: allowlist think lookup failed")
                        false
                    }
                } == true
                // Provisional live routing ONLY for dedicated reasoners:
                // R1 distills always think, so tag-less mid-stream text
                // is thought. Hybrids (SmolLM3, no name marker) answer
                // directly when the question is simple — that text must
                // stream in the bubble, reaching the panel only once
                // think markers are actually seen.
                val alwaysThinks = modelId.substringAfterLast("/").let { fileName ->
                    try {
                        val entryName = modelAllowlistRepository.findByModelFile(fileName)?.name ?: ""
                        modelThinks && hasReasoningMarker(entryName)
                    } catch (e: Exception) {
                        false
                    }
                } == true
                Timber.d("ChatVM: sendMessage reasoningActive=%b modelMayThink=%b modelThinks=%b", reasoningActive, modelMayThink, modelThinks)
                // Quick-task (live-thinking): native thought deltas stream
                // here DURING generation (Thinking), not just at Done.
                // liveThought is the streamed authoritative mirror of the
                // provider's thought accumulator (same deltas, same
                // no-separator join — no parsing needed, so deltas append
                // directly and only the UI emit is throttled). tagReasoning
                // carries the last <think>-tag parse so both branches
                // resolve the live panel with Done-branch precedence
                // (tags win, native thought fills when tags are absent).
                val liveThought = StringBuilder()
                var tagReasoning = ""
                var lastThoughtEmitTime = System.currentTimeMillis()

                // 46-01 RUNTIME-13: the ONE real collection — the helper's cold flow is
                // shared per-turn (shareIn replay=1 scoped to the generation job
                // itself, never in @Singleton helpers/Router) and the accumulator
                // below is the single collector. Rotation-safe: collection lives in
                // the ViewModel (survives config change); replay covers UI
                // re-subscription with no duplicate upstream work.
                // Phase 70 fix (WR-02): the turn consumes the attachment
                // only from here — validation early-returns above (missing
                // model, load failure, capability gates) leave the chip
                // intact for the next send.
                consumed = true
                helper.runInference(
                    request = request,
                    enableThinking = _input.value.enableThinking && _input.value.supportsThinking,
                // Collected directly (cold flow). A per-turn shareIn never
                // completes, so the turn coroutine stayed suspended until the
                // NEXT send/Stop: the finally below (attachment clear,
                // connectivity refresh) never ran on a normal Done, and a
                // stream ending without Done/Error left the spinner stuck.
                ).collect { token ->

                    when (token) {
                        // Phase 56 (56-02): live tool-execution rows from the
                        // manual loops. Non-null ToolStatus sets the
                        // transient row (query/URL display, provider
                        // formatted); null clears it. ToolCompleted carries
                        // the call's persistable Fuentes rows
                        // (quick-task agentic-rows) — accumulated across
                        // the turn (union, first-seen order, distinct by
                        // URL) for the Done save below. Transient status
                        // handling is untouched. Rows NEVER become
                        // Role.TOOL transcript rows (Phase 49 DEL-01);
                        // Delta/parseThinkBlocks accumulation below stays
                        // untouched.
                        is StreamToken.ToolStatus -> updateInput { it.copy(toolCallActive = token.toolName) }
                        is StreamToken.ToolCompleted -> {
                            updateInput { it.copy(toolCallActive = null) }
                            // Quick-task (tool-failure-note): a failed tool
                            // call surfaces one transient, auto-clearing,
                            // non-persisted note via the existing Snackbar
                            // precedent — cleared implicitly (one-shot
                            // event, never written to the transcript).
                            token.errorReason?.let { reason ->
                                _events.tryEmit(ChatEvent.Snackbar(reason))
                            }
                            for (source in token.sources) {
                                if (loopSourceDetails.none { it.url == source.url }) {
                                    loopSourceDetails += source
                                }
                            }
                            // Quick-task (loop-images): union the call's
                            // fused images (first-seen order, distinct).
                            for (image in token.images) {
                                if (image !in loopImages) {
                                    loopImages += image
                                }
                            }
                            token.record?.let { rec ->
                                loopToolRecords += rec
                                rec.generatedImageDataUrl?.let { img ->
                                    if (img !in generatedToolImages) {
                                        generatedToolImages += img
                                    }
                                }
                                rec.generatedAudioPath?.let { path ->
                                    generatedToolAudioPath = path
                                    generatedToolAudioDurationMs = rec.generatedAudioDurationMs
                                }
                            }
                        }
                        is StreamToken.Delta -> {
                            tokenBuffer.add(token.content)
                            val now = System.currentTimeMillis()
                            if (now - lastEmitTime >= 16) {
                                val chunk = tokenBuffer.joinToString("")
                                rawBuffer.append(chunk)
                                val (cleanContent, reasoning) = parseThinkBlocks(
                                    rawBuffer.toString(),
                                    reasoningActive,
                                    live = true,
                                    modelThinks = alwaysThinks,
                                )
                                // Quick-task (live-thinking): a text flush
                                // must not blank an in-flight native thought
                                // panel — fall back to the streamed thought
                                // when the text carries no <think> tags
                                // (identical to Done-branch precedence).
                                tagReasoning = reasoning
                                updateTranscript {
                                    it.copy(
                                        streamingContent = cleanContent,
                                        streamingReasoning = tagReasoning.ifEmpty { liveThought.toString() },
                                    )
                                }
                                tokenBuffer.clear()
                                lastEmitTime = now
                                latestVisibleContent = cleanContent
                                if (now - lastDraftSave >= DRAFT_SAVE_INTERVAL_MS && cleanContent.isNotBlank()) {
                                    lastDraftSave = now
                                    draftConversationId = conversationId
                                    draftRowId = runCatching {
                                        chatRepository.upsertAssistantDraft(conversationId, draftRowId, cleanContent)
                                    }.getOrNull()?.takeIf { it > 0 } ?: draftRowId
                                }
                            }
                        }
                        // Quick-task (live-thinking): native thought deltas
                        // update the Thinking panel live, throttled like
                        // content (50ms). Done stays the final — the
                        // streamed value reconciles to Done.reasoning.
                        is StreamToken.Thinking -> {
                            if (token.delta.isNotEmpty()) {
                                liveThought.append(token.delta)
                                val now = System.currentTimeMillis()
                                if (now - lastThoughtEmitTime >= 32) {
                                    lastThoughtEmitTime = now
                                    updateTranscript {
                                        it.copy(
                                            streamingReasoning = tagReasoning.ifEmpty { liveThought.toString() },
                                        )
                                    }
                                }
                            }
                        }
                        is StreamToken.Done -> {
                            rawBuffer.append(tokenBuffer.joinToString(""))
                            val (finalClean, finalReasoning) = parseThinkBlocks(rawBuffer.toString(), reasoningActive)
                            val content = if (finalClean.isBlank()) finalClean else finalClean.trimStart()
                            // Phase 49 (DEL-01): single-turn only — the turn
                            // persists exactly one assistant message. Legacy
                            // Role.TOOL rows are read-only history, never
                            // produced here.
                            if (content.isNotBlank() ||
                                finalReasoning.isNotBlank() ||
                                !token.reasoning.isNullOrBlank() ||
                                generatedToolImages.isNotEmpty() ||
                                generatedToolAudioPath != null ||
                                loopToolRecords.isNotEmpty()
                            ) {
                                // Quick-task (agentic-rows): loop-turn rows
                                // merge with the pre-search details in the
                                // SAME shape (details union distinct by URL,
                                // first-seen order; ok-URL list mirrors the
                                // okUrls-only convention of the fetch/search
                                // branches). Armed turns carry loop rows
                                // only; pre-search turns carry pre-search
                                // rows only; zero-tool turns stay sourceless.
                                val loopOkUrls = loopSourceDetails
                                    .filter { it.status == GroundedSourceStatus.OK }
                                    .map { it.url }
                                val allSources = (groundedSources + loopOkUrls).distinct()
                                val allDetails = (groundedSourceDetails + loopSourceDetails)
                                    .distinctBy { it.url }
                                // Quick-task (loop-images): loop-turn images
                                // merge with the pre-search list (pre-search
                                // keeps precedence, first-seen order).
                                // Ephemeral — never persisted (toEntity
                                // untouched, no migration).
                                val allImages = (groundedImages + loopImages).distinct()
                                val assistantMessage = ChatMessage(
                                    role = Role.ASSISTANT,
                                    content = content,
                                    tokenCount = content.length / 4,
                                    reasoning = finalReasoning.ifEmpty { token.reasoning },
                                    stats = token.stats,
                                    imageUris = generatedToolImages.toList(),
                                    audioPath = generatedToolAudioPath,
                                    audioDurationMs = generatedToolAudioDurationMs,
                                    groundedSources = allSources,
                                    groundedSourceDetails = allDetails,
                                    groundedImages = allImages,
                                    modelOnlyNotice = modelOnlyNotice,
                                    modelOnlySourceCount = modelOnlySourceCount,
                                    toolCalls = loopToolRecords.toList(),
                                )
                                updateTranscript {
                                    it.copy(
                                        messages = it.messages + assistantMessage,
                                        streamingContent = "",
                                        streamingReasoning = "",
                                        isStreaming = false
                                    )
                                }
                                // 56-02: turn Done clears the transient tool row.
                                updateInput { it.copy(isGenerating = false, toolCallActive = null) }
                                // Phase 53 (SRC-02/threat T-53-07): persist rows
                                // post-fetch, pre-inference-visibility. Failure
                                // is non-blocking — Timber plus the UI-SPEC
                                // Snackbar, chat continues, preview may degrade
                                // post-restart only. Quick-task
                                // (agentic-rows): the IDENTICAL path serves
                                // loop turns — same call, same
                                // replaceSources-safe one-shot save (the
                                // retry path keeps owning replaceSources;
                                // this turn never rewrites history), same
                                // Snackbar, same post-restart preview.
                                var turnPersisted = false
                                turnFinished = true
                                try {
                                    val draft = draftRowId
                                    if (draft != null) {
                                        chatRepository.finalizeAssistantDraft(conversationId, draft, assistantMessage, allDetails)
                                    } else if (allDetails.isNotEmpty()) {
                                        chatRepository.saveMessageWithSources(
                                            conversationId,
                                            assistantMessage,
                                            allDetails,
                                        )
                                    } else {
                                        chatRepository.saveMessage(conversationId, assistantMessage)
                                    }
                                    turnPersisted = true
                                } catch (e: Exception) {
                                    Timber.e(e, "Chat: failed to persist assistant sources")
                                    _events.tryEmit(
                                        ChatEvent.Snackbar(
                                            context.getString(R.string.snack_sources_not_saved),
                                        ),
                                    )
                                }
                                // Phase 66 (RATE-01): ambient review —
                                // fire-and-forget child launch off the turn
                                // path (never a suspend on this path); a
                                // null Activity handle skips silently
                                // (previews/tests). WR-05: only persisted
                                // user-visible turns advance the counter —
                                // a turn whose save failed was never
                                // persisted, so it must not count. (Loop
                                // drivers emit ToolCompleted into this same
                                // turn; exactly one Done runs per user
                                // turn, so no loop-turn flag is needed.)
                                if (generatedToolImages.isNotEmpty() && selectedProvider == ProviderType.LITE_RT_LM) {
                                    refreshActiveBackend()
                                }
                                if (turnPersisted) {
                                    viewModelScope.launch(coroutineExceptionHandler) {
                                        try {
                                            val activity = reviewActivityProvider?.invoke()
                                                ?: return@launch
                                            reviewHelper.maybePrompt(activity)
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            // WR-01/IN-02: already logged
                                            // inside ReviewHelper — stay
                                            // silent, never swallow
                                            // cancellation.
                                        }
                                    }
                                }
                            } else {
                                // Silent turn: clear streaming state, drop orphan draft row,
                                // and restore composer draft (unless in Live Voice where stale
                                // composer text would concatenate onto the next spoken utterance).
                                turnFinished = true
                                draftRowId?.let { id ->
                                    runCatching { chatRepository.deleteAssistantDraft(id) }
                                    draftRowId = null
                                }
                                updateTranscript {
                                    it.copy(
                                        streamingContent = "",
                                        streamingReasoning = "",
                                        isStreaming = false
                                    )
                                }
                                updateInputTextExternal {
                                    it.copy(
                                        isGenerating = false,
                                        toolCallActive = null,
                                        inputText = if (_handsFree.value) "" else text,
                                    )
                                }
                                _events.tryEmit(
                                    ChatEvent.Snackbar(
                                        context.getString(R.string.empty_answer_notice)
                                    )
                                )
                            }
                        }
                        is StreamToken.Error -> {
                            // An errored turn has no answer: drop its draft row
                            // so the DB matches what the transcript shows.
                            turnFinished = true
                            draftRowId?.let { id ->
                                runCatching { chatRepository.deleteAssistantDraft(id) }
                                draftRowId = null
                            }
                            updateTranscript {
                                it.copy(
                                    error = ChatError.Network(token.message),
                                    streamingContent = "",
                                    streamingReasoning = "",
                                    isStreaming = false
                                )
                            }
                            updateInput { it.copy(isGenerating = false, toolCallActive = null) }
                        }
                        // Phase 57 UI-review fix: the tools-unsupported
                        // retry notice routes on this typed token — never
                        // on exact-string match of render copy, so copy
                        // edits can't silently re-route the informational
                        // notice into the hard-error banner above. The
                        // turn continues to a plain retry + Done.
                        is StreamToken.ToolsUnsupported -> {
                            modelOnlyNotice = ModelOnlyNotice.TOOLS_UNSUPPORTED
                        }
                    }
                }
                // Upstream ended without a terminal token (Done/Error): never
                // leave the UI in a generating state.
                if (_input.value.isGenerating && turnId == generationSeq.get()) {
                    updateTranscript { it.copy(isStreaming = false, streamingContent = "", streamingReasoning = "") }
                    updateInput { it.copy(isGenerating = false, toolCallActive = null) }
                }
            } catch (e: CancellationException) {
                // CR-01: Stop means stop — user-initiated cancel is not an error.
                // Rethrow so structured concurrency observes cancellation; the
                // finally (stale-seq guard) still runs on the rethrow path.
                throw e
            } catch (e: Exception) {
                updateTranscript {
                    it.copy(
                        error = ChatError.Network(e.message ?: "Unknown error"),
                        isStreaming = false
                    )
                }
                updateInput { it.copy(isGenerating = false, toolCallActive = null) }
            } finally {
                generationKeepAlive?.end()
                // Stopped / cancelled mid-answer: keep what was generated —
                // persisted (NonCancellable: we are in a cancelled coroutine)
                // and shown in the transcript, instead of silently vanishing.
                val partial = latestVisibleContent
                val convId = draftConversationId
                if (!turnFinished && partial.isNotBlank() && convId != null) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        val id = runCatching {
                            chatRepository.upsertAssistantDraft(convId, draftRowId, partial)
                        }.getOrNull()
                        if (_transcript.value.conversationId == convId) {
                            updateTranscript {
                                it.copy(
                                    messages = it.messages + ChatMessage(
                                        id = id?.takeIf { v -> v > 0 }?.toString() ?: java.util.UUID.randomUUID().toString(),
                                        role = Role.ASSISTANT,
                                        content = partial,
                                    ),
                                    streamingContent = "",
                                    streamingReasoning = "",
                                    isStreaming = false,
                                )
                            }
                        }
                    }
                }
                // 46-01: clear the serving helper on turn end — but only if no newer
                // turn has started since (stale-finally guard via turnId/seq).
                if (turnId == generationSeq.get()) activeHelper = null
                // Phase 70 (70-02) + fix (WR-02): per-turn attachment — clear
                // the consumed instance only (ref-equality: a newer pick
                // replacing it mid-turn survives for the next send), and
                // only when the turn actually consumed it (validation
                // early-returns preserve the chip).
                if (consumed && sentDocument != null && _attachedDocument.value === sentDocument) {
                    _attachedDocument.value = null
                }
                // Phase 54 (RETRY-01): the send may have crossed a
                // connectivity transition — refresh the Reintentar gate.
                refreshConnectivity()
            }
        }
    }

    /**
     * Phase 54 (RETRY-01): message-scoped foreground retry for
     * OFFLINE-grounded turns. Sources-only attach on success: refetch via the
     * same [MultiUrlFetcher.fetchAll] entry point, persist rows via
     * [ChatRepository.replaceSources] (never a re-save), clear the notice and
     * render Fuentes — assistant text byte-identical, no
     * [GroundingPrompt.augment], no inference call. AllFailed leaves the
     * transcript untouched (banner + retry intact). Guards (threats T-54-02/
     * T-54-04): OFFLINE-only eligibility re-checked on data (not UI
     * visibility); taps while a fetch is in flight are no-ops; validated
     * connectivity re-checked synchronously (stale flag → hide, no fetch).
     */
    fun retryGrounding(assistantMessageId: String) {
        // WR-03: never run a network fan-out concurrently with token
        // streaming — the send path is strictly sequential
        // (fetch-then-infer), so retry refuses while generating or
        // streaming. Mirrored in the banner gate (ModelOnlyBanner).
        if (_input.value.isFetchingWeb || _input.value.isGenerating) return
        if (_transcript.value.isStreaming) return
        // WR-02: synchronous overlap guard — checked on the caller
        // thread before launch. isFetchingWeb is set inside the
        // coroutine (async dispatch), so rapid double-taps both observed
        // false and raced; retryJob.isActive closes that window. A
        // completed job needs no cancel, so the pre-cancel is gone —
        // an active job no-ops above instead of racing startup.
        if (retryJob?.isActive == true) return
        if (!fetcher.hasValidatedInternet()) {
            refreshConnectivity()
            return
        }
        var myJob: Job? = null
        myJob = viewModelScope.launch(
            context = coroutineExceptionHandler,
            start = kotlinx.coroutines.CoroutineStart.LAZY,
        ) {
            val msgs = _transcript.value.messages
            val idx = msgs.indexOfFirst {
                it.id == assistantMessageId && it.modelOnlyNotice == ModelOnlyNotice.OFFLINE
            }
            // OFFLINE-only gate on data: stale taps on FETCH_FAILED turns
            // (or unknown ids) return without fetching.
            if (idx <= 0) return@launch
            val conversationId = _transcript.value.conversationId ?: return@launch
            // OFFLINE turns persist zero source rows, so re-derive the
            // turn's original URLs from the nearest preceding USER message
            // (persisted content survives restarts; ephemeral groundedUrls
            // are long gone).
            val userContent = msgs.take(idx).lastOrNull { it.role == Role.USER }?.content
                ?: return@launch
            val urls = UrlDetector.allUrls(userContent)
            if (urls.isEmpty()) return@launch
            updateInput {
                it.copy(
                    // WR-01: isGenerating surfaces the existing Stop button
                    // during retry (matching the Leyendo chip copy) and
                    // disables Send mid-retry; stopGeneration() semantics
                    // unchanged. Cleared in the owned finally below.
                    isGenerating = true,
                    isFetchingWeb = true,
                    webFetchProgress = WebFetchProgress(
                        done = 0,
                        total = urls.size,
                        perSource = urls.map { url ->
                            SourceFetchState(url, PerSourceStatus.LOADING)
                        },
                    ),
                )
            }
            try {
                val contextSize = _connection.value.generationParameters.contextSize
                when (
                    val result = multiUrlFetcher.fetchAll(
                        urls = urls,
                        contextSize = contextSize,
                        onProgress = { done, total ->
                            updateInput { s ->
                                s.copy(
                                    webFetchProgress = s.webFetchProgress?.copy(
                                        done = done,
                                        total = total,
                                    ),
                                )
                            }
                        },
                    )
                ) {
                    is MultiUrlResult.Fused -> {
                        val details = if (result.details.isNotEmpty()) {
                            result.details
                        } else {
                            buildSourceDetails(urls, result)
                        }
                        try {
                            chatRepository.replaceSources(
                                conversationId,
                                msgs[idx].createdAt,
                                details,
                            )
                        } catch (e: Exception) {
                            Timber.e(e, "Chat: retry failed to persist sources")
                        }
                        updateTranscript { s ->
                            s.copy(
                                messages = s.messages.mapIndexed { i, m ->
                                    if (i == idx) {
                                        m.copy(
                                            modelOnlyNotice = null,
                                            groundedSources = result.okUrls,
                                            groundedSourceDetails = details,
                                        )
                                    } else {
                                        m
                                    }
                                },
                            )
                        }
                    }
                    is MultiUrlResult.AllFailed -> Unit
                }
            } finally {
                // WR-02: stale-finally guard — only the owning job clears
                // state and refreshes. A cancelled job (Stop / new send,
                // which null retryJob first) must not clobber flags a newer
                // turn or retry set after it.
                if (retryJob === myJob) {
                    retryJob = null
                    updateInput { it.copy(isGenerating = false, isFetchingWeb = false, webFetchProgress = null) }
                    refreshConnectivity()
                }
            }
        }
        retryJob = myJob
        myJob.start()
    }

    /**
     * 46-01 RUNTIME-14: Stop means stop. Transport-stop FIRST (socket/native halt
     * via the serving helper — no trailing tokens, no fake Error), then
     * scope-cancel (shareIn upstream), then streaming-state reset. Both handles
     * are nulled so an immediate follow-up sendMessage resolves a fresh helper
     * with no stale handle (pitfall 2). Safe when idle.
     */
    fun stopGeneration() {
        // WR-05: snapshot-then-null so a stale Stop never clobbers a newer turn's
        // transport started after this call was dispatched.
        // Phase 50: cancel the in-flight grounding fetch BEFORE the helper's
        // transport stop (same snapshot-then-null ordering).
        try { fetcher.cancel() } catch (e: Exception) { Timber.e(e, "Chat: fetch cancel failed") }
        toolConfirmationGate?.cancelPending()
        images.cancel()
        creativeAudio.cancel()
        val helper = activeHelper
        activeHelper = null
        try {
            helper?.stopResponse()
        } catch (e: Exception) {
            Timber.e(e, "Chat: stopResponse failed")
        }
        generationJob?.cancel()
        generationJob = null
        // Phase 54 (RETRY-01): Stop during retry returns to the queued
        // state — cancel the retry scope; the transcript is untouched so the
        // OFFLINE banner + Reintentar survive with zero extra work.
        retryJob?.cancel()
        retryJob = null
        updateTranscript { it.copy(
            isStreaming = false,
            streamingContent = "",
            streamingReasoning = ""
        ) }
        // 56-02: Stop clears the transient tool row (single-cancel-path:
        // generationJob cancel + fetcher.cancel() above already reach the
        // provider loop and in-flight sockets; this only drops the row).
        updateInput { it.copy(isGenerating = false, isFetchingWeb = false, webFetchProgress = null, toolCallActive = null) }
    }

    private var selectConversationJob: Job? = null

    fun selectConversation(conversationId: Long) {
        // Stop any active Live Voice session before switching chats so TTS/mic never
        // speak or reactivate on the newly opened conversation.
        endLiveVoice()
        // An answer still streaming for the previous chat would otherwise
        // render into (and append to) the newly opened one.
        if (_input.value.isGenerating) stopGeneration()
        // Phase 70 fix (WR-03): per-turn attachment must not leak across
        // conversation boundaries — invalidate any in-flight SAF read too.
        attachSeq.incrementAndGet()
        _attachedDocument.value = null
        selectConversationJob?.cancel()
        selectConversationJob = viewModelScope.launch(coroutineExceptionHandler) {
            val result = chatRepository.loadConversation(conversationId)
            if (result != null) {
                val (conversation, messages) = result
                _systemPrompt.value = conversation.systemPrompt?.takeIf { it.isNotBlank() }

                // BUG-02: Only unload if the conversation's model differs from the currently loaded engine.
                // If the same model is already loaded, keep it warm and skip the reload cost.
                val activeModelPath = engineManager.getActiveEngine()?.modelPath
                val needsReload = conversation.modelId != null &&
                    conversation.providerType == ProviderType.LITE_RT_LM &&
                    activeModelPath != conversation.modelId

                if (needsReload) {
                    engineManager.scheduleUnload()
                }

                val modelMissing = conversation.modelId != null && !isModelAvailable(conversation.modelId, conversation.providerType)
                // Phase 53 (TOGGLE-01): per-conversation override read once per
                // open (never hot-observed). Missing rows / DB failure fall
                // back to inherit (null) without breaking the open.
                val webOverride = try {
                    chatRepository.getWebOverride(conversation.id)
                } catch (e: Exception) {
                    Timber.w(e, "Chat: override read failed on open, using inherit")
                    null
                }
                updateTranscript {
                    it.copy(
                        conversationId = conversation.id,
                        messages = messages,
                        streamingContent = "",
                        streamingReasoning = "",
                        error = null,
                    )
                }
                // 2026-10-04 title-heal on open: a row still titled "New
                // Chat" while carrying user text is retitled from its
                // first user message — the drawer shows the beginning of
                // what was written, never a stale placeholder.
                if (isDefaultTitle(conversation.title)) {
                    messages.firstOrNull { it.role == Role.USER }
                        ?.content?.takeIf { it.isNotBlank() }?.let { firstText ->
                            try {
                                chatRepository.updateConversationTitle(
                                    conversation.id,
                                    conversationTitle(firstText, hasMedia = false),
                                )
                            } catch (e: Exception) {
                                Timber.w(e, "Chat: open-time retitle failed")
                            }
                        }
                }
                updateConnection {
                    val isLocalConv = conversation.providerType == ProviderType.LITE_RT_LM
                    val supportsTools = if (conversation.modelId != null && !modelMissing) {
                        supportsToolsFor(
                            localId = if (isLocalConv) conversation.modelId else null,
                            remoteProvider = if (!isLocalConv) conversation.providerType else null,
                            remoteId = if (!isLocalConv) conversation.modelId else null,
                        )
                    } else {
                        false
                    }
                    it.copy(
                        selectedLocalModelId = if (isLocalConv) conversation.modelId else null,
                        selectedRemoteModelId = if (!isLocalConv) conversation.modelId else null,
                        selectedRemoteProvider = if (!isLocalConv) conversation.providerType else null,
                        conversationModelId = conversation.modelId,
                        conversationProviderType = conversation.providerType,
                        modelUnavailable = modelMissing,
                        webOverride = webOverride,
                        activeModelSupportsTools = supportsTools,
                    )
                }
                if (conversation.modelId != null && !modelMissing) {
                    if (conversation.providerType == ProviderType.LITE_RT_LM) {
                        // Mark pending first; the background mount below
                        // (Caso 2) takes it from here.
                        activeModelSelection.selectLocalPending(conversation.modelId)
                        // 2026-10-04 single-selection invariant: opening a
                        // local chat drops any stale remote selection at the
                        // SOURCE (flow), or its next emission resurrects a
                        // second active model (phantom probe, wrong-engine
                        // sends). Future remote picks re-probe fresh.
                        activeModelSelection.clearRemote()
                        lastProbedEndpointId = null
                    } else {
                        // 2026-10-04 stuck-RED fix: opening a chat ALWAYS
                        // re-pings its endpoint (server may have come up
                        // since the last probe). The collector skips the
                        // probe when the endpoint id matches the last
                        // probed one, so reset the guard first — otherwise
                        // a once-failed probe stays red forever.
                        lastProbedEndpointId = null
                        // 2026-10-04 single-selection invariant (mirror):
                        // opening a remote chat drops any stale LOCAL
                        // selection at the source — or its next emission
                        // resurrects a phantom mount/Loading row mid-chat
                        // (and a double selection routes sends wrong).
                        // The device engine is freed outright (a no-op
                        // when idle): remote turns never need it.
                        activeModelSelection.disconnectLocal()
                        try {
                            engineManager.scheduleUnload()
                        } catch (e: Exception) {
                            Timber.e(e, "Chat: open-remote unload failed")
                        }
                        val endpoint = if (conversation.endpointId != 0L) {
                            endpointRepository.getById(conversation.endpointId)
                        } else {
                            endpointRepository.getActive()
                        }
                        if (endpoint != null) {
                            if (endpointRepository.getActive()?.id != endpoint.id) {
                                endpointRepository.activateEndpoint(endpoint.id)
                            }
                            activeModelSelection.selectRemote(conversation.modelId, conversation.providerType, endpoint.id)
                            // Probe directly: reselecting identical values
                            // conflates in the flow (no emission), so the
                            // collector alone would skip the re-ping.
                            // Exactly-once either way: the guard below makes
                            // a concurrent collector emission stand down.
                            updateConnection {
                                it.copy(connectionStatus = ConnectionStatus.Connecting)
                            }
                            lastProbedEndpointId = endpoint.id
                            viewModelScope.launch(coroutineExceptionHandler) {
                                probeRemoteEndpoint(endpoint.id, conversation.modelId)
                            }
                        }
                    }
                    // User decision: opening a chat loads its local
                    // model in the background (except on low-RAM phones, below) (loading indicator on, input
                    // locked until mounted). The first send never waits
                    // on a cold mount. Already-mounted same model is
                    // skipped; remote conversations mount nothing (helpers
                    // resolve per send). The memory guard inside preload
                    // reports via banner instead of loading when RAM is
                    // short.
                    // ≤3 GB phones: no eager mount on open (owner decision
                    // 2026-11-27) — the model loads on the first send, so just
                    // opening the app/chat never claims 0.6–2.5 GB.
                    val lowRam = runCatching { engineManager.isLowRamDevice() }.getOrDefault(false)
                    val convModelSize = _connection.value.localModels
                        .firstOrNull { it.filePath == conversation.modelId }?.sizeBytes
                    val fitsForEagerMount = convModelSize == null || memoryChecker.canLoadModel(convModelSize)
                    if (!lowRam && fitsForEagerMount &&
                        conversation.providerType == ProviderType.LITE_RT_LM &&
                        engineManager.getActiveEngine()?.modelPath != conversation.modelId) {
                        val mountPath = conversation.modelId
                        activeModelSelection.markLocalLoading(mountPath)
                        viewModelScope.launch(coroutineExceptionHandler) {
                            preloadLocalModel(mountPath)
                        }
                    }
                }
                activeModelSelection.saveLastConversation(conversation.id)
                refreshActiveBackend()
            }
        }
    }

    fun newConversation(preserveSelection: Boolean = false) {
        endLiveVoice()
        _systemPrompt.value = null
        // 2026-10-04: New chat stops everything first — an in-flight
        // turn must never stream its answer into the fresh chat (nor
        // keep the transport/engine busy while the user picks).
        stopGeneration()
        if (!preserveSelection) {
            // 2026-10-04: free EVERYTHING, server-side included — a previous
            // remote model must not linger on the server GPU. Fire-and-forget
            // off-main (cleanUp blocks on the unload call); the state below
            // already reads unloaded, so nothing waits on it.
            val loadedInstance = _connection.value.loadedInstanceId
            val remoteProvider = _connection.value.selectedRemoteProvider
            val remoteModel = _connection.value.selectedRemoteModelId
            if (loadedInstance != null && remoteProvider == ProviderType.LM_STUDIO && remoteModel != null) {
                viewModelScope.launch(coroutineExceptionHandler + Dispatchers.IO) {
                    try {
                        val endpoint = endpointRepository.getActive()
                            ?.takeIf { it.apiType == remoteProvider && it.modelId == remoteModel }
                            ?: return@launch
                        val helper = providerRouter.resolveHelper(endpoint, remoteModel)
                        val lm = helper as? LmStudioHelper ?: return@launch
                        if (lm.getInstanceId() == loadedInstance) lm.cleanUp()
                    } catch (e: Exception) {
                        Timber.e(e, "Chat: new-chat server unload failed")
                    }
                }
            }
            unloadLocalModels()
            // 2026-10-04: New chat drops the model entirely — memory is
            // freed above and BOTH selections clear, so the user must pick
            // from the existing selector (collectors drive the connection
            // to unselected: input locked, traffic light GRAY). Persisted
            // selections are removed too, so a restart also opens unselected.
            activeModelSelection.disconnectLocal()
            activeModelSelection.clearRemote()
            // 2026-10-04: freeze the auto-select seen-set on today's files
            // so the observeModels hook does NOT reselect behind the user's
            // back; a genuinely NEW download/import (path never seen) still
            // auto-selects. Remote re-probes on next pick.
            autoSelectSeenPaths += _connection.value.localModels.map { it.filePath }
            suppressAutoSelect = true
            lastProbedEndpointId = null
        }
        pendingWebOverride = null
        // Phase 70 fix (WR-03): see selectConversation — same leak guard.
        attachSeq.incrementAndGet()
        _attachedDocument.value = null
        updateTranscript {
            it.copy(
                conversationId = null,
                messages = emptyList(),
                streamingContent = "",
                streamingReasoning = "",
                error = null
            )
        }
        updateConnection {
            it.copy(
                conversationModelId = null,
                conversationProviderType = null,
                modelUnavailable = false,
                webOverride = null,
                // The server instance is being unloaded above; drop the
                // handle now so a later switch never unloads it twice.
                loadedInstanceId = null,
            )
        }
        // 2026-10-04: the fresh chat exists in DB immediately — UNBOUND
        // (no model). The picker opens with nothing preselected; the
        // first send claims the row for the chosen model (see
        // sendMessage). An already-empty fresh row is reused instead of
        // littering one empty row per tap.
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                val reuse = freshConversationId?.takeIf {
                    chatRepository.loadConversation(it) != null
                } ?: runCatching { chatRepository.findReusableEmptyConversation() }.getOrNull()
                // A reused empty row must not carry a prompt set before the reset.
                if (reuse != null) runCatching { chatRepository.setSystemPrompt(reuse, null) }
                val id = reuse ?: chatRepository.createConversation(
                    title = context.getString(R.string.new_chat),
                    providerType = ProviderType.LITE_RT_LM,
                    modelId = null,
                    endpointId = 0,
                )
                // Both paths are the fresh row: the first send must claim it
                // (bind the model) — a DB-reused row skipped the claim and the
                // chat reopened with no model.
                freshConversationId = id
                activeModelSelection.saveLastConversation(id)
                updateTranscript { it.copy(conversationId = id) }
            } catch (e: Exception) {
                Timber.e(e, "Chat: fresh row creation failed")
            }
        }
    }

    fun updateInput(text: String) {
        updateInput { it.copy(inputText = text) }
    }

    /**
     * External input-text write (2026-10-04): send-clear, draft restore,
     * dictation commit, empty-answer restore. Bumps [ChatInputState]
     * .inputTextGeneration so the input bar adopts the text exactly once;
     * the typing path ([updateInput]) never bumps, so mid-edit keystrokes
     * (including IME compositions) can never be overwritten by a stale
     * prop — the "undeletable last letter" class. Internal for tests.
     */
    internal fun updateInputTextExternal(op: (ChatInputState) -> ChatInputState) {
        updateInput { state -> op(state).copy(inputTextGeneration = state.inputTextGeneration + 1) }
    }

    /**
     * Phase 65 fix (WR-03): cursor position reported by the input bar's
     * TextFieldValue selection. Dictation inserts here; -1 (unknown)
     * falls back to end-of-text.
     */
    fun updateInputCursor(position: Int) {
        lastKnownCursor = position
    }

    /**
     * Per-conversation composer drafts: switching chats stashes the
     * unsent composer (text, images, send-bytes, document, settled voice
     * draft) under the conversation being left (null = fresh new chat)
     * and restores the target's stash — nothing typed is ever lost or
     * leaked into another chat. Session-scoped (in-memory map, never
     * Room): a restart starts every composer empty.
     *
     * Voice policy: only a SETTLED kept clip is stashed (path + duration
     * + frozen transcript holder); an in-flight recording keep landing
     * after the switch behaves as before (global draft, same as today —
     * nothing lost). Playback and dictation stop at the switch so audio
     * and trailing partials never bleed into the new chat.
     */
    data class VoiceDraftSnapshot(
        val path: String,
        val durationMs: Long,
        val transcript: String?,
        val unavailable: Boolean,
    )

    data class ChatDraft(
        val text: String = "",
        val images: List<Uri> = emptyList(),
        val audioBytes: ByteArray? = null,
        val document: AttachedDocument? = null,
        val voice: VoiceDraftSnapshot? = null,
    )

    private val conversationDrafts = mutableMapOf<Long?, ChatDraft>()

    /**
     * Regenerate the last answer: drop the trailing assistant reply and its
     * user turn (DB + transcript) and send that user text again. Text-only
     * turns (attachments are not re-sent).
     */
    fun regenerateLastAnswer() {
        if (_input.value.isGenerating) return
        val messages = _transcript.value.messages
        val lastUserIndex = messages.indexOfLast { it.role == Role.USER }
        if (lastUserIndex < 0) return
        val userText = messages[lastUserIndex].content
        if (userText.isBlank()) return
        // A generated image answer regenerates as an image (new seed), not as text.
        val last = messages.lastOrNull()
        val imagePrompt = com.warped.ui.chat.imagegen.ChatImageGeneration.promptOf(last)
        if (imagePrompt != null && images.available && !images.modelInstalled()) {
            _events.tryEmit(ChatEvent.Snackbar(context.getString(R.string.imagegen_not_installed_notice)))
            return
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            // Await DB truncation before re-sending so deleteMessagesFrom can never race
            // and wipe the newly persisted regenerated turn.
            truncateFromSuspend(lastUserIndex)
            if (imagePrompt != null && images.available) {
                val title = last!!.content.substringBefore("\n").substringAfter(": ", "").ifBlank { null }
                val userPhoto = messages[lastUserIndex].imageUris.firstOrNull()
                val strength = com.warped.ui.chat.imagegen.ChatImageGeneration.strengthOf(last)
                val source = if (strength != null && userPhoto != null) {
                    withContext(Dispatchers.IO) {
                        com.warped.ui.chat.imagegen.ChatImageGeneration.bitmapOf(userPhoto)
                    }
                } else null
                images.generate(
                    imagePrompt, displayText = userText, captionTitle = title,
                    source = source, strength = strength ?: 0.8f,
                    userImages = if (source != null) listOfNotNull(userPhoto) else emptyList(),
                )
            } else {
                sendMessage(userText)
            }
        }
    }

    /**
     * Edit a user message: its text returns to the composer and the
     * conversation is cut from that message on (no branches), so sending
     * continues from the edited question.
     */
    fun editUserMessage(messageId: String) {
        if (_input.value.isGenerating) return
        val messages = _transcript.value.messages
        val index = messages.indexOfFirst { it.id == messageId && it.role == Role.USER }
        if (index < 0) return
        val text = messages[index].content
        truncateFrom(index)
        updateInputTextExternal { it.copy(inputText = text) }
    }

    private fun truncateFrom(index: Int) {
        val removed = _transcript.value.messages.drop(index)
        if (removed.isEmpty()) return
        val conversationId = _transcript.value.conversationId
        val fromMillis = removed.first().createdAt.toEpochMilli()
        historyEpoch.incrementAndGet()
        updateTranscript { it.copy(messages = it.messages.take(index), error = null) }
        viewModelScope.launch(coroutineExceptionHandler) {
            if (conversationId != null) {
                runCatching { chatRepository.deleteMessagesFrom(conversationId, fromMillis) }
                    .onFailure { Timber.w(it, "Chat: truncate failed") }
            }
            withContext(Dispatchers.IO) {
                removed.mapNotNull { it.audioPath }.forEach { deleteVoiceClipFile(it) }
            }
        }
    }

    private suspend fun truncateFromSuspend(index: Int) {
        val removed = _transcript.value.messages.drop(index)
        if (removed.isEmpty()) return
        val conversationId = _transcript.value.conversationId
        val fromMillis = removed.first().createdAt.toEpochMilli()
        historyEpoch.incrementAndGet()
        updateTranscript { it.copy(messages = it.messages.take(index), error = null) }
        if (conversationId != null) {
            runCatching { chatRepository.deleteMessagesFrom(conversationId, fromMillis) }
                .onFailure { Timber.w(it, "Chat: truncate failed") }
        }
        withContext(Dispatchers.IO) {
            removed.mapNotNull { it.audioPath }.forEach { deleteVoiceClipFile(it) }
        }
    }

    /** Pending text shared in from another app (null when none / no inbox in tests). */
    val sharedText: kotlinx.coroutines.flow.StateFlow<String?> =
        sharedTextInbox?.pending ?: kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /**
     * Called by the VISIBLE chat screen only: several chat destinations (and
     * ViewModels) are created on a cold start, so consuming in init let a
     * short-lived instance swallow the share.
     */
    fun applySharedText(text: String) {
        sharedDraftOverride = text
        updateInputTextExternal { it.copy(inputText = text) }
    }

    private val _systemPrompt = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** System prompt of the open conversation (null = none). */
    val systemPrompt: kotlinx.coroutines.flow.StateFlow<String?> = _systemPrompt

    /** Sets/clears the open chat's system prompt and persists it on its row. */
    fun setSystemPrompt(prompt: String?) {
        val clean = prompt?.trim()?.takeIf { it.isNotEmpty() }
        _systemPrompt.value = clean
        val id = _transcript.value.conversationId ?: return
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                chatRepository.setSystemPrompt(id, clean)
            } catch (e: Exception) {
                Timber.w(e, "Chat: system prompt save failed")
            }
        }
    }

    /**
     * Quick parameter edit from the chat: applies to the next turn and, for a
     * local model, persists on that model (same path as the Models screen).
     */
    fun saveActiveModelParameters(params: GenerationParameters) {
        viewModelScope.launch(coroutineExceptionHandler) {
            parameterStore.update(params)
            updateConnection { it.copy(generationParameters = params) }
            val path = activeModelSelection.localSelection.value.modelId ?: return@launch
            runCatching {
                localModelRepository.getByFilePath(path)?.let { localModelRepository.updateParameters(it.id, params) }
            }.onFailure { Timber.w(it, "Chat: saving model parameters failed") }
        }
    }

    /** User-saved personas (name → instructions). */
    val savedPersonas: kotlinx.coroutines.flow.StateFlow<List<Pair<String, String>>> =
        (runCatching { advancedPreferences.personas }.getOrNull() ?: kotlinx.coroutines.flow.flowOf(emptyList()))
            .catch { emit(emptyList()) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun savePersona(name: String, prompt: String) {
        viewModelScope.launch(coroutineExceptionHandler) { advancedPreferences.savePersona(name, prompt) }
    }

    fun deletePersona(name: String) {
        viewModelScope.launch(coroutineExceptionHandler) { advancedPreferences.deletePersona(name) }
    }

    /** Device thermal level (NONE when unavailable). */
    val thermalLevel: kotlinx.coroutines.flow.StateFlow<com.warped.data.local.inference.ThermalMonitor.Level> =
        thermalMonitor?.level ?: kotlinx.coroutines.flow.MutableStateFlow(com.warped.data.local.inference.ThermalMonitor.Level.NONE)

    /** On-device image generation quality preset (Fast 1× / Balanced 2× / High 4×). */
    val imageQuality: StateFlow<com.warped.data.local.imagegen.ImageQuality> =
        (runCatching { advancedPreferences.imageQuality }.getOrNull()
            ?: kotlinx.coroutines.flow.flowOf(com.warped.data.local.imagegen.ImageQuality.DEFAULT))
            .catch { emit(com.warped.data.local.imagegen.ImageQuality.DEFAULT) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, com.warped.data.local.imagegen.ImageQuality.DEFAULT)

    fun setImageQuality(quality: com.warped.data.local.imagegen.ImageQuality) {
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.setImageQuality(quality)
        }
    }

    fun cycleImageQuality() {
        val next = when (imageQuality.value) {
            com.warped.data.local.imagegen.ImageQuality.FAST -> com.warped.data.local.imagegen.ImageQuality.BALANCED
            com.warped.data.local.imagegen.ImageQuality.BALANCED -> com.warped.data.local.imagegen.ImageQuality.HIGH
            com.warped.data.local.imagegen.ImageQuality.HIGH -> com.warped.data.local.imagegen.ImageQuality.FAST
        }
        setImageQuality(next)
    }

    /** Aspect ratio for GGML diffusion checkpoints (1:1 / 2:3 / 3:2). */
    val imageAspectRatio: StateFlow<com.warped.data.local.imagegen.ImageAspectRatio> =
        (runCatching { advancedPreferences.imageAspectRatio }.getOrNull()
            ?: kotlinx.coroutines.flow.flowOf(com.warped.data.local.imagegen.ImageAspectRatio.DEFAULT))
            .catch { emit(com.warped.data.local.imagegen.ImageAspectRatio.DEFAULT) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, com.warped.data.local.imagegen.ImageAspectRatio.DEFAULT)

    fun setImageAspectRatio(ratio: com.warped.data.local.imagegen.ImageAspectRatio) {
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.setImageAspectRatio(ratio)
        }
    }

    fun cycleImageAspectRatio() {
        val next = when (imageAspectRatio.value) {
            com.warped.data.local.imagegen.ImageAspectRatio.SQUARE -> com.warped.data.local.imagegen.ImageAspectRatio.PORTRAIT
            com.warped.data.local.imagegen.ImageAspectRatio.PORTRAIT -> com.warped.data.local.imagegen.ImageAspectRatio.LANDSCAPE
            com.warped.data.local.imagegen.ImageAspectRatio.LANDSCAPE -> com.warped.data.local.imagegen.ImageAspectRatio.SQUARE
        }
        setImageAspectRatio(next)
    }

    /** Neural voice synthesis quality preset (Fast 5× / Balanced 8× / Studio 12×). */
    val voiceQuality: StateFlow<com.warped.data.local.voicegen.VoiceQuality> =
        (runCatching { advancedPreferences.voiceQuality }.getOrNull()
            ?: kotlinx.coroutines.flow.flowOf(com.warped.data.local.voicegen.VoiceQuality.DEFAULT.key))
            .map { com.warped.data.local.voicegen.VoiceQuality.fromKey(it) }
            .catch { emit(com.warped.data.local.voicegen.VoiceQuality.DEFAULT) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, com.warped.data.local.voicegen.VoiceQuality.DEFAULT)

    fun setVoiceQuality(quality: com.warped.data.local.voicegen.VoiceQuality) {
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.setVoiceQuality(quality.key)
        }
    }

    fun cycleVoiceQuality() {
        val next = when (voiceQuality.value) {
            com.warped.data.local.voicegen.VoiceQuality.FAST -> com.warped.data.local.voicegen.VoiceQuality.BALANCED
            com.warped.data.local.voicegen.VoiceQuality.BALANCED -> com.warped.data.local.voicegen.VoiceQuality.STUDIO
            com.warped.data.local.voicegen.VoiceQuality.STUDIO -> com.warped.data.local.voicegen.VoiceQuality.FAST
        }
        setVoiceQuality(next)
    }

    /** Neural music generation quality preset (Fast / Balanced / Studio CFG 3.5 + top-P 0.90). */
    val musicQuality: StateFlow<com.warped.data.local.musicgen.MusicQuality> =
        (runCatching { advancedPreferences.musicQuality }.getOrNull()
            ?: kotlinx.coroutines.flow.flowOf(com.warped.data.local.musicgen.MusicQuality.DEFAULT.key))
            .map { com.warped.data.local.musicgen.MusicQuality.fromKey(it) }
            .catch { emit(com.warped.data.local.musicgen.MusicQuality.DEFAULT) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, com.warped.data.local.musicgen.MusicQuality.DEFAULT)

    fun setMusicQuality(quality: com.warped.data.local.musicgen.MusicQuality) {
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.setMusicQuality(quality.key)
        }
    }

    fun cycleMusicQuality() {
        val next = when (musicQuality.value) {
            com.warped.data.local.musicgen.MusicQuality.FAST -> com.warped.data.local.musicgen.MusicQuality.BALANCED
            com.warped.data.local.musicgen.MusicQuality.BALANCED -> com.warped.data.local.musicgen.MusicQuality.STUDIO
            com.warped.data.local.musicgen.MusicQuality.STUDIO -> com.warped.data.local.musicgen.MusicQuality.FAST
        }
        setMusicQuality(next)
    }

    private val creativeHost = object : com.warped.ui.chat.imagegen.ChatImageGeneration.Host {
        override val isGenerating get() = _input.value.isGenerating
        override val exceptionHandler get() = coroutineExceptionHandler
        override fun snackbar(message: String) {
            _events.tryEmit(ChatEvent.Snackbar(message))
        }
        override fun onStarted(userMessage: ChatMessage) {
            updateTranscript { it.copy(messages = it.messages + userMessage, error = null, isStreaming = true, streamingContent = "") }
            updateInputTextExternal { it.copy(inputText = "", isGenerating = true, toolCallActive = null) }
        }
        override suspend fun ensureConversation(title: String) = this@ChatViewModel.ensureConversation(title)
        override suspend fun saveMessage(conversationId: Long, message: ChatMessage) {
            chatRepository.saveMessage(conversationId, message)
        }
        override fun onAnswer(answer: ChatMessage) {
            updateTranscript { it.copy(messages = it.messages + answer, streamingContent = "", isStreaming = false) }
        }
        override fun onFailed(message: String) {
            updateTranscript { it.copy(error = ChatError.Unknown(message), streamingContent = "", isStreaming = false) }
        }
        override fun onFinished() {
            updateTranscript { it.copy(isStreaming = false, streamingContent = "") }
            updateInput { it.copy(isGenerating = false) }
            // Creative generation unloads the local LLM to free RAM; sync the
            // connection badge so the next text turn smoothly remounts it.
            refreshActiveBackend()
        }
        override fun replaceGenerationJob(job: Job) {
            generationJob?.cancel()
            generationJob = job
        }
    }

    /** In-chat image generation (state + flow live in [ChatImageGeneration]). */
    val images = com.warped.ui.chat.imagegen.ChatImageGeneration(
        engine = imageEngine,
        context = context,
        host = creativeHost,
    )

    /** In-chat neural voice synthesis and music generation. */
    val creativeAudio = com.warped.ui.chat.creative.ChatCreativeAudio(
        voiceEngine = voiceGenEngine,
        musicEngine = musicGenEngine,
        context = context,
        host = creativeHost,
    )

    private val _handsFree = MutableStateFlow(false)
    /** Hands-free live voice conversation: listen -> send -> read aloud -> listen. */
    val handsFree: StateFlow<Boolean> = _handsFree.asStateFlow()
    private var handsFreeRetries = 0

    private val _liveVoicePaused = MutableStateFlow(false)
    /** True when Live Voice is open but microphone listening is muted/paused. */
    val liveVoicePaused: StateFlow<Boolean> = _liveVoicePaused.asStateFlow()

    private val _liveVoiceRms = MutableStateFlow(0f)
    /** Normalized 0..1 live microphone RMS amplitude for reactive voice orb & bars. */
    val liveVoiceRms: StateFlow<Float> = _liveVoiceRms.asStateFlow()

    private val _livePartialText = MutableStateFlow("")
    /** Live partial speech hypothesis for captions inside Live Voice. */
    val livePartialText: StateFlow<String> = _livePartialText.asStateFlow()

    /** Active TTS playback speed (0.9x..1.5x). */
    val liveSpeechRate: StateFlow<Float> =
        speechReader?.speechRate ?: MutableStateFlow(1.0f)

    fun toggleHandsFree() {
        if (_handsFree.value) {
            _handsFree.value = false
            _liveVoicePaused.value = false
            _liveVoiceRms.value = 0f
            _livePartialText.value = ""
            stopDictation()
            speechReader?.stop()
        } else {
            // Ensure a model is bound before Live Voice starts so spoken turns
            // never fail silently with ChatError.NoModelSelected.
            val conn = _connection.value
            if (conn.selectedLocalModelId == null && conn.selectedRemoteModelId == null) {
                val firstLocal = conn.localModels.firstOrNull()
                if (firstLocal != null) {
                    activeModelSelection.selectLocalPending(firstLocal.filePath)
                    updateConnection {
                        it.copy(
                            selectedLocalModelId = firstLocal.filePath,
                            selectedRemoteModelId = null,
                            selectedRemoteProvider = null,
                            modelLoadError = null,
                        )
                    }
                } else {
                    val firstRemote = conn.endpoints.firstOrNull { !it.modelId.isNullOrBlank() }
                    if (firstRemote != null) {
                        launchModelSelection(firstRemote.modelId!!, firstRemote.apiType, firstRemote.id)
                    }
                }
            }
            updateTranscript { it.copy(error = null) }
            updateConnection { it.copy(modelLoadError = null) }
            updateInputTextExternal { it.copy(inputText = "") }
            stopPlayback()
            speechReader?.stop()
            suppressNextHandsFreeAutoResume = false
            suppressNextHandsFreeRead = false
            _handsFree.value = true
            _liveVoicePaused.value = false
            _liveVoiceRms.value = 0f
            _livePartialText.value = ""
            handsFreeRetries = 0
            if (!_input.value.isGenerating) startDictation()
        }
    }

    @Volatile private var suppressNextHandsFreeAutoResume = false
    @Volatile private var suppressNextHandsFreeRead = false

    /** Pauses active Live Voice (and stops mic + TTS) when the Activity backgrounds. */
    fun pauseLiveVoiceIfActive() {
        if (_handsFree.value) {
            _liveVoicePaused.value = true
            _liveVoiceRms.value = 0f
            _livePartialText.value = ""
            suppressNextHandsFreeAutoResume = true
            stopDictation()
            speechReader?.stop()
        } else {
            stopDictation()
            speechReader?.stop()
        }
    }

    /** Ends active Live Voice completely (screen dispose, conversation switch, new chat). */
    fun endLiveVoice() {
        if (_handsFree.value) {
            _handsFree.value = false
            _liveVoicePaused.value = false
            _liveVoiceRms.value = 0f
            _livePartialText.value = ""
            suppressNextHandsFreeAutoResume = true
            suppressNextHandsFreeRead = true
        }
        stopDictation()
        speechReader?.stop()
    }

    /** Mute/unmute the microphone inside Live Voice without ending the session. */
    fun toggleLiveVoicePause() {
        if (!_handsFree.value) return
        val isIdle = !_liveVoicePaused.value &&
            !_isListening.value &&
            !_input.value.isGenerating &&
            speakingMessageId.value == null
        if (_liveVoicePaused.value || isIdle) {
            _liveVoicePaused.value = false
            handsFreeRetries = 0
            if (!_input.value.isGenerating && speakingMessageId.value == null) {
                startDictation()
            }
        } else {
            _liveVoicePaused.value = true
            _liveVoiceRms.value = 0f
            _livePartialText.value = ""
            stopDictation()
        }
    }

    /**
     * Barge-in / interrupt (ChatGPT Voice & Gemini Live signature gesture):
     * stops active AI speech or generation immediately and listens to the user.
     */
    fun interruptLiveVoice() {
        if (!_handsFree.value) return
        if (speakingMessageId.value != null) {
            suppressNextHandsFreeAutoResume = true
            speechReader?.stop()
        }
        if (_input.value.isGenerating) {
            suppressNextHandsFreeRead = true
            stopGeneration()
        }
        _liveVoicePaused.value = false
        _livePartialText.value = ""
        handsFreeRetries = 0
        if (!_isListening.value) startDictation()
    }

    /** Commits any spoken partial immediately when the user taps the orb while listening. */
    fun commitLiveUtteranceNow() {
        if (!_handsFree.value || _input.value.isGenerating) return
        val pending = _input.value.inputText.trim().ifBlank { _livePartialText.value.trim() }
        if (pending.isNotBlank()) {
            stopDictation()
            _livePartialText.value = ""
            _liveVoiceRms.value = 0f
            sendMessage(pending)
            if (!_input.value.isGenerating && this.images.view.value == null) {
                _liveVoicePaused.value = true
            }
        }
    }

    /** Cycles TTS voice speed: 0.9x -> 1.0x -> 1.15x -> 1.3x -> 1.5x -> 0.9x. */
    fun cycleLiveSpeechRate() {
        val current = liveSpeechRate.value
        val next = when {
            current < 0.95f -> 1.0f
            current < 1.10f -> 1.15f
            current < 1.25f -> 1.3f
            current < 1.40f -> 1.5f
            else -> 0.9f
        }
        speechReader?.setSpeechRate(next)
    }

    /** Id of the message being read aloud, or null. */
    val speakingMessageId: kotlinx.coroutines.flow.StateFlow<String?> =
        speechReader?.speakingId ?: kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Read an assistant reply aloud (tap again to stop). */
    fun toggleReadAloud(messageId: String, text: String) {
        speechReader?.toggle(messageId, text)
    }

    /** Marks the share as delivered (the screen that applied it stayed visible). */
    fun consumeSharedText(text: String) {
        sharedTextInbox?.consume(text)
    }

    /** Latest text shared in from another app, until a composer restore adopts it. */
    @Volatile
    private var sharedDraftOverride: String? = null

    /** Snapshot the current composer under [conversationId]; empty composers evict. */
    fun stashComposerDraft(
        conversationId: Long?,
        text: String,
        images: List<Uri>,
        audioBytes: ByteArray?,
    ) {
        stopPlaybackInternal()
        try {
            stopDictation()
        } catch (e: Exception) {
            Timber.w(e, "Chat: stop dictation on chat switch failed")
        }
        val voice = if (_hasVoiceClip.value && !_isVoiceRecording.value) {
            voiceClipFile?.takeIf { it.exists() }?.let { file ->
                VoiceDraftSnapshot(
                    path = file.absolutePath,
                    durationMs = _draftDurationMs.value,
                    transcript = lastSentVoiceTranscript,
                    unavailable = transcriptUnavailable,
                )
            }
        } else {
            null
        }
        val document = _attachedDocument.value
        if (text.isBlank() && images.isEmpty() && audioBytes == null && document == null && voice == null) {
            conversationDrafts.remove(conversationId)
        } else {
            conversationDrafts[conversationId] = ChatDraft(text, images, audioBytes, document, voice)
        }
    }

    /** Pop (consume) the stashed draft for [conversationId], if any. */
    fun popComposerDraft(conversationId: Long?): ChatDraft? =
        conversationDrafts.remove(conversationId)

    /**
     * Apply a popped draft to the composer; null clears it to a fresh
     * state. Voice restore never deletes files (clips belong to stashed
     * drafts, not to this chat) — it only repoints VM state at an
     * existing clip, or clears the card when there is none.
     */
    fun restoreComposerDraft(draft: ChatDraft?) {
        stopPlaybackInternal()
        // A just-shared text wins over an EMPTY restored composer (cold start
        // via the share sheet restores the last chat, whose draft is empty).
        val restored = draft?.text?.takeIf { it.isNotEmpty() }
            ?: sharedDraftOverride?.also { sharedDraftOverride = null }
            ?: ""
        updateInputTextExternal { it.copy(inputText = restored) }
        _attachedDocument.value = draft?.document
        val voice = draft?.voice
        val clip = voice?.let { java.io.File(it.path).takeIf { f -> f.exists() } }
        if (voice != null && clip != null) {
            voiceClipFile = clip
            _draftDurationMs.value = voice.durationMs
            lastSentVoiceTranscript = voice.transcript
            transcriptUnavailable = voice.unavailable
            _voiceTranscriptLive.value = voice.transcript.orEmpty()
            transcriptFinalized = voice.transcript.orEmpty()
            _hasVoiceClip.value = true
            _draftPositionMs.value = 0
            _isDraftPlaying.value = false
        } else {
            voiceClipFile = null
            _hasVoiceClip.value = false
            _draftDurationMs.value = 0L
            _isDraftPlaying.value = false
            _draftPositionMs.value = 0
            clearTranscriptState()
        }
    }

    /**
     * Phase 65 fix (CR-01): provisional partial handler. Platform partials
     * are cumulative hypotheses ("hel" → "hello" → "hello world"), not
     * deltas — each call REPLACES the previous hypothesis ([lastPartial]
     * at [partialAnchor]) instead of appending, so one utterance yields
     * exactly one insertion. A new utterance (or the user editing under
     * us, breaking the anchor match) falls back to a fresh cursor insert.
     *
     * Late callbacks arriving after the session ended (listening cleared
     * by send/stop/error) are dropped so an orphaned recognizer can never
     * pollute the next draft (CR-03).
     */
    internal fun onDictationPartial(hypothesis: String) {
        if (!_isListening.value) return
        val trimmed = hypothesis.trim()
        if (trimmed.isEmpty()) return
        _livePartialText.value = trimmed
        updateInputTextExternal { state ->
            val current = state.inputText
            val anchor = partialAnchor
            if (anchor != null && lastPartial.isNotEmpty() &&
                anchor <= current.length &&
                current.regionMatches(anchor, lastPartial, 0, lastPartial.length)
            ) {
                // Same utterance, hypothesis revised: swap in place.
                val oldLength = lastPartial.length
                lastPartial = trimmed
                state.copy(
                    inputText = current.substring(0, anchor) + trimmed +
                        current.substring(anchor + oldLength),
                )
            } else {
                // New utterance (or the draft moved under us): fresh insert
                // at the last known cursor, remembering where it starts.
                val (inserted, start) = insertAtCursor(current, trimmed, lastKnownCursor)
                lastPartial = trimmed
                partialAnchor = start
                lastKnownCursor = start + trimmed.length
                state.copy(inputText = inserted)
            }
        }
    }

    /**
     * Auto-stop final handler (user decision 2026-10-02, reverting the
     * continuous session): the platform recognizer is single-shot — it
     * ends the utterance on silence/timeout and fires onResults — so the
     * final commits the text and the session STOPS. Listening ends on
     * platform end or user tap. Blank finals still end the session
     * (flag cleared, draft untouched).
     */
    internal fun onDictationFinal(text: String) {
        if (!_isListening.value) return
        _isListening.value = false
        _liveVoiceRms.value = 0f
        _livePartialText.value = ""
        val trimmed = text.trim()
        val anchor = partialAnchor
        val standing = lastPartial
        lastPartial = ""
        partialAnchor = null
        if (trimmed.isEmpty()) {
            // In Live Voice, an empty final (silence) must re-arm listening
            // instead of leaving the session stuck in IDLE.
            if (_handsFree.value && !_liveVoicePaused.value && !_input.value.isGenerating) {
                handsFreeRetries++
                if (handsFreeRetries > HANDS_FREE_MAX_RETRIES) {
                    _liveVoicePaused.value = true
                } else {
                    viewModelScope.launch(coroutineExceptionHandler) {
                        kotlinx.coroutines.delay(300)
                        if (_handsFree.value && !_liveVoicePaused.value && !_input.value.isGenerating) startDictation()
                    }
                }
            }
            return
        }
        handsFreeRetries = 0
        updateInputTextExternal { state ->
            val current = state.inputText
            if (anchor != null && standing.isNotEmpty() &&
                anchor <= current.length &&
                current.regionMatches(anchor, standing, 0, standing.length)
            ) {
                lastKnownCursor = anchor + trimmed.length
                state.copy(
                    inputText = current.substring(0, anchor) + trimmed +
                        current.substring(anchor + standing.length),
                )
            } else {
                val (inserted, start) = insertAtCursor(current, trimmed, lastKnownCursor)
                lastKnownCursor = start + trimmed.length
                state.copy(inputText = inserted)
            }
        }
        // Hands-free: the finished utterance is sent right away.
        if (_handsFree.value && !_input.value.isGenerating) {
            val toSend = _input.value.inputText
            if (toSend.isNotBlank()) {
                sendMessage(toSend)
                // If sendMessage rejected synchronously (e.g. no model selected),
                // pause cleanly so the error card shows and the user can retry.
                if (!_input.value.isGenerating && this.images.view.value == null) {
                    _liveVoicePaused.value = true
                }
            }
        }
    }

    /**
     * Auto-stop error policy (user decision 2026-10-02): any recognition
     * error (no speech, timeout, permissions, busy, server, language)
     * ends the session — a pause is a stop. Clears listening state plus
     * the partial tracking; the draft keeps whatever partial text
     * arrived. No event emission, no error copy.
     */
    internal fun onDictationError(error: Int) {
        val isTransient = error == android.speech.SpeechRecognizer.ERROR_NO_MATCH ||
            error == android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
            error == android.speech.SpeechRecognizer.ERROR_RECOGNIZER_BUSY
        if (_handsFree.value && _isListening.value) {
            if (!isTransient) {
                _liveVoicePaused.value = true
            } else {
                handsFreeRetries++
                if (handsFreeRetries > HANDS_FREE_MAX_RETRIES) {
                    _liveVoicePaused.value = true
                }
            }
        }
        if (!_isListening.value) return
        Timber.w("Voice: recognition error $error, keeping partial draft")
        lastPartial = ""
        partialAnchor = null
        _isListening.value = false
        _liveVoiceRms.value = 0f
        _livePartialText.value = ""
        if (_handsFree.value && !_liveVoicePaused.value && !_input.value.isGenerating) {
            viewModelScope.launch(coroutineExceptionHandler) {
                kotlinx.coroutines.delay(300) // let the recognizer release
                if (_handsFree.value && !_liveVoicePaused.value && !_input.value.isGenerating && !_isListening.value) {
                    startDictation()
                }
            }
        }
    }

    /**
     * Insert [insertion] into [current] at [cursor] with single-space
     * separation. Returns the new text plus the offset where the inserted
     * text starts (the partial-replacement anchor). Negative cursor means
     * unknown → end-of-text.
     */
    private fun insertAtCursor(current: String, insertion: String, cursor: Int): Pair<String, Int> {
        val clamped = if (cursor < 0) current.length else cursor.coerceIn(0, current.length)
        val before = current.substring(0, clamped)
        val after = current.substring(clamped)
        val sepBefore = if (before.isEmpty() || before.endsWith(" ") || before.endsWith("\n")) "" else " "
        val sepAfter = if (after.isEmpty() || after.startsWith(" ") || after.startsWith("\n")) "" else " "
        val start = before.length + sepBefore.length
        return (before + sepBefore + insertion + sepAfter + after) to start
    }

    /** Test seam: a MockK fake replaces the platform manager in unit tests. */
    internal var dictationManagerOverride: VoiceDictationManager? = null

    private fun getDictationManager(): VoiceDictationManager {
        dictationManagerOverride?.let { return it }
        return dictationManager ?: VoiceDictationManager(
            context = context,
            onPartial = { onDictationPartial(it) },
            onFinal = { onDictationFinal(it) },
            // Silent-error policy (UI-SPEC section 3): recognition failures
            // (network, no-speech, timeout) only clear listening state. No
            // event emission, no error copy — the draft keeps whatever
            // partial text arrived.
            onError = { onDictationError(it) },
            onRmsChanged = { _liveVoiceRms.value = it },
        ).also { dictationManager = it }
    }

    /**
     * Phase 65 (VOICE-01): start platform dictation. Creates the manager
     * lazily and streams partial/final results into the single-insertion
     * handlers. Callers own the RECORD_AUDIO runtime-permission gate
     * (plan 65-02).
     *
     * WR-01: the listening flag flips ONLY when the platform accepted the
     * start ([VoiceDictationManager.start] returns false on synchronous
     * failure after firing onError). Unconditional set-true here used to
     * overwrite the error path's clear, stranding the UI on a dead
     * recognizer.
     */
    fun startDictation() {
        // Phase 67 (VMSG-01): single live input mode — starting dictation
        // stops an active voice recording (keeps the clip for send).
        // Phase 69 Plan 02 (VMSG-07): the transcript STT session stops
        // FIRST — dictation and transcript STT never overlap (strictly
        // sequential, ERROR_RECOGNIZER_BUSY avoidance).
        stopPlayback()
        if (speakingMessageId.value != null) {
            suppressNextHandsFreeAutoResume = true
            speechReader?.stop()
        }
        stopTranscriptSession()
        if (voiceStarting && !_isVoiceRecording.value) {
            pendingVoiceStop = PendingVoiceStop.KEEP
        } else if (_isVoiceRecording.value) stopVoiceRecording()
        lastPartial = ""
        partialAnchor = null
        val started = getDictationManager().start()
        _isListening.value = started
        if (!started && _handsFree.value) {
            _liveVoicePaused.value = true
        }
    }

    /**
     * Phase 65 (VOICE-01): stop platform dictation and clear listening.
     * Partial tracking resets (the committed hypothesis text stays in the
     * draft); any late platform callback after this is dropped by the
     * listening guard in [onDictationPartial]/[onDictationFinal]/
     * [onDictationError]. The flag clears FIRST so a platform flush
     * triggered by stop() itself can never re-arm the session.
     */
    fun stopDictation() {
        _isListening.value = false
        lastPartial = ""
        partialAnchor = null
        try {
            (dictationManagerOverride ?: dictationManager)?.stop()
        } catch (e: Exception) {
            Timber.w(e, "Voice: stopDictation failed")
        }
    }

    /**
     * Phase 65 (VOICE-02): emit the permanent-denial Snackbar event carrying
     * the voice_denied copy plus the voice_open_settings action label. Call
     * ONLY on permanent denial (shouldShowRequestPermissionRationale ==
     * false after denial, resolved by the screen in plan 65-02) — transient
     * denial stays silent.
     */
    fun emitMicDenied() {
        _events.tryEmit(
            ChatEvent.SnackbarWithAction(
                message = context.getString(R.string.voice_denied),
                actionLabel = context.getString(R.string.voice_open_settings),
                action = SnackbarAction.OPEN_APP_SETTINGS,
            ),
        )
    }

    /**
     * Phase 67 (VMSG-01): permanent-denial escape for voice-send. Mirrors
     * [emitMicDenied] with the voice-message copy. Call ONLY on permanent
     * denial — transient denial uses [emitVoiceDeniedTransient].
     */
    fun emitVoiceDenied() {
        _events.tryEmit(
            ChatEvent.SnackbarWithAction(
                message = context.getString(R.string.voice_msg_denied),
                actionLabel = context.getString(R.string.voice_open_settings),
                action = SnackbarAction.OPEN_APP_SETTINGS,
            ),
        )
    }

    /**
     * Phase 67 (VMSG-01): transient-denial notice for voice-send. Plain
     * non-blocking Snackbar (no Settings action); recording never starts.
     */
    fun emitVoiceDeniedTransient() {
        _events.tryEmit(
            ChatEvent.Snackbar(context.getString(R.string.voice_msg_denied)),
        )
    }

    /**
     * Phase 67 (VMSG-01/05): voice-message capture state. The recorder is
     * VM-owned (sibling to the dictation manager): created lazily with
     * output dir filesDir/voice, destroyed in [onCleared] so no recorder
     * leaks past the screen. Rotation survives by construction (flows).
     *
     * Session lifecycle: [startVoiceRecording] (Dispatchers.IO) flips
     * [isVoiceRecording] ONLY on platform accept (WR-01 discipline) and
     * launches a 1 s ticker (elapsed + 60 s auto-stop-and-keep) plus a
     * ~100 ms amplitude sampler as children of [voiceSessionJob]; every
     * exit path (stop/cancel/auto-stop/destroy) cancels the job.
     */
    private val _isVoiceRecording = MutableStateFlow(false)
    val isVoiceRecording: StateFlow<Boolean> = _isVoiceRecording.asStateFlow()

    private val _voiceElapsedSec = MutableStateFlow(0)
    val voiceElapsedSec: StateFlow<Int> = _voiceElapsedSec.asStateFlow()

    private val _voiceAmplitude = MutableStateFlow(0)
    val voiceAmplitude: StateFlow<Int> = _voiceAmplitude.asStateFlow()

    private val _hasVoiceClip = MutableStateFlow(false)
    val hasVoiceClip: StateFlow<Boolean> = _hasVoiceClip.asStateFlow()

    /** One-shot 60 s auto-stop event (the UI toasts once per emission). */
    private val _voiceCapEvent = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val voiceCapEvent: SharedFlow<Unit> = _voiceCapEvent.asSharedFlow()

    private var voiceRecorder: VoiceMessageRecorder? = null

    /** Test seam: a fake replaces the platform recorder in unit tests. */
    internal var voiceRecorderOverride: VoiceMessageRecorder? = null

    // WR-02: read/written from IO coroutines (send/transcode vs duration
    // validation) — volatile so the mid-flight slot check observes it.
    @Volatile
    private var voiceClipFile: java.io.File? = null
    private var voiceSessionJob: Job? = null

    /** Single-flight guard: taps during recorder spin-up are ignored. */
    @Volatile
    private var voiceStarting = false

    /**
     * Stop requested while [voiceStarting] (WR-05): stop/auto-stop/cancel
     * taps landing in the spin-up window record intent here instead of
     * hitting the `_isVoiceRecording` guard and being swallowed. The IO
     * coroutine consumes it right after platform accept — KEEP stops and
     * keeps the clip (manual stop / cap path), DISCARD stops and deletes
     * it (cancel path). Cleared on failed start.
     */
    @Volatile
    private var pendingVoiceStop: PendingVoiceStop? = null

    private enum class PendingVoiceStop { KEEP, DISCARD }

    /**
     * WR-03: monotonic session token invalidating stale sub-1 s
     * validations. [startVoiceRecording] bumps it when a new session goes
     * live; [cancelVoiceRecording], [deleteVoiceDraft], and
     * [sendVoiceMessage] bump it when they take/clear the slot.
     * [keepClipAfterDurationCheck] captures the token at stop time and
     * drops the IO result when it moved on — a validation landing after
     * the next session started (or after cancel/delete/send) deletes only
     * its own orphan file and never touches live state.
     */
    @Volatile
    private var voiceClipSession = 0L

    private fun getVoiceRecorder(): VoiceMessageRecorder {
        voiceRecorderOverride?.let { return it }
        return voiceRecorder ?: VoiceMessageRecorder(
            context = context,
            outputDir = java.io.File(context.filesDir, "voice"),
        ).also { voiceRecorder = it }
    }

    private fun peekVoiceRecorder(): VoiceMessageRecorder? =
        voiceRecorderOverride ?: voiceRecorder

    /**
     * Phase 68 (VMSG-02): draft playback state. The player is VM-owned
     * (same lazy-holder + override-seam discipline as the recorder),
     * destroyed in [onCleared] so playback never leaks past the screen.
     * Position is VM memory only — never rememberSaveable/SavedStateHandle —
     * so rotation and process death restart it at 0 by construction.
     */
    private val _draftDurationMs = MutableStateFlow(0L)
    val draftDurationMs: StateFlow<Long> = _draftDurationMs.asStateFlow()

    private val _isDraftPlaying = MutableStateFlow(false)
    val isDraftPlaying: StateFlow<Boolean> = _isDraftPlaying.asStateFlow()

    private val _draftPositionMs = MutableStateFlow(0)
    val draftPositionMs: StateFlow<Int> = _draftPositionMs.asStateFlow()

    private var voicePlayer: VoiceMessagePlayer? = null

    @VisibleForTesting
    internal var voicePlayerOverride: VoiceMessagePlayer? = null

    /**
     * Phase 68: MediaMetadataRetriever is framework-only (unavailable under
     * JVM unit tests), so duration reads go through this seam — tests inject
     * fixed durations, production reads the just-stopped file on IO.
     */
    @VisibleForTesting
    internal var voiceDurationReader: (java.io.File) -> Long = { readClipDurationMs(it) }

    /**
     * Rapid-toggle debounce shared by BOTH play paths (WR-01): draft and
     * history share one [VoiceMessagePlayer], so independent per-path flags
     * let near-simultaneous draft+history taps both pass their own gate,
     * dual-arming flags and poll jobs while the player holds one clip. One
     * gate — the loser tap is ignored; the winner's stop-then-play already
     * clears the other path via [stopPlaybackInternal].
     */
    @Volatile
    private var anyPlayStarting = false

    private var draftPollJob: Job? = null

    /**
     * Phase 68: send-time voice holders. [sendVoiceMessage] stamps the kept
     * clip's absolute path + draft duration here before clearing draft
     * state; Plan 02 reads them when building the persisted Room message.
     */
    @VisibleForTesting
    internal var lastSentVoicePath: String? = null

    @VisibleForTesting
    internal var lastSentVoiceDurationMs: Long = 0L

    /**
     * Phase 69 Plan 02 (VMSG-07): parallel transcript STT session. A second
     * VM-owned [VoiceDictationManager] instance runs DURING recording (not
     * dictation) and fills the transcript buffer; send-time stamping follows
     * the identical [lastSentVoicePath] holder pattern into the Room
     * transcript column. Reuses the manager unchanged (zero new deps).
     *
     * Strictly sequential with dictation (ERROR_RECOGNIZER_BUSY avoidance):
     * the session starts only after stopDictation() and stops on every
     * recording end. STT failure degrades to a null holder (duration-only
     * fallback) — voice-send is never blocked by STT state.
     */
    private var transcriptManager: VoiceDictationManager? = null

    /** Test seam: a MockK fake replaces the platform manager in unit tests. */
    internal var transcriptManagerOverride: VoiceDictationManager? = null

    /** Committed finals this session (space-joined). Written from binder threads — volatile. */
    @Volatile
    private var transcriptFinalized: String = ""

    /** Sticky session flag: any STT error degrades the holder to null. Written from binder threads — volatile. */
    @Volatile
    private var transcriptUnavailable: Boolean = false

    /**
     * WR-02: transcript session generation. Bumped on every session
     * boundary (recording entry, STT start, transcript stop, buffer
     * clear) so a trailing async onResults from session N — delivered on
     * the binder thread after session N+1 began — is dropped by the
     * per-session listener identity captured in [getTranscriptManager]
     * instead of polluting the new session's buffer.
     */
    private val transcriptSession = AtomicLong(0L)

    /**
     * WR-02: guards the transcript read-modify-write (binder-thread
     * callbacks vs Main/IO resets) against lost updates.
     */
    private val transcriptLock = Any()

    /**
     * Live transcript hypothesis (committed finals + current partial).
     * Thread-safe StateFlow — callbacks only touch flows, never Compose
     * state, never Main-blocked.
     */
    private val _voiceTranscriptLive = MutableStateFlow("")
    internal val voiceTranscriptLive: StateFlow<String> = _voiceTranscriptLive.asStateFlow()

    /**
     * Phase 69 Plan 02 (VMSG-07): send-time transcript holder. Frozen from
     * the live buffer on every recording end (trimmed, or null when blank /
     * unavailable); stamped onto the voice turn's ChatMessage in
     * [sendMessage] and cleared with the other holders. Text/image sends
     * leave it null.
     */
    @VisibleForTesting
    internal var lastSentVoiceTranscript: String? = null

    private fun getTranscriptManager(): VoiceDictationManager {
        transcriptManagerOverride?.let { return it }
        // WR-02: the manager is (re)created per STT session with the
        // current generation captured in its lambdas — a trailing final
        // from session N arrives on N's lambdas and is dropped once the
        // counter moved on (stop/clear/next entry). Same lazy-holder +
        // override-seam discipline as the dictation manager.
        val session = transcriptSession.get()
        return transcriptManager ?: VoiceDictationManager(
            context = context,
            onPartial = { if (session == transcriptSession.get()) onTranscriptPartial(it) },
            onFinal = { if (session == transcriptSession.get()) onTranscriptFinal(it) },
            // Degrade-to-null policy: failures never touch inputText and
            // never emit UI events — the dictation callbacks stay
            // dictation-only.
            onError = { if (session == transcriptSession.get()) onTranscriptError(it) },
        ).also { transcriptManager = it }
    }

    /**
     * Phase 69 Plan 02 (VMSG-07): transcript partial — the latest hypothesis
     * REPLACES the standing one (platform partials are cumulative, not
     * deltas). Writes ONLY to the transcript buffer.
     */
    internal fun onTranscriptPartial(text: String) {
        // WR-02: binder-thread callback — synchronize the buffer write
        // against concurrent session resets.
        synchronized(transcriptLock) {
            _voiceTranscriptLive.value = joinTranscript(transcriptFinalized, text)
        }
    }

    /**
     * Phase 69 Plan 02 (VMSG-07): transcript final — appends-if-new (trimmed,
     * space-joined; skipped when blank or already the suffix, guarding
     * duplicate delivery). Writes ONLY to the transcript buffer.
     */
    internal fun onTranscriptFinal(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        // WR-02: binder-thread callback — synchronize the
        // read-modify-write against concurrent session resets.
        synchronized(transcriptLock) {
            // WR-03: skip only true duplicate delivery — no new partial
            // hypothesis arrived since the last final (live == committed).
            // A genuine repetition ("yes … yes") carries an intervening
            // partial, so live differs from committed and the repeat is
            // appended honestly (VMSG-07).
            if (transcriptFinalized.endsWith(clean) && _voiceTranscriptLive.value == transcriptFinalized) {
                _voiceTranscriptLive.value = transcriptFinalized
                return
            }
            transcriptFinalized = joinTranscript(transcriptFinalized, clean)
            _voiceTranscriptLive.value = transcriptFinalized
        }
    }

    /**
     * Phase 69 Plan 02 (VMSG-07): transcript error — sticky unavailable for
     * the session. Recording + send proceed normally; the holder degrades
     * to null. Never touches inputText, never emits UI events.
     */
    internal fun onTranscriptError(@Suppress("unused") code: Int) {
        transcriptUnavailable = true
    }

    private fun joinTranscript(base: String, addition: String): String {
        val clean = addition.trim()
        if (clean.isEmpty()) return base
        if (base.isEmpty()) return clean
        if (base.endsWith(clean)) return base
        return "$base $clean"
    }

    /** Stop the transcript STT session (idempotent, best-effort). */
    private fun stopTranscriptSession() {
        // WR-02: invalidate the session FIRST so a trailing onResults
        // racing this stop is dropped by the listener identity check.
        transcriptSession.incrementAndGet()
        try {
            (transcriptManagerOverride ?: transcriptManager)?.stop()
        } catch (e: Exception) {
            Timber.w(e, "VoiceMsg: transcript stop failed")
        }
    }

    /**
     * Phase 69 Plan 02 (VMSG-07): stop the transcript session and freeze the
     * send-time holder from the live buffer (trimmed, or null when blank /
     * unavailable). Called on every recording end that keeps inspectable
     * state; cancel/delete paths clear instead (see below).
     */
    private fun freezeTranscriptHolder() {
        stopTranscriptSession()
        val buffer = _voiceTranscriptLive.value.trim()
        lastSentVoiceTranscript = if (transcriptUnavailable || buffer.isEmpty()) null else buffer
    }

    /**
     * Phase 69 Plan 02 (VMSG-07): drop the transcript session, buffer, and
     * holder — a rejected recording leaves no transcript behind.
     */
    private fun clearTranscriptState() {
        stopTranscriptSession()
        transcriptFinalized = ""
        _voiceTranscriptLive.value = ""
        transcriptUnavailable = false
        lastSentVoiceTranscript = null
    }

    private fun getVoicePlayer(): VoiceMessagePlayer {
        val fresh = voicePlayerOverride ?: voicePlayer ?: VoiceMessagePlayer(context).also {
            voicePlayer = it
        }
        // (Re)attached on every access so injected test fakes get the same
        // completion/error wiring as the real holder. Completion/error
        // callbacks fire on player-internal threads — they only touch
        // thread-safe StateFlows, never Compose state directly.
        fresh.onCompletion = {
            _isDraftPlaying.value = false
            _draftPositionMs.value = 0
            _isHistoryPlaying.value = false
            _playingMessageId.value = null
            _historyPositionMs.value = 0
            draftPollJob?.cancel()
            draftPollJob = null
            historyPollJob?.cancel()
            historyPollJob = null
        }
        fresh.onError = {
            _isDraftPlaying.value = false
            _draftPositionMs.value = 0
            _isHistoryPlaying.value = false
            _playingMessageId.value = null
            _historyPositionMs.value = 0
            draftPollJob?.cancel()
            draftPollJob = null
            historyPollJob?.cancel()
            historyPollJob = null
        }
        fresh.onPaused = {
            _isDraftPlaying.value = false
            _isHistoryPlaying.value = false
            draftPollJob?.cancel()
            draftPollJob = null
            historyPollJob?.cancel()
            historyPollJob = null
        }
        return fresh
    }

    /**
     * Start voice capture. Stops dictation first (single live input mode).
     * The recording flag flips only when the platform accepted the start;
     * RECORD_AUDIO gating is owned by the caller (ChatScreen).
     */
    fun startVoiceRecording() {
        if (voiceStarting || _isVoiceRecording.value) return
        stopDictation()
        // Phase 69 Plan 02 (VMSG-07): a new session owns the transcript
        // slot — reset the LIVE buffer now (synchronously) so a spin-up
        // stop that never ran STT can never freeze stale text. The holder
        // is untouched: it still belongs to a possibly-kept previous draft
        // until this session freezes or clears it.
        // WR-02: invalidate any trailing callbacks from the previous
        // session alongside the reset.
        transcriptSession.incrementAndGet()
        // 2026-10-04 race fix: the new live session must invalidate
        // in-flight duration validations SYNCHRONOUSLY here on the
        // caller thread — the transcript STT start inside the IO block
        // below is slow, and a stop racing it used to capture the old
        // session, then get stood down by the late bump landing
        // mid-validation (kept clip never materialized, Turbine timeout
        // in tests, lost draft for users).
        voiceClipSession++
        transcriptFinalized = ""
        _voiceTranscriptLive.value = ""
        transcriptUnavailable = false
        // Phase 69 Plan 02 (VMSG-07): the transcript STT session starts
        // only AFTER the stopDictation() above (strictly sequential —
        // never concurrent with dictation) and stops on every recording
        // end (stop/cancel/auto-stop/delete) — see the accept block below.
        voiceStarting = true
        viewModelScope.launch(Dispatchers.IO + coroutineExceptionHandler) {
            try {
                val recorder = getVoiceRecorder()
                if (!recorder.start()) {
                    pendingVoiceStop = null
                    return@launch
                }
                // WR-05: a stop tapped during spin-up is honored
                // immediately — the session never becomes visible.
                val pending = pendingVoiceStop
                if (pending != null) {
                    pendingVoiceStop = null
                    if (pending == PendingVoiceStop.KEEP) {
                        val kept = try {
                            peekVoiceRecorder()?.stop()
                        } catch (e: Exception) {
                            Timber.w(e, "VoiceMsg: pending-stop failed")
                            null
                        }
                        withContext(Dispatchers.Main.immediate) {
                            freezeTranscriptHolder()
                        }
                        keepClipAfterDurationCheck(kept, announceCap = false)
                    } else {
                        try {
                            peekVoiceRecorder()?.cancel()
                        } catch (e: Exception) {
                            Timber.w(e, "VoiceMsg: pending-cancel failed")
                        }
                        withContext(Dispatchers.Main.immediate) {
                            clearTranscriptState()
                        }
                        voiceClipFile = null
                        _hasVoiceClip.value = false
                    }
                    _isVoiceRecording.value = false
                    _voiceAmplitude.value = 0
                    return@launch
                }
                _voiceElapsedSec.value = 0
                _voiceAmplitude.value = 0
                _hasVoiceClip.value = false
                transcriptSession.incrementAndGet()
                transcriptFinalized = ""
                _voiceTranscriptLive.value = ""
                transcriptUnavailable = false
                withContext(Dispatchers.Main.immediate) {
                    if (transcriptManagerOverride == null) {
                        try {
                            transcriptManager?.destroy()
                        } catch (e: Exception) {
                            Timber.w(e, "VoiceMsg: transcript teardown failed")
                        }
                        transcriptManager = null
                    }
                    try {
                        if (!getTranscriptManager().start()) transcriptUnavailable = true
                    } catch (e: Exception) {
                        Timber.w(e, "VoiceMsg: transcript STT start failed")
                        transcriptUnavailable = true
                    }
                }
                // Re-check pendingVoiceStop in case Stop/Cancel landed during STT spin-up.
                val latePending = pendingVoiceStop
                if (latePending != null) {
                    pendingVoiceStop = null
                    withContext(Dispatchers.Main.immediate) {
                        if (latePending == PendingVoiceStop.KEEP) freezeTranscriptHolder() else clearTranscriptState()
                    }
                    if (latePending == PendingVoiceStop.KEEP) {
                        val kept = runCatching { peekVoiceRecorder()?.stop() }.getOrNull()
                        keepClipAfterDurationCheck(kept, announceCap = false)
                    } else {
                        runCatching { peekVoiceRecorder()?.cancel() }
                        voiceClipFile = null
                        _hasVoiceClip.value = false
                    }
                    _isVoiceRecording.value = false
                    _voiceAmplitude.value = 0
                    return@launch
                }
                _isVoiceRecording.value = true
                // (Session invalidation already happened synchronously
                // at startVoiceRecording entry — see above.)
                voiceSessionJob?.cancel()
                voiceSessionJob = viewModelScope.launch(coroutineExceptionHandler) {
                    // WR-03: the 100 ms amplitude sampler is binder IPC —
                    // never on Main. The ticker below only touches
                    // StateFlows (cheap) so it stays on the Main scope.
                    launch(Dispatchers.Default) {
                        while (true) {
                            delay(100)
                            _voiceAmplitude.value = recorder.maxAmplitude()
                        }
                    }
                    launch {
                        while (true) {
                            delay(1_000)
                            val next = _voiceElapsedSec.value + 1
                            _voiceElapsedSec.value = next
                            if (next >= 60) {
                                autoStopVoiceRecording()
                                break
                            }
                        }
                    }
                }
            } finally {
                voiceStarting = false
            }
        }
    }

    /** Shared keep-and-stop core: cancel jobs, stop recorder, keep file. */
    private fun keepAndStopVoice(): java.io.File? {
        voiceSessionJob?.cancel()
        voiceSessionJob = null
        val file = try {
            peekVoiceRecorder()?.stop()
        } catch (e: Exception) {
            Timber.w(e, "VoiceMsg: stop failed")
            null
        }
        // Phase 69 Plan 02 (VMSG-07): every recording end stops the
        // transcript session and freezes the send-time holder.
        freezeTranscriptHolder()
        _isVoiceRecording.value = false
        _voiceAmplitude.value = 0
        return file
    }

    /** Manual stop (second tap): keep the clip in memory for send. */
    fun stopVoiceRecording() {
        if (!_isVoiceRecording.value) {
            // WR-05: stop tapped during spin-up — record intent for the
            // IO coroutine instead of swallowing the tap.
            if (voiceStarting) pendingVoiceStop = PendingVoiceStop.KEEP
            return
        }
        // Phase 68: the recorder stop stays synchronous (the recording row
        // flips at once); duration validation hops to IO via the choke.
        keepClipAfterDurationCheck(keepAndStopVoice(), announceCap = false)
    }

    /**
     * Phase 68 (VMSG-02): single stop-and-keep choke point for the sub-1 s
     * guard. Manual stop, spin-up pending-stop, 60 s auto-stop, and
     * background auto-stop all land here. Clips under 1 s — or whose
     * duration cannot be read — are deleted with a graceful Short Snackbar;
     * the draft card never appears for them.
     */
    private fun keepClipAfterDurationCheck(file: java.io.File?, announceCap: Boolean) {
        if (file == null) {
            voiceClipFile = null
            _hasVoiceClip.value = false
            _draftDurationMs.value = 0L
            return
        }
        // WR-03: token captured at stop time; the IO result below applies
        // only while no newer session/slot-taker moved on.
        val session = voiceClipSession
        viewModelScope.launch(Dispatchers.IO + coroutineExceptionHandler) {
            val durationMs = try {
                voiceDurationReader(file)
            } catch (e: Exception) {
                Timber.w(e, "VoiceMsg: duration check failed")
                0L
            }
            if (session != voiceClipSession) {
                // Stale stop: a newer session owns the slot (or the slot
                // was cancelled/deleted/sent). Remove only this orphan file
                // — never the live slot — and leave state untouched.
                try {
                    if (voiceClipFile?.absolutePath != file.absolutePath && file.exists()) {
                        file.delete()
                    }
                } catch (e: Exception) {
                    Timber.w(e, "VoiceMsg: stale-clip delete failed")
                }
                return@launch
            }
            if (durationMs < 1_000L) {
                try {
                    if (file.exists()) file.delete()
                } catch (e: Exception) {
                    Timber.w(e, "VoiceMsg: too-short delete failed")
                }
                voiceClipFile = null
                _hasVoiceClip.value = false
                _draftDurationMs.value = 0L
                _events.tryEmit(ChatEvent.Snackbar(context.getString(R.string.voice_msg_too_short)))
            } else {
                voiceClipFile = file
                _draftDurationMs.value = durationMs
                _hasVoiceClip.value = true
                if (announceCap) _voiceCapEvent.tryEmit(Unit)
            }
        }
    }

    /** Accurate clip duration via MediaMetadataRetriever (caller is on IO). */
    private fun readClipDurationMs(file: java.io.File): Long {
        return try {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
            } finally {
                try {
                    retriever.release()
                } catch (_: Exception) {
                }
            }
        } catch (e: Exception) {
            Timber.w(e, "VoiceMsg: duration read failed")
            0L
        }
    }

    /**
     * Idempotent keep-and-stop entry for the 60 s ticker (announceCap =
     * true) and the background lifecycle observer (announceCap = false).
     * The cap toast fires ONLY when a clip was actually kept at the cap
     * (CR-01: background auto-stop and too-short null stops stay
     * silent — no bogus "limit reached" toast).
     */
    fun autoStopVoiceRecording(announceCap: Boolean = true) {
        if (!_isVoiceRecording.value) {
            if (voiceStarting) pendingVoiceStop = PendingVoiceStop.KEEP
            return
        }
        // Phase 68: validates through the sub-1 s choke (a 60 s clip is
        // never sub-1 s, but the guard owns the single choke point).
        keepClipAfterDurationCheck(keepAndStopVoice(), announceCap)
    }

    /**
     * Explicit cancel (X): discard the file immediately — both an
     * in-progress recording and a previously kept clip.
     */
    fun cancelVoiceRecording() {
        // A kept clip means spin-up is long over, whatever a late IO-side
        // reset of voiceStarting says: cancel must discard it.
        if (!_isVoiceRecording.value && voiceStarting && !_hasVoiceClip.value) {
            // WR-05: cancel tapped during spin-up — the IO coroutine
            // discards right after platform accept.
            pendingVoiceStop = PendingVoiceStop.DISCARD
            return
        }
        voiceSessionJob?.cancel()
        voiceSessionJob = null
        try {
            peekVoiceRecorder()?.cancel()
        } catch (e: Exception) {
            Timber.w(e, "VoiceMsg: cancel failed")
        }
        // WR-03: the slot is taken back — any in-flight validation from an
        // earlier stop is stale and must not resurrect the card.
        voiceClipSession++
        // A kept clip from an earlier stop is also discarded: cancel
        // means the user rejected the recording, not deferred it.
        // Phase 69 Plan 02 (VMSG-07): cancel drops the transcript session,
        // buffer, and holder with it.
        clearTranscriptState()
        try {
            voiceClipFile?.takeIf { it.exists() }?.delete()
        } catch (e: Exception) {
            Timber.w(e, "VoiceMsg: cancel delete of kept clip failed")
        }
        voiceClipFile = null
        _hasVoiceClip.value = false
        // Phase 68: cancel also tears down draft playback state so no
        // player or duration outlives the discarded clip.
        _draftDurationMs.value = 0L
        stopPlaybackInternal()
        _isVoiceRecording.value = false
        _voiceAmplitude.value = 0
    }

    /**
     * Transcode the kept clip (first 30 s to mono 16 kHz PCM on
     * Dispatchers.IO) and send through the existing
     * [sendMessage] audioBytes path so the capabilities.audio gate stays
     * the backstop. Transcode failure emits a Snackbar and keeps the file
     * for retry; failed sends keep the file (Phase 68 draft basis).
     */
    fun sendVoiceMessage(caption: String) {
        // Phase 69 Plan 01 (VMSG-04/08): gated draft-send block. A kept
        // draft on a gated configuration is blocked with reason BEFORE
        // draft state is cleared — the card, clip file, and holders survive
        // (draft kept, identical for text-only and remote).
        if (voiceSendGate.value != GateState.Allowed) {
            voiceGateReason()?.let { _events.tryEmit(ChatEvent.Snackbar(it)) }
            return
        }
        val file = voiceClipFile ?: return
        // Phase 68: stamp the send-time holders Plan 02 persists into the
        // Room row, stop draft playback, then clear draft state. The file
        // stays on disk — it becomes the history playback source of truth.
        lastSentVoicePath = file.absolutePath
        lastSentVoiceDurationMs = _draftDurationMs.value
        stopPlaybackInternal()
        voiceClipFile = null
        _hasVoiceClip.value = false
        _draftDurationMs.value = 0L
        // WR-03: the slot is cleared for send — a racing validation from an
        // earlier stop must not resurrect pre-send state (WR-02 owns the
        // newer-clip-recorded-mid-send case on top of this).
        voiceClipSession++
        viewModelScope.launch(Dispatchers.IO + coroutineExceptionHandler) {
            val result = try {
                PcmTranscoder.transcodeFirst30s(file.absolutePath)
            } catch (e: Exception) {
                Timber.w(e, "VoiceMsg: transcode failed")
                // WR-02: only restore when no newer clip took the slot
                // mid-flight (the input bar offers record again immediately).
                // Otherwise clip B is live — delete the failed file and drop
                // the stale holders instead of clobbering B.
                if (voiceClipFile == null) {
                    voiceClipFile = file
                    _hasVoiceClip.value = true
                    _draftDurationMs.value = lastSentVoiceDurationMs
                } else {
                    try {
                        if (file.exists()) file.delete()
                    } catch (_: Exception) {
                    }
                    lastSentVoicePath = null
                    lastSentVoiceDurationMs = 0L
                }
                _events.tryEmit(ChatEvent.Snackbar(context.getString(R.string.voice_msg_transcode_failed)))
                return@launch
            }
            if (result.truncated) {
                _events.tryEmit(ChatEvent.Snackbar(context.getString(R.string.voice_msg_first_30s)))
            }
            withContext(Dispatchers.Main.immediate) {
                sendMessage(caption, audioBytes = result.bytes)
            }
        }
    }

    /**
     * Phase 68 (VMSG-02): play the kept draft — resume when paused,
     * restart otherwise. Stops any other playback first (the player is
     * shared with Plan 02 history: single-player discipline). No-op
     * without a clip, while already playing, or while a play is in flight.
     */
    fun playVoiceDraft() {
        val file = voiceClipFile ?: return
        if (_isDraftPlaying.value || anyPlayStarting) return
        anyPlayStarting = true
        viewModelScope.launch(Dispatchers.IO + coroutineExceptionHandler) {
            try {
                val player = getVoicePlayer()
                // Same-path resume (paused draft) vs stop-then-play (a
                // history clip — or nothing — is loaded): the shared player
                // only ever resumes the path it holds.
                var started = if (player.hasClip && player.currentPath == file.absolutePath) {
                    player.resume()
                } else {
                    stopPlaybackInternal()
                    player.play(file.absolutePath)
                }
                if (!started) {
                    // Stale handle (released under us) — one fresh attempt.
                    player.stop()
                    started = player.play(file.absolutePath)
                }
                if (!started) return@launch
                // WR-04: completion/error may have fired between play()
                // returning and this line (microsecond window for corrupt or
                // instantaneous clips). The callbacks already cleared state
                // and there is no poll job yet — re-arming here would wedge
                // the card in "playing" with a leaked poll loop. Bail when
                // the player is no longer alive instead.
                if (!player.isPlaying) return@launch
                _isDraftPlaying.value = true
                startDraftPoll(player)
            } finally {
                anyPlayStarting = false
            }
        }
    }

    /** Phase 68: pause draft playback, keeping the position for resume. */
    fun pauseVoiceDraft() {
        if (!_isDraftPlaying.value) return
        viewModelScope.launch(Dispatchers.IO + coroutineExceptionHandler) {
            try {
                getVoicePlayer().pause()
            } catch (e: Exception) {
                Timber.w(e, "VoiceMsg: pause draft failed")
            }
            _isDraftPlaying.value = false
            draftPollJob?.cancel()
            draftPollJob = null
        }
    }

    /**
     * Phase 68: single stop-playback entry shared by draft and (Plan 02)
     * history. Stops the shared player, clears playing state, resets
     * positions. Draft clip and history rows are untouched.
     */
    fun stopPlayback() {
        stopPlaybackInternal()
    }

    private fun stopPlaybackInternal() {
        draftPollJob?.cancel()
        draftPollJob = null
        historyPollJob?.cancel()
        historyPollJob = null
        try {
            voicePlayerOverride?.stop() ?: voicePlayer?.stop()
        } catch (e: Exception) {
            Timber.w(e, "VoiceMsg: stopPlayback failed")
        }
        _isDraftPlaying.value = false
        _draftPositionMs.value = 0
        // Phase 68 Plan 02: history state clears on the same entry —
        // starting any clip stops the other (single-player discipline).
        _isHistoryPlaying.value = false
        _playingMessageId.value = null
        _historyPositionMs.value = 0
    }

    private fun startDraftPoll(player: VoiceMessagePlayer) {
        draftPollJob?.cancel()
        draftPollJob = viewModelScope.launch(Dispatchers.Default + coroutineExceptionHandler) {
            while (_isDraftPlaying.value) {
                delay(250)
                _draftPositionMs.value = try {
                    player.positionMs()
                } catch (e: Exception) {
                    Timber.w(e, "VoiceMsg: draft poll failed")
                    0
                }
            }
        }
    }

    /**
     * Phase 68: discard the draft — stop playback, delete the audio file
     * immediately (no confirmation, Phase 67 cancel-discards precedent),
     * clear draft state.
     */
    fun deleteVoiceDraft() {
        stopPlaybackInternal()
        // WR-03: the slot is discarded — a racing validation must not
        // resurrect the card.
        voiceClipSession++
        // Phase 69 Plan 02 (VMSG-07): deleting the draft drops the frozen
        // transcript holder with it (the row delete removes both).
        clearTranscriptState()
        try {
            voiceClipFile?.takeIf { it.exists() }?.delete()
        } catch (e: Exception) {
            Timber.w(e, "VoiceMsg: delete draft failed")
        }
        voiceClipFile = null
        _hasVoiceClip.value = false
        _draftDurationMs.value = 0L
    }

    /**
     * Phase 68 Plan 02 (VMSG-06): history playback state. Shares the single
     * [VoiceMessagePlayer] with draft preview — starting any clip stops the
     * other (single-player discipline via [stopPlayback]).
     *
     * Rotation note (CONTEXT, WR-06): all playback state is VM memory and
     * the VM survives rotation by construction; the player handle is
     * VM-owned (no Activity reference), so ChatScreen pauses (never stops)
     * on config-change pause — selection + position survive and the user
     * resumes with one tap. Chat exit stops via [stopPlayback].
     */
    private val _playingMessageId = MutableStateFlow<String?>(null)
    val playingMessageId: StateFlow<String?> = _playingMessageId.asStateFlow()

    private val _isHistoryPlaying = MutableStateFlow(false)
    val isHistoryPlaying: StateFlow<Boolean> = _isHistoryPlaying.asStateFlow()

    private val _historyPositionMs = MutableStateFlow(0)
    val historyPositionMs: StateFlow<Int> = _historyPositionMs.asStateFlow()

    private val _historyDurationMs = MutableStateFlow(0L)
    val historyDurationMs: StateFlow<Long> = _historyDurationMs.asStateFlow()

    private var historyPollJob: Job? = null

    /**
     * Play a sent voice bubble. Missing file renders the graceful
     * unavailable Snackbar and never touches the player (T-68-05:
     * audioPath is untrusted stored text — existence-checked before
     * setDataSource, blank path is a no-op).
     */
    fun playHistoryVoice(message: ChatMessage) {
        val path = message.audioPath?.takeIf { it.isNotBlank() } ?: return
        if (anyPlayStarting) return
        anyPlayStarting = true
        viewModelScope.launch(Dispatchers.IO + coroutineExceptionHandler) {
            try {
                val file = java.io.File(path)
                if (!file.exists()) {
                    _events.tryEmit(
                        ChatEvent.Snackbar(context.getString(R.string.voice_msg_clip_unavailable))
                    )
                    return@launch
                }
                val player = getVoicePlayer()
                // Same-path resume (paused bubble) vs stop-then-play.
                var started = if (player.hasClip && player.currentPath == file.absolutePath) {
                    player.resume()
                } else {
                    stopPlaybackInternal()
                    player.play(file.absolutePath)
                }
                if (!started) {
                    player.stop()
                    started = player.play(file.absolutePath)
                }
                if (!started) return@launch
                // WR-04: same completion-before-flag window as the draft
                // path (see playVoiceDraft) — never re-arm over a dead
                // player, or the bubble sticks in "playing" with a leaked
                // poll job nothing will clear.
                if (!player.isPlaying) return@launch
                // Flag first: observers of the id must never see id-set/flag-false.
                _isHistoryPlaying.value = true
                _playingMessageId.value = message.id
                _historyDurationMs.value = message.audioDurationMs
                startHistoryPoll(player)
            } finally {
                anyPlayStarting = false
            }
        }
    }

    /** Phase 68: pause history playback, keeping the position for resume. */
    fun pauseHistoryVoice() {
        if (_playingMessageId.value == null) return
        viewModelScope.launch(Dispatchers.IO + coroutineExceptionHandler) {
            try {
                getVoicePlayer().pause()
            } catch (e: Exception) {
                Timber.w(e, "VoiceMsg: pause history failed")
            }
            // playingMessageId + position are KEPT — one tap resumes.
            _isHistoryPlaying.value = false
            historyPollJob?.cancel()
            historyPollJob = null
        }
    }

    /**
     * Seek within the active history clip (playing or paused). No-op
     * without a selected bubble — scrubbing an idle row does nothing.
     * The position flow refreshes immediately so the bar never snaps
     * back; the poll loop keeps it live afterwards while playing.
     */
    fun seekHistoryVoice(positionMs: Int) {
        if (_playingMessageId.value == null) return
        val target = positionMs.coerceAtLeast(0)
        viewModelScope.launch(Dispatchers.IO + coroutineExceptionHandler) {
            try {
                getVoicePlayer().seekTo(target)
            } catch (e: Exception) {
                Timber.w(e, "VoiceMsg: history seek failed")
            }
            _historyPositionMs.value = target
        }
    }

    /**
     * Seek within the kept draft clip (playing or paused). No-op without
     * a draft — scrubbing with no clip does nothing.
     */
    fun seekDraftVoice(positionMs: Int) {
        if (!_hasVoiceClip.value) return
        val target = positionMs.coerceAtLeast(0)
        viewModelScope.launch(Dispatchers.IO + coroutineExceptionHandler) {
            try {
                getVoicePlayer().seekTo(target)
            } catch (e: Exception) {
                Timber.w(e, "VoiceMsg: draft seek failed")
            }
            _draftPositionMs.value = target
        }
    }

    /** Phase 68: bubble-toggle convenience — pause this clip if playing, else play. */
    fun toggleHistoryVoice(message: ChatMessage) {
        if (_playingMessageId.value == message.id && _isHistoryPlaying.value) {
            pauseHistoryVoice()
        } else {
            playHistoryVoice(message)
        }
    }

    private fun startHistoryPoll(player: VoiceMessagePlayer) {
        historyPollJob?.cancel()
        historyPollJob = viewModelScope.launch(Dispatchers.Default + coroutineExceptionHandler) {
            while (_isHistoryPlaying.value) {
                delay(250)
                _historyPositionMs.value = try {
                    player.positionMs()
                } catch (e: Exception) {
                    Timber.w(e, "VoiceMsg: history poll failed")
                    0
                }
            }
        }
    }

    /**
     * Phase 68: clip-file existence for history bubbles. Exists-check only
     * (no streams) — call sites remember it per message so composition never
     * performs IO directly (T-68-08).
     */
    fun hasVoiceFile(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return try {
            java.io.File(path).exists()
        } catch (e: Exception) {
            Timber.w(e, "VoiceMsg: hasVoiceFile failed")
            false
        }
    }

    fun launchModelSelection(modelId: String, providerType: ProviderType, endpointId: Long? = null) {
        val state = snapshot()

        // Mid-conversation model change: local<->remote (or remote<->local)
        // switches park behind the new-chat confirm dialog (incompatible
        // contexts). Local->local stays in the SAME conversation — no
        // dialog: history is model-agnostic text and the engine remounts
        // lazily on the next send (switchToLiteRT unloads atomically).
        // Check memory for local models BEFORE mutating conversationModelId,
        // accounting for any currently loaded model's reclaimable RAM.
        if (providerType == ProviderType.LITE_RT_LM) {
            val model = _connection.value.localModels.firstOrNull { it.filePath == modelId }
            val loadedPath = runCatching { engineManager.getActiveEngine()?.modelPath }.getOrNull()
            val reclaimable = if (loadedPath != null && loadedPath != modelId) {
                _connection.value.localModels.firstOrNull { it.filePath == loadedPath }?.sizeBytes ?: 0L
            } else {
                0L
            }
            val warn = if (model != null) {
                if (reclaimable > 0L) {
                    runCatching { memoryChecker.shouldWarn(model.sizeBytes, reclaimable) }
                        .getOrElse { memoryChecker.shouldWarn(model.sizeBytes) }
                } else {
                    memoryChecker.shouldWarn(model.sizeBytes)
                }
            } else {
                false
            }
            if (model != null && warn) {
                updateConnection { it.copy(memoryWarningModel = model) }
                return
            }
        }
        val conversationModelId = state.conversationModelId
        if (conversationModelId != null && state.messages.isNotEmpty() &&
            (modelId != conversationModelId || providerType != state.conversationProviderType)) {
            val localToLocal = providerType == ProviderType.LITE_RT_LM &&
                state.conversationProviderType == ProviderType.LITE_RT_LM
            if (!localToLocal) {
                updateConnection { it.copy(pendingModelSwitch = ModelSwitchRequest(modelId, providerType, endpointId)) }
                return
            }
            updateConnection {
                it.copy(conversationModelId = modelId, conversationProviderType = providerType)
            }
        }
        // The new selection fits (or isn't a local model): drop any stale
        // warning left by a previously selected bigger model.
        if (_connection.value.memoryWarningModel != null) {
            updateConnection { it.copy(memoryWarningModel = null) }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            setSelectedModel(modelId, providerType, endpointId, isSameModel = false)
        }
    }

    fun confirmModelSwitch() {
        val pending = _connection.value.pendingModelSwitch ?: return
        viewModelScope.launch(coroutineExceptionHandler) {
            // Create new conversation, clearing old ID and messages
            updateTranscript {
                it.copy(
                    conversationId = null,
                    messages = emptyList(),
                    streamingContent = "",
                    streamingReasoning = "",
                    error = null
                )
            }
            updateConnection {
                it.copy(
                    conversationModelId = pending.modelId,
                    conversationProviderType = pending.providerType,
                    pendingModelSwitch = null,
                )
            }
            setSelectedModel(pending.modelId, pending.providerType, pending.endpointId, isSameModel = false)
        }
    }

    fun cancelModelSwitch() {
        updateConnection { it.copy(pendingModelSwitch = null) }
    }

    fun dismissModelUnavailable() {
        updateConnection { it.copy(
            modelUnavailable = false,
            conversationModelId = null,
            conversationProviderType = null
        ) }
        // 2026-10-04: dismissing also drops the dangling selection —
        // otherwise the light sits red with no message and no way
        // forward (silent RED). The user re-picks from the selector.
        activeModelSelection.disconnectLocal()
        activeModelSelection.clearRemote()
    }

    /**
     * 2026-10-04: re-attempt the local mount for the current conversation
     * (or selection) after a load failure — memory freed or file restored
     * since. Clears the sticky load banner first; success heals to GREEN
     * via the normal connect path, failure re-reports via banner.
     * No-op without a local model bound. Never blocks: the mount runs
     * off-main inside [preloadLocalModel].
     */
    fun retryLocalMount() {
        val modelId = _connection.value.conversationModelId
            ?.takeIf { _connection.value.conversationProviderType == ProviderType.LITE_RT_LM }
            ?: _connection.value.selectedLocalModelId
            ?: return
        updateConnection { it.copy(modelLoadError = null) }
        if (engineManager.getActiveEngine()?.modelPath == modelId) {
            refreshActiveBackend()
            return
        }
        activeModelSelection.markLocalLoading(modelId)
        viewModelScope.launch(coroutineExceptionHandler) {
            preloadLocalModel(modelId)
        }
    }

    fun confirmLoadMemoryWarning() {
        val model = _connection.value.memoryWarningModel ?: return
        updateConnection { it.copy(memoryWarningModel = null) }
        val providerType = if (model.isLiteRtLm()) ProviderType.LITE_RT_LM else ProviderType.LITE_RT_LM
        viewModelScope.launch(coroutineExceptionHandler) {
            setSelectedModel(model.filePath, providerType, null, isSameModel = false)
        }
    }

    fun dismissMemoryWarning() {
        updateConnection { it.copy(memoryWarningModel = null) }
    }

    private fun setSelectedModel(modelId: String, providerType: ProviderType, endpointId: Long?, isSameModel: Boolean) {
        // Explicit user pick lifts the New-chat auto-select suppression —
        // from here on the hook only fires when nothing is selected.
        suppressAutoSelect = false
        val oldLocalId = _connection.value.selectedLocalModelId
        val oldRemoteId = _connection.value.selectedRemoteModelId
        val oldInstance = _connection.value.loadedInstanceId

        if (providerType == ProviderType.LITE_RT_LM) {
            activeModelSelection.selectLocalPending(modelId)
            updateConnection {
                it.copy(
                    selectedLocalModelId = modelId,
                    selectedRemoteModelId = null,
                    selectedRemoteProvider = null
                )
            }
            // 2026-10-04 Caso 1: picking a model mounts it in the
            // background (loading indicator on, input locked until
            // mounted) — the choice lands in memory, the first send
            // never waits on a cold mount. Skipped when the engine
            // already serves it, and never for a file missing from
            // disk (the send path surfaces DownloadModelFirst).
            // Runs off-main inside preload; the screen never freezes.
            if (java.io.File(modelId).exists() &&
                engineManager.getActiveEngine()?.modelPath != modelId
            ) {
                activeModelSelection.markLocalLoading(modelId)
                viewModelScope.launch(coroutineExceptionHandler) {
                    preloadLocalModel(modelId)
                }
            }
        } else {
            viewModelScope.launch(coroutineExceptionHandler) {
                val endpoint = if (endpointId != null && endpointId != 0L) {
                    endpointRepository.getById(endpointId)
                } else {
                    endpointRepository.getActive()
                }
                if (endpoint != null) {
                    if (endpointRepository.getActive()?.id != endpoint.id) {
                        endpointRepository.activateEndpoint(endpoint.id)
                    }
                    activeModelSelection.selectRemote(modelId, providerType, endpoint.id)
                }
            }
            updateConnection {
                it.copy(
                    selectedLocalModelId = null,
                    selectedRemoteModelId = modelId,
                    selectedRemoteProvider = providerType
                )
            }
        }

        if (isSameModel) {
            val needsReload = when (providerType) {
                ProviderType.LITE_RT_LM -> engineManager.getActiveEngine() == null
                else -> false
            }
            if (!needsReload) return
        }

        // Unload previous model. Local->local needs NO explicit unload:
        // preload's switchToLiteRT unloads the old engine atomically first
        // (same monitor). A concurrent unload here could win the monitor
        // AFTER the fresh init and kill the just-mounted engine — the
        // switch that never finished loading. Local->remote keeps the
        // explicit unload (nothing else will free the RAM).
        if (oldLocalId != null && oldLocalId != modelId &&
            providerType != ProviderType.LITE_RT_LM
        ) {
            viewModelScope.launch(coroutineExceptionHandler + Dispatchers.Default) {
                try { engineManager.unloadCurrent() } catch (e: Exception) { Timber.e(e, "Chat: unloadCurrent failed") }
            }
            activeModelSelection.disconnectLocal()
        }
        // 2026-10-04 Casos 1-2 ordered server switch (single coroutine):
        // unload the previous server-side model BEFORE selecting and
        // loading the new one — never hold two server models (server
        // GPU), and never unload the just-loaded one (the old split
        // launches raced). Same-model repicks skip both sides.
        viewModelScope.launch(coroutineExceptionHandler) {
            if (oldRemoteId != null && oldRemoteId != modelId && oldInstance != null) {
                try {
                    endpointRepository.getActive()?.let { endpoint ->
                        // RUNTIME-04: cleanUp() unloads the model on the helper
                        // (the helper stores the instanceId internally after
                        // initialize() returned).
                        providerRouter.resolveHelper(endpoint, oldRemoteId).cleanUp()
                    }
                } catch (e: Exception) { Timber.e(e, "Chat: LMStudio unload failed") }
            }
            if (providerType == ProviderType.LITE_RT_LM) {
                // Leaving remote behind: drop the stale remote selection
                // (no selectRemote follows to overwrite it).
                if (oldRemoteId != null && oldRemoteId != modelId) {
                    activeModelSelection.clearRemote()
                }
                return@launch
            }
            if (providerType == ProviderType.LM_STUDIO) {
                try {
                    updateConnection { it.copy(loadedInstanceId = null) }
                    val endpoint = endpointRepository.getActive()
                    if (endpoint != null) {
                        // RUNTIME-04: route through the unified LlmModelHelper surface.
                        val helper = providerRouter.resolveHelper(endpoint, modelId)
                        helper.initialize(modelId)
                        // Stale-load guard (mirror of the local mount
                        // guard): the selection moved on mid-load — store
                        // nothing for a model nobody wants anymore.
                        if (activeModelSelection.remoteSelection.value.modelId != modelId) {
                            return@launch
                        }
                        val instanceId =
                            (helper as? com.warped.data.remote.provider.LmStudioHelper)
                                ?.getInstanceId()
                        if (instanceId != null) {
                            updateConnection { it.copy(loadedInstanceId = instanceId) }
                        }
                        // A successful load proves reachability: mark
                        // Connected now instead of waiting for a probe
                        // (and align the probe guard so the collector
                        // does not redundantly re-probe).
                        updateConnection {
                            it.copy(connectionStatus = ConnectionStatus.Connected)
                        }
                        lastProbedEndpointId = endpoint.id
                        loadGeneration.incrementAndGet()
                    }
                } catch (e: Exception) { Timber.e(e, "Chat: LMStudio load failed") }
            }
        }

        refreshActiveBackend()
    }

    fun updateParameters(params: GenerationParameters) {
        updateConnection { it.copy(generationParameters = params) }
    }

    /** @deprecated Use [toggleThinking]: the header toggle is the single thinking switch. */
    @Deprecated("Use toggleThinking", ReplaceWith("toggleThinking()"))
    fun toggleReasoning() {
        toggleThinking()
    }

    /**
     * Verified capabilities for a local model file. Uses the allowlist
     * (verified-only) via [ModelAllowlistRepository.effectiveCapabilities] —
     * NEVER the raw `LocalModel.capabilities` lazy default (all-true), which
     * silently disables every capability gate. Null when no local model is
     * selected or the file is unknown (callers fail open for remote/unknown).
     */
    fun verifiedLocalCapabilities(filePath: String?): ModelCapabilities? {
        if (filePath == null) return null
        val model = _connection.value.localModels.firstOrNull { it.filePath == filePath }
            ?: return null
        return modelAllowlistRepository.effectiveCapabilities(model)
    }

    /**
     * 41-02: Decide whether the active model supports thinking.
     * Local model id has priority; falls back to the remote model id.
     * Returns false when no model is selected.
     *
     * 48 (WR-03): capability check, not a presence check — consults the
     * allowlist-verified reasoning flag. Fail-open while the model list
     * has not loaded yet (unknown ≠ unsupported). Remote models have no
     * capability data source yet, so presence still gates there.
     */
    private fun supportsThinkingFor(localId: String?, remoteId: String?): Boolean {
        if (localId != null) {
            val models = _connection.value.localModels
            if (models.isEmpty()) return true
            return verifiedLocalCapabilities(localId)?.reasoning == true
        }
        return remoteId != null
    }

    /**
     * Strict capability gate for **"only tool-capable models call tools"**.
     * Local models delegate to [com.warped.data.agentic.ToolCapabilityResolver.localModelSupportsTools]
     * (allowlist-verified or native GGUF Jinja `supportsToolCalls`); remote models delegate to
     * [com.warped.data.agentic.ToolCapabilityResolver.remoteProviderSupportsTools].
     */
    internal fun supportsToolsFor(
        localId: String?,
        remoteProvider: ProviderType?,
        remoteId: String?,
    ): Boolean {
        if (localId != null) {
            val llamaCaps = if (localId.endsWith(".gguf", ignoreCase = true) &&
                runCatching { engineManager.getActiveEngine()?.modelPath == localId }.getOrDefault(false)
            ) {
                runCatching { engineManager.getLlamaCppEngine()?.getCapabilities() }.getOrNull()
            } else {
                null
            }
            return com.warped.data.agentic.ToolCapabilityResolver.localModelSupportsTools(
                modelPath = localId,
                allowlist = modelAllowlistRepository,
                llamaCapabilities = llamaCaps,
            )
        }
        if (remoteId != null && remoteProvider != null) {
            return com.warped.data.agentic.ToolCapabilityResolver.remoteProviderSupportsTools(remoteProvider)
        }
        return false
    }

    /**
     * 41-02: Flip the "Thinking" toggle and persist via DataStore. The actual UI
     * state value is updated by the AdvancedPreferences collector in init().
     */
    fun toggleThinking() {
        // Single source of truth: the header toggle drives BOTH the
        // persisted enableThinking (local helper init) and the live
        // reasoningEnabled that travels in every ChatRequest (providers
        // + think-panel parsing). A split-brain here sent thinking
        // params with the toggle off (user report 2026-10-03).
        val next = !_input.value.enableThinking
        updateInput { it.copy(enableThinking = next, reasoningEnabled = next) }
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.setThinkingEnabled(next)
        }
    }

    fun loadLastConversation() {
        val lastId = activeModelSelection.getLastConversation()
        if (lastId > 0) {
            selectConversation(lastId)
        } else {
            // 2026-10-04: fresh start with no chat to restore — drop any
            // stale (rehydrated) selection instead of mounting it. The
            // user picks from the selector; Casos 2-3 auto-load only
            // applies to an existing chat bound to a model.
            activeModelSelection.disconnectLocal()
            activeModelSelection.clearRemote()
            suppressAutoSelect = true
        }
    }

    /**
     * Zero-friction model selection for fresh chats: if nothing is currently
     * selected or loading, automatically select the first installed local
     * model (or first configured remote endpoint) so the user can start typing
     * immediately without being blocked by the model-picker sheet.
     */
    fun ensureDefaultModelSelected() {
        val conn = _connection.value
        if (conn.selectedLocalModelId != null || conn.selectedRemoteModelId != null || conn.isLoadingModel) {
            return
        }
        // Prefer an already-loaded local model, otherwise the first local model
        // that fits current available RAM so auto-selection never interrupts a
        // fresh chat with an unprompted Memory Warning dialog.
        val activePath = engineManager.getActiveEngine()?.modelPath
        val fittingLocal = conn.localModels.firstOrNull { it.filePath == activePath }
            ?: conn.localModels.firstOrNull { !memoryChecker.shouldWarn(it.sizeBytes) }
        if (fittingLocal != null) {
            launchModelSelection(fittingLocal.filePath, ProviderType.LITE_RT_LM, null)
            return
        }
        val firstRemote = conn.endpoints.firstOrNull { !it.modelId.isNullOrBlank() }
        if (firstRemote != null) {
            launchModelSelection(firstRemote.modelId!!, firstRemote.apiType, firstRemote.id)
        }
    }

    /** Exports the active conversation transcript as clean Markdown for sharing or copying. */
    fun exportConversationMarkdown(): String {
        val msgs = _transcript.value.messages
        if (msgs.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("# Warped Chat\n\n")
        for (msg in msgs) {
            if (msg.role == Role.TOOL) continue
            val speaker = when (msg.role) {
                Role.USER -> "**You**"
                Role.ASSISTANT -> "**Warped**"
                else -> "**${msg.role.name}**"
            }
            sb.append(speaker).append("\n\n")
            if (msg.content.isNotBlank()) {
                sb.append(msg.content.trim()).append("\n\n")
            }
            sb.append("---\n\n")
        }
        return sb.toString().trim()
    }

    /** Deletes the current persisted conversation and resets to a clean chat keeping the selected model. */
    fun deleteCurrentConversation() {
        val id = _transcript.value.conversationId
        newConversation(preserveSelection = true)
        if (id != null && id > 0) {
            viewModelScope.launch(coroutineExceptionHandler) {
                chatRepository.deleteConversation(id)
            }
        }
    }

    fun clearError() {
        updateTranscript { it.copy(error = null) }
    }

    /**
     * 48 (WR-06): takes the row's String id — [ChatMessage.id] defaults to a
     * UUID, so a just-sent message not yet reloaded from Room keeps a
     * non-numeric id a Long parameter cannot express. The DB delete still
     * needs the numeric key, parsed best-effort; the local filter always
     * matches on the String id so the bubble disappears immediately.
     */
    fun deleteMessage(messageId: String) {
        // Phase 68 Plan 02: deleting a voice message orphans its clip — the
        // row is the source of truth, so the file goes best-effort right
        // after the DB delete (draft-or-bubble delete removes the file
        // immediately, per CONTEXT).
        //
        // WR-05: resolve from the repository first (Room row), not just the
        // in-memory transcript — a delete for a row outside the loaded
        // transcript otherwise leaks its clip in filesDir/voice forever.
        // Transcript stays as the fallback (UUID ids of just-sent rows have
        // no numeric key; repository failure must never block the delete).
        val transcriptPath = _transcript.value.messages.firstOrNull { it.id == messageId }?.audioPath
        // History rewritten: next local turn rebuilds the native conversation.
        historyEpoch.incrementAndGet()
        viewModelScope.launch(coroutineExceptionHandler) {
            val numericId = messageId.toLongOrNull()
            var repoPath: String? = null
            if (numericId != null) {
                try {
                    repoPath = chatRepository.getMessageAudioPath(numericId)
                } catch (e: Exception) {
                    Timber.w(e, "VoiceMsg: audio-path lookup failed, using transcript")
                }
            }
            numericId?.let { chatRepository.deleteMessage(it) }
            updateTranscript { state ->
                state.copy(messages = state.messages.filter { it.id != messageId })
            }
            val audioPath = repoPath ?: transcriptPath
            deleteVoiceClipFile(audioPath)
        }
    }

    /**
     * WR-05 (+ IN-06 hardening for this path): best-effort voice-clip
     * delete confined to filesDir/voice. Canonical-path check keeps a
     * tampered DB row from aiming the delete at an arbitrary app file; a
     * failed delete after a successful DB delete is logged loudly (leak
     * visibility) instead of swallowed.
     */
    private fun deleteVoiceClipFile(audioPath: String?) {
        if (audioPath.isNullOrBlank()) return
        try {
            val allowedDirs = listOf("voice", "voicegen/out", "musicgen/out").map {
                java.io.File(context.filesDir, it).canonicalPath + "/"
            }
            val target = java.io.File(audioPath).canonicalFile
            if (allowedDirs.none { target.path.startsWith(it) }) {
                Timber.w("VoiceMsg: refusing clip delete outside audio dirs: %s", audioPath)
                return
            }
            if (target.exists() && !target.delete()) {
                Timber.w("VoiceMsg: voice message file delete returned false: %s", target.path)
            }
        } catch (e: Exception) {
            Timber.w(e, "VoiceMsg: voice message file delete failed")
        }
    }

    /** Room-sourced call sites holding the numeric key. */
    fun deleteMessage(messageId: Long) = deleteMessage(messageId.toString())

    fun clearModelLoadError() {
        updateConnection { it.copy(modelLoadError = null) }
    }

    /**
     * CHAT-08: Fetch the available models for a network endpoint via the provider's
     * `listModels()` API. Populates `uiState.endpointModels[endpointId]`.
     */
    fun fetchEndpointModels(endpointId: Long) {
        viewModelScope.launch(coroutineExceptionHandler) {
            val endpoint = _connection.value.endpoints.firstOrNull { it.id == endpointId } ?: return@launch
            val modelId = endpoint.modelId ?: ""
            val provider = providerRouter.resolve(endpoint, modelId)
            provider.listModels()
                .onSuccess { models ->
                    updateConnection { state ->
                        state.copy(
                            endpointModels = state.endpointModels + (endpointId to models.map { it.id })
                        )
                    }
                }
                .onFailure { e ->
                    Timber.w(e, "ChatViewModel: fetchEndpointModels($endpointId) failed")
                }
        }
    }

    /**
     * CHAT-08: Eagerly fetch models for all known network endpoints.
     * Called when the model picker sheet opens.
     */
    fun fetchAllEndpointModels() {
        _connection.value.endpoints.forEach { endpoint ->
            fetchEndpointModels(endpoint.id)
        }
    }

    private fun refreshActiveBackend() {
        // Loading-flag heal: the selection collector derives isLoadingModel
        // from localSelection.isLoading, but some paths leave
        // LocalSelection(modelId, connected=false, loading=false) behind
        // while the engine is already loaded for that same path (restart
        // restore rehydrates pending; the provider lazy-loads without
        // touching selection). Reconcile against engine truth here — read the raw engine path and
        // the raw selection (NOT isLocalModelLoaded, which derives from the
        // stuck connected flag and would be circular). Emitting connectLocal
        // lets the untouched collector clear isLoadingModel itself.
        val selectedLocalId = _connection.value.selectedLocalModelId
        val enginePath = engineManager.getActiveEngine()?.modelPath
        if (selectedLocalId != null &&
            enginePath == selectedLocalId &&
            !activeModelSelection.localSelection.value.isConnected
        ) {
            activeModelSelection.connectLocal(selectedLocalId, ProviderType.LITE_RT_LM)
        }
        val connection = _connection.value
        val isLocal = connection.selectedLocalModelId != null && connection.isLocalModelLoaded
        val backend = if (isLocal) {
            engineManager.getActiveEngine()?.backend
        } else null
        val isLoaded = isLocal && engineManager.getActiveEngine() != null
        val toolsCapable = supportsToolsFor(
            localId = connection.selectedLocalModelId,
            remoteProvider = connection.selectedRemoteProvider,
            remoteId = connection.selectedRemoteModelId,
        )
        updateConnection {
            it.copy(
                activeBackend = backend,
                isLocalModelLoaded = isLocal && isLoaded,
                activeModelSupportsTools = toolsCapable,
            )
        }
    }

    fun unloadLocalModels() {
        try { engineManager.scheduleUnload() } catch (e: Exception) { Timber.e(e, "Chat: scheduleUnload failed") }
        updateConnection { it.copy(isLocalModelLoaded = false, activeBackend = null) }
    }

    /**
     * Mount driver: mounts [filePath] into the engine. Called from the
     * send path (after `markLocalLoading`) and from chat open (user
     * decision: opening a chat always loads its local model) — never
     * from selection sites. State flows ONLY through
     * [ActiveModelSelection] (`connectLocal` / `markLocalDisconnected`);
     * the selection collector owns `isLoadingModel`/`loadingModelName`
     * (input locked while loading). This function writes `modelLoadError`
     * only. Failures keep the selection (pending) so retrying just works.
     */
    private suspend fun preloadLocalModel(filePath: String) {
        // 2026-10-04 mount dedup: pick+immediate-send (and open+send)
        // otherwise stack two concurrent native inits for the same file.
        // The second caller JOINS the in-flight one (bounded wait) and
        // returns — the send's post-check below verifies the engine, so
        // a still-missing engine surfaces the normal load-failed path
        // instead of hanging. Never blocks the UI thread (all callers
        // are off-main) and never waits forever (timeout).
        if (!mountsInFlight.add(filePath)) {
            withTimeoutOrNull(MOUNT_JOIN_TIMEOUT_MS) {
                while (mountsInFlight.contains(filePath)) {
                    kotlinx.coroutines.delay(100)
                }
            }
            return
        }
        try {
            mountBody(filePath)
        } finally {
            mountsInFlight.remove(filePath)
        }
    }

    /**
     * Paths with a mount currently running. Send/pick/open/retry all
     * funnel through [preloadLocalModel], which joins instead of
     * stacking duplicates. Main-confined in practice (all launches are
     * viewModelScope); synchronized set for the cross-thread reads.
     */
    /**
     * Bumped whenever the transcript history is rewritten outside a normal
     * turn (message delete). Part of [ChatRequest.historyKey] so the local
     * engine rebuilds its native conversation instead of keeping turns the
     * user removed in its KV context.
     */
    private val historyEpoch = java.util.concurrent.atomic.AtomicLong(0)

    private val mountsInFlight =
        java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** Bounded join window for a duplicate mount (slow mounts keep their lane). */
    private companion object {
        const val MOUNT_JOIN_TIMEOUT_MS = 30_000L
        /** Streaming answers are checkpointed to Room at most this often. */
        const val DRAFT_SAVE_INTERVAL_MS = 3_000L
        /** Consecutive silent listens before hands-free mode turns itself off. */
        const val HANDS_FREE_MAX_RETRIES = 2
    }

    private suspend fun mountBody(filePath: String) {
        val model = _connection.value.localModels.firstOrNull { it.filePath == filePath }
        // The currently mounted model (if a different one) is closed before
        // the new init — count its resident set as reclaimable.
        val loadedPath = engineManager.getActiveEngine()?.modelPath
        val reclaimable = if (loadedPath != null && loadedPath != filePath) {
            _connection.value.localModels.firstOrNull { it.filePath == loadedPath }?.sizeBytes ?: 0L
        } else 0L
        val fits = model == null || if (reclaimable > 0) {
            memoryChecker.canLoadModel(model.sizeBytes, reclaimable)
        } else {
            memoryChecker.canLoadModel(model.sizeBytes)
        }
        if (model != null && !fits) {
            val memInfo = memoryChecker.getMemoryInfo()
            val modelMB = model.sizeBytes / (1024 * 1024)
            val availMB = memInfo.availableBytes / (1024 * 1024)
            // Memory guard: no engine load follows — clear the loading
            // flag via selection (kept for retry after freeing memory).
            activeModelSelection.markLocalDisconnected()
            updateConnection {
                it.copy(
                    modelLoadError = context.getString(R.string.error_no_memory_fmt, modelMB, availMB),
                )
            }
            return
        }

        if (model != null) {
            parameterStore.update(model.parameters)
        }

        updateConnection { it.copy(modelLoadError = null) }
        try {
            withContext(Dispatchers.Default) {
                engineManager.switchToLiteRT(filePath)
            }
            // Stale-mount guard: the selection moved on while mounting
            // (new chat, repick) — do NOT connect a model nobody wants
            // anymore. Without this the late completion resurrects a dead
            // selection (wrong-engine sends, phantom loading, locked input
            // on a chat the user already left).
            if (activeModelSelection.localSelection.value.modelId != filePath) {
                Timber.d("ChatVM: stale mount for $filePath ignored (selection moved on) — unloading")
                engineManager.unloadCurrent()
                return
            }
            activeModelSelection.connectLocal(filePath, ProviderType.LITE_RT_LM)
            everLoadedPaths.add(filePath)
            refreshActiveBackend()
            // Pre-warm the native conversation & prefill its system preface in
            // the background while the user types so first-token latency drops.
            val warmHelper = runCatching {
                providerRouter.resolveLocalHelper(ProviderType.LITE_RT_LM, filePath)
            }.getOrNull() as? com.warped.data.local.inference.LiteRtLlmHelper
            if (warmHelper != null && _transcript.value.messages.isEmpty()) {
                val warmParams = _connection.value.generationParameters
                val warmSystem = _systemPrompt.value
                val warmWebOverride = _connection.value.webOverride
                val warmThinking = _input.value.enableThinking && _input.value.supportsThinking
                val warmHistoryKey = _transcript.value.conversationId?.let {
                    "$it:${historyEpoch.get()}:${warmSystem?.hashCode() ?: 0}"
                }
                viewModelScope.launch(Dispatchers.Default) {
                    warmHelper.warmUpConversation(
                        parameters = warmParams,
                        systemPrompt = warmSystem,
                        webOverride = warmWebOverride,
                        thinking = warmThinking,
                        historyKey = warmHistoryKey,
                    )
                }
            }
        } catch (e: Exception) {
            // Same staleness rule on failure: never clear another turn's
            // loading flag nor banner a chat the user already left.
            if (activeModelSelection.localSelection.value.modelId == filePath) {
                activeModelSelection.markLocalDisconnected()
                updateConnection { it.copy(modelLoadError = e.message) }
            }
            if (e is CancellationException) throw e
        } catch (t: Throwable) {
            // 2026-10-04 stuck-Loading fix: Errors (notably OOM) are not
            // Exceptions — without this the loading flag (and the
            // "Loading model" row) stayed up forever with no message.
            if (activeModelSelection.localSelection.value.modelId == filePath) {
                activeModelSelection.markLocalDisconnected()
                updateConnection {
                    it.copy(modelLoadError = t.message ?: t.javaClass.simpleName)
                }
            }
        }
    }

    private fun LocalModel.isLiteRtLm(): Boolean =
        modelFormat.equals("LITERTLM", ignoreCase = true) || filePath.endsWith(".litertlm", ignoreCase = true)

    /**
     * Phase 53 (SRC-02): union of all N fetched sources in fetch-block order
     * from the terminal per-source snapshot. OK rows carry their extracted
     * text; skipped rows carry null text with OMITIDA status. 6th+ ignored
     * URLs never entered progress state and stay excluded.
     */
    private fun buildSourceDetails(
        blockOrder: List<String>,
        fused: MultiUrlResult.Fused,
    ): List<GroundedSource> =
        blockOrder.distinct().take(MultiUrlFetcher.MAX_URLS).map { url ->
            val text = fused.pageTexts[url]
            if (text != null) {
                GroundedSource(url = url, extractedText = text, status = GroundedSourceStatus.OK)
            } else {
                GroundedSource(url = url, extractedText = null, status = GroundedSourceStatus.OMITIDA)
            }
        }

    private suspend fun ensureConversation(firstMessage: String, hasMedia: Boolean = false): Long {
        val state = snapshot()
        if (state.conversationId != null) {
            // Quick-task (activation-new-chat): activation-created rows
            // arrive titled "New Chat" with zero messages — title from the
            // first message so history keeps the first-message convention.
            // 2026-10-04 title-heal: a row still carrying the default title
            // while holding text (ghost-turn spill, legacy rows) is
            // retitled too — "New Chat" shows only for textless chats.
            // Fail-open: a title lookup must never kill the turn.
            val needsTitle = state.messages.isEmpty() || isDefaultTitle(
                try {
                    chatRepository.getConversationTitle(state.conversationId)
                } catch (e: Exception) {
                    null
                },
            )
            if (needsTitle) {
                try {
                    chatRepository.updateConversationTitle(
                        state.conversationId,
                        conversationTitle(firstMessage, hasMedia),
                    )
                } catch (e: Exception) {
                    Timber.w(e, "Chat: activation row retitle failed")
                }
            }
            return state.conversationId
        }

        val title = conversationTitle(firstMessage, hasMedia)
        val effectiveModelId = state.selectedLocalModelId ?: state.selectedRemoteModelId
        val effectiveProvider = state.selectedLocalModelId?.let { ProviderType.LITE_RT_LM }
            ?: state.selectedRemoteProvider ?: ProviderType.LITE_RT_LM
        val effectiveEndpointId = if (effectiveProvider == ProviderType.LITE_RT_LM) {
            0L
        } else {
            activeModelSelection.remoteSelection.value.endpointId ?: 0L
        }
        val conversationId = chatRepository.createConversation(
            title = title,
            providerType = effectiveProvider,
            modelId = effectiveModelId,
            endpointId = effectiveEndpointId
        )
        updateTranscript { it.copy(conversationId = conversationId) }
        updateConnection {
            it.copy(
                conversationModelId = effectiveModelId,
                conversationProviderType = effectiveProvider
            )
        }
        // System prompt set before the row existed: persist it now.
        _systemPrompt.value?.let { prompt ->
            runCatching { chatRepository.setSystemPrompt(conversationId, prompt) }
        }
        // Phase 53 (TOGGLE-01): apply a pre-first-send override held as
        // pending, then clear it — subsequent reads hit the row.
        pendingWebOverride?.let { pending ->
            try {
                chatRepository.setWebOverride(conversationId, pending)
                updateConnection { it.copy(webOverride = pending) }
            } catch (e: Exception) {
                Timber.e(e, "Chat: applying pending web override failed")
            }
            pendingWebOverride = null
        }
        activeModelSelection.saveLastConversation(conversationId)
        return conversationId
    }

    private fun conversationTitle(firstMessage: String, hasMedia: Boolean): String = when {
        firstMessage.isBlank() && hasMedia -> "Image conversation"
        firstMessage.length > 50 -> firstMessage.take(50) + "..."
        else -> firstMessage
    }

    /**
     * 2026-10-04 title-heal: the default "New Chat" title (or a blank one)
     * is a placeholder — it must never survive next to real text.
     * Compared against resources so EN/ES installs both match.
     */
    private fun isDefaultTitle(title: String?): Boolean {
        if (title.isNullOrBlank()) return true
        return try {
            title == context.getString(R.string.new_chat)
        } catch (e: Exception) {
            false
        }
    }

    private suspend fun isModelAvailable(modelId: String, providerType: ProviderType): Boolean {
        // The LOCAL branch below is a mandatory exhaustive reference to the
        // deprecated legacy entry (persisted rows may still carry it) — not new use.
        @Suppress("DEPRECATION")
        val available = when (providerType) {
            ProviderType.LOCAL, ProviderType.LITE_RT_LM -> {
                // 2026-10-04 silent-RED fix: the DB row is not enough — the
                // file itself must exist on disk (wiped app storage leaves
                // a row pointing at nothing; the mount then fails instantly
                // and the transient banner left a silent red behind).
                // stat() is Main-safe; this runs in suspend context anyway.
                localModelRepository.existsByFilePath(modelId) &&
                    java.io.File(modelId).exists()
            }
            else -> {
                _connection.value.endpoints.any { it.modelId == modelId && it.apiType == providerType }
            }
        }
        return available
    }

    private var lastAutoAppliedModelId: String? = null

    /**
     * Endpoint id the remote probe already attempted (same once-per-
     * session contract as the cold-start mount). Null clears on
     * deselection so reselecting probes again.
     */
    private var lastProbedEndpointId: Long? = null

    /**
     * Bumped on every successful server-side load ([setSelectedModel]
     * LM Studio branch). Lets an in-flight [probeRemoteEndpoint] stand
     * down when the load proved reachability more recently.
     */
    private val loadGeneration = AtomicLong(0L)

    /**
     * One-shot reachability probe for a remote endpoint. TestConnection
     * never throws (providers map failures to Disconnected); the
     * timeout + stale-selection guards are ours. Main-thread confined
     * state writes only.
     */
    private suspend fun probeRemoteEndpoint(endpointId: Long, modelId: String) {
        // A load that lands mid-probe supersedes it: the load proved
        // reachability more recently than this probe started, so a late
        // Disconnected must not overwrite the fresh Connected.
        val genAtStart = loadGeneration.get()
        val status = try {
            val endpoint = endpointRepository.getById(endpointId) ?: return
            // No IO hop: Room + Retrofit suspend fns are main-safe; the
            // timeout bounds the whole probe (also keeps the flow
            // deterministic under test dispatchers).
            val result = kotlinx.coroutines.withTimeoutOrNull(15_000L) {
                providerRouter.resolve(endpoint, modelId).testConnection()
            }
            result?.getOrNull() ?: ConnectionStatus.Disconnected
        } catch (e: Exception) {
            Timber.w(e, "ChatVM: remote probe failed")
            ConnectionStatus.Disconnected
        }
        // Stale guard: only apply if the selection hasn't moved on and
        // no successful load landed while this probe was in flight.
        if (activeModelSelection.remoteSelection.value.endpointId == endpointId &&
            genAtStart == loadGeneration.get()
        ) {
            updateConnection { it.copy(connectionStatus = status) }
            if (status != ConnectionStatus.Connected) {
                val name = activeModelSelection.remoteSelection.value.modelId ?: modelId
                _events.tryEmit(
                    ChatEvent.Snackbar(context.getString(R.string.remote_probe_failed_fmt, name))
                )
            }
        }
    }

    /**
     * Model paths the auto-select hook has already seen (loop guard —
     * the selection flow round-trips asynchronously). New chat freezes
     * today's files into the set so nothing reselects behind the user's
     * back; only a genuinely NEW path (download/import) auto-selects.
     */
    private var autoSelectSeenPaths = mutableSetOf<String>()

    /**
     * Hard auto-select kill-switch (2026-10-04): set on New chat (and
     * fresh start with no chat) — while set, NOTHING preselects, not
     * even a late first-emission of the models list or a download that
     * lands mid-picker. Cleared only by an explicit user pick
     * ([setSelectedModel]) — opening an existing chat drives its own
     * selection and needs no clearing. Fresh installs (never pressed)
     * still auto-pick the first model for immediate usability.
     */
    private var suppressAutoSelect = false

    /**
     * Fresh (model-less) row created by the latest [newConversation],
     * claimed for the chosen model on the first send. Null once claimed
     * or when opening an existing chat — at most one empty row exists.
     */
    @Volatile
    private var freshConversationId: Long? = null

    /**
     * Model paths that completed at least one engine load in this process
     * (user decision 2026-10-02: the loading row says "for the first time"
     * only for paths never loaded before). Main-thread confined: written in
     * [preloadLocalModel]'s post-load continuation, read by the selection
     * collector — both on the main dispatcher.
     */
    @VisibleForTesting
    internal val everLoadedPaths = mutableSetOf<String>()

    private fun autoApplySmartPreset(modelId: String) {
        if (modelId == lastAutoAppliedModelId) return
        lastAutoAppliedModelId = modelId
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                val models = localModelRepository.observeModels().first()
                val model = models.firstOrNull { it.filePath == modelId } ?: return@launch
                val memInfo = memoryChecker.getMemoryInfo()
                val fileName = model.filePath.substringAfterLast('/')
                val verifiedThinking = modelAllowlistRepository.findByModelFile(fileName)
                    ?.capabilities?.supportsThinking
                    ?: modelAllowlistRepository.supportsThinking(model.name)
                val result = SmartPresetCalculator.calculate(
                    memInfo,
                    model.sizeBytes,
                    modelName = model.name,
                    thinking = verifiedThinking,
                )
                parameterStore.update(result.parameters)
                Timber.d("ChatVM: auto-applied smart preset — tier=${result.tier} context=${result.parameters.contextSize} threads=${result.parameters.threads}")
            } catch (e: Exception) {
                Timber.w(e, "ChatVM: autoApplySmartPreset failed")
            }
        }
    }

    /**
     * Phase 70 (70-02): per-turn document attachment state. [block] is the
     * fused `DocumentPrompt` envelope (turn text + `read_text_file` re-feed);
     * [text] the sanitized bounded body (Fuentes preview sheet);
     * [truncatedAt] the cap N when over-cap (chip marker + send notice).
     * The chip renders only for [AttachStatus.READY]; other statuses keep
     * the text sendable with their contracted notices.
     */
    data class AttachedDocument(
        val uri: Uri,
        val filename: String,
        val sizeBytes: Long,
        val block: String,
        val text: String,
        val truncatedAt: Int?,
        val status: AttachStatus,
    )

    /** Phase 70 (70-02): READY grounds; the rest send text-only + notice. */
    enum class AttachStatus { READY, UNSUPPORTED, FAILED }

    /**
     * Phase 70 (70-02): attach a picked document (SAF `OpenDocument`, text
     * MIME filter at the call site — system picker only, per-file
     * read-only grant, no storage permission, T-70-05). A new pick
     * replaces the previous attachment (one document per turn).
     * Resolver I/O runs on Dispatchers.IO — never the UI thread (T-70-02);
     * the read is hard-capped at cap + 1 bytes (the +1 detects truncation
     * without over-reading) and decoded UTF-8 with malformed-input REPLACE.
     *
     * TOOL-03 record: no unit-converter code ships — 70-RESEARCH.md Q2
     * returned the FIT verdict (readTextFile fit with in-repo precedents
     * for the picker, bounded read, fusion, and fallback), so per the
     * CONTEXT.md trust-boundary rule the converter stays UNBUILT.
     */
    fun attachDocument(uri: Uri) {
        // Phase 70 fix (WR-04): rapid re-picks race — each pick takes a
        // sequence number and only the latest pick's read wins; a stale
        // finisher is dropped (notices included) so the last PICK wins,
        // not the last finisher.
        val mySeq = attachSeq.incrementAndGet()
        viewModelScope.launch(coroutineExceptionHandler) {
            val outcome = withContext(Dispatchers.IO) { readAttachedDocument(uri) }
            if (mySeq != attachSeq.get()) return@launch
            if (outcome.status == AttachStatus.UNSUPPORTED) {
                _events.tryEmit(
                    ChatEvent.Snackbar(
                        context.getString(R.string.doc_reader_unsupported, outcome.filename),
                    ),
                )
            } else if (outcome.status == AttachStatus.FAILED) {
                // Phase 70 fix (WR-01): a doc-only FAILED send can never
                // reach the send-time notice (blank-text early-return), so
                // notify at pick time like UNSUPPORTED; the send-time
                // notice stays as a backstop.
                _events.tryEmit(
                    ChatEvent.Snackbar(
                        context.getString(R.string.doc_reader_failed, outcome.filename),
                    ),
                )
            }
            _attachedDocument.value = outcome
        }
    }

    /** Phase 70 (70-02): remove-X — single tap, no dialog (non-destructive, per-turn only). */
    fun clearDocument() {
        attachSeq.incrementAndGet()
        _attachedDocument.value = null
    }

    /**
     * Phase 70 (70-02): SAF bounded read (IO-context only). Total — never
     * throws: metadata failure degrades to FAILED, a rejected mime to
     * UNSUPPORTED (T-70-06: the filename is display-only, never a path,
     * never used to open anything; the gate runs before any read).
     */
    private fun readAttachedDocument(uri: Uri): AttachedDocument {
        var filename = "document.txt"
        var sizeBytes = -1L
        var mime: String? = null
        try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIdx != -1) {
                        cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { filename = it }
                    }
                    if (sizeIdx != -1 && !cursor.isNull(sizeIdx)) sizeBytes = cursor.getLong(sizeIdx)
                }
            }
            mime = context.contentResolver.getType(uri)
        } catch (e: Exception) {
            Timber.w(e, "Chat: document metadata query failed")
        }
        // Phase 70 fix (CR-01): DISPLAY_NAME is attacker-influenced — clean
        // it before it enters model context (block header), Fuentes rows,
        // or the chip/notices (all read `filename` downstream).
        filename = DocumentPrompt.sanitizeFilename(filename)
        if (!DocumentReader.gate(mime, filename)) {
            return AttachedDocument(uri, filename, sizeBytes, "", "", null, AttachStatus.UNSUPPORTED)
        }
        return try {
            val cap = DocumentReader.capFor(_connection.value.generationParameters.contextSize)
            // Phase 70 fix (CR-02): read cap + 1 CHARS (not bytes) so the
            // truncation signal matches DocumentReader.bound()'s char unit —
            // a byte probe silently drops multi-byte UTF-8 without the
            // marker. The +1 slot detects over-cap without over-reading.
            val buf = CharArray(cap + 1)
            var total = 0
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                while (total < cap + 1) {
                    val n = reader.read(buf, total, cap + 1 - total)
                    if (n == -1) break
                    total += n
                }
            } ?: return AttachedDocument(uri, filename, sizeBytes, "", "", null, AttachStatus.FAILED)
            if (sizeBytes < 0) sizeBytes = total.toLong()
            val decoded = String(buf, 0, total)
            if (decoded.isBlank()) {
                return AttachedDocument(uri, filename, sizeBytes, "", "", null, AttachStatus.FAILED)
            }
            val (bounded, truncatedAt) = DocumentReader.bound(decoded, cap)
            val sanitized = DocumentPrompt.sanitize(bounded)
            // Phase 70 fix (WR-05): a sanitizer that strips everything
            // degrades like an unreadable file — a header/footer-only block
            // with no content must not attach as READY.
            if (sanitized.isBlank()) {
                return AttachedDocument(uri, filename, sizeBytes, "", "", null, AttachStatus.FAILED)
            }
            AttachedDocument(
                uri = uri,
                filename = filename,
                sizeBytes = sizeBytes,
                block = DocumentPrompt.buildBlock(filename, sanitized, truncatedAt),
                text = sanitized,
                truncatedAt = truncatedAt,
                status = AttachStatus.READY,
            )
        } catch (e: Exception) {
            Timber.w(e, "Chat: document read failed")
            AttachedDocument(uri, filename, sizeBytes, "", "", null, AttachStatus.FAILED)
        }
    }

    private val supportedImageTypes = setOf(
        "image/png", "image/jpeg", "image/jpg", "image/webp", "image/heic", "image/heif",
    )

    private fun uriToBase64(uri: Uri): String? {
        return try {
            val mime = context.contentResolver.getType(uri)?.lowercase() ?: "image/png"
            if (mime !in supportedImageTypes) {
                Timber.w("ChatVM: unsupported image type $mime — only PNG and JPEG are supported")
                return null
            }
            // Downscale to ≤1024 px JPEG (see ImageDownscaler): bounded heap,
            // Room rows under the cursor window, faster vision prefill.
            val bytes = com.warped.util.ImageDownscaler.downscaleToJpeg(context.contentResolver, uri)
                ?: return null
            val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            "data:image/jpeg;base64,$base64"
        } catch (e: OutOfMemoryError) {
            Timber.w(e, "ChatVM: image too large to attach")
            null
        } catch (_: Exception) {
            null
        }
    }

    override fun onCleared() {
        super.onCleared()
        // SpeechReader is @Singleton shared across destinations — stop playback
        // without shutting down the process-wide TTS engine.
        speechReader?.stop()
        dictationManager?.destroy()
        dictationManager = null
        transcriptManager?.destroy()
        transcriptManager = null
        voiceSessionJob?.cancel()
        voiceSessionJob = null
        voiceRecorder?.destroy()
        voiceRecorder = null
        draftPollJob?.cancel()
        draftPollJob = null
        historyPollJob?.cancel()
        historyPollJob = null
        voicePlayer?.destroy()
        voicePlayer = null
    }
}

/**
 * Pick the model to auto-select when nothing is selected (fresh
 * download/import leaves the chat input disabled with NoModelSelected).
 * Returns the newest model by import time, or null when a selection exists
 * or the list is empty. Pure — unit-tested without a ViewModel.
 */
internal fun pickAutoSelectModel(models: List<LocalModel>, selectedId: String?): String? {
    if (selectedId != null || models.isEmpty()) return null
    return models.maxByOrNull { it.importedAt }?.filePath
}

/**
 * Phase 70 (70-02): chip size readout — whole KB under 1 MB, one-decimal
 * MB at/above (UI-SPEC prescriptive). US locale keeps the decimal point
 * deterministic across EN/ES locales. Bytes come from the pre-read size
 * check (the VM falls back to the actual read count when unknown).
 */
internal fun formatDocumentSize(sizeBytes: Long): String {
    val bytes = sizeBytes.coerceAtLeast(0)
    return if (bytes < 1024 * 1024) {
        "${bytes / 1024} KB"
    } else {
        String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
