package com.warped.ui.chat

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.RepeatMode
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.warped.R
import com.warped.data.local.inference.BackendType
import com.warped.domain.model.ConnectionStatus
import com.warped.domain.model.ProviderType
import com.warped.domain.model.Role
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import timber.log.Timber
import com.warped.ui.chat.components.ChatInputBar
import com.warped.ui.chat.components.MessageBubble
import com.warped.ui.chat.components.ModelSelectorSheet
import com.warped.ui.chat.voice.GateState
import com.warped.ui.components.WarpedAlertDialog
import com.warped.ui.theme.WarpedTheme

/**
 * Phase 67 (VMSG-01 full): post-grant intent distinguishing which input
 * mode requested RECORD_AUDIO, so the shared permission launcher routes
 * the grant result back to the right starter.
 */
private enum class PendingVoiceRequest {
    DICTATION,
    VOICE,
    LIVE_VOICE,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel = hiltViewModel(),
    onOpenDrawer: () -> Unit = {},
    onNavigateToSelector: () -> Unit = {},
    onNavigateToCatalog: () -> Unit = {},
    onNavigateToEndpoints: () -> Unit = {},
    onNavigateToHelp: () -> Unit = {},
    onOpenImagine: () -> Unit = {},
    conversationId: Long = 0L,
    newChat: Boolean = false,
    preserveSelection: Boolean = false,
) {
    // 48-01 (PERF-14): each region collects ONLY its sub-state flow — never
    // the monolith. Streaming tokens recompose the list; keystrokes recompose
    // only the input bar.
    val systemPrompt by viewModel.systemPrompt.collectAsStateWithLifecycle()
    var showSystemPromptDialog by remember { mutableStateOf(false) }
    var showParamsDialog by remember { mutableStateOf(false) }
    var showChatOptionsSheet by remember { mutableStateOf(false) }
    var showImageDownloadSheet by remember { mutableStateOf(false) }
    var pendingImageActionTemplates by remember { mutableStateOf(false) }
    var showInChatSearch by remember { mutableStateOf(false) }
    var inChatQuery by remember { mutableStateOf("") }
    var inChatMatchCursor by remember { mutableIntStateOf(0) }
    BackHandler(enabled = showInChatSearch) {
        showInChatSearch = false
        inChatQuery = ""
    }
    val thermalLevel by viewModel.thermalLevel.collectAsStateWithLifecycle()
    var reportingMessage by remember { mutableStateOf<com.warped.domain.model.ChatMessage?>(null) }
    val savedPersonas by viewModel.savedPersonas.collectAsStateWithLifecycle()
    val speakingMessageId by viewModel.speakingMessageId.collectAsStateWithLifecycle()
    val transcript by viewModel.transcriptState.collectAsStateWithLifecycle()
    val input by viewModel.inputState.collectAsStateWithLifecycle()
    val connection by viewModel.connectionState.collectAsStateWithLifecycle()
    // Phase 65 (VOICE-02 UI): dictation affordance state. Cached flows from
    // the ViewModel (platform probe ran once at init off the main thread) —
    // reading them here adds no composition-hot-path work.
    val speechAvailable by viewModel.speechAvailable.collectAsStateWithLifecycle()
    val isListening by viewModel.isListening.collectAsStateWithLifecycle()
    // Phase 67 (VMSG-01 tracer): voice-message recording state. The
    // permission gate is a temporary bypass — RECORD_AUDIO is assumed
    // granted for the tracer path (check before start, no-op otherwise,
    // no crash); the full rationale/Snackbar flow lands in Plan 02.
    val isVoiceRecording by viewModel.isVoiceRecording.collectAsStateWithLifecycle()
    // Phase 69 Plan 01 (VMSG-04/08): the VM voiceSendGate flow is the
    // single gate source — the button, hint, and send-block all read it
    // and flip live on model switch (no screen-local capability read).
    val voiceGate by viewModel.voiceSendGate.collectAsStateWithLifecycle()
    // Phase 69 Plan 03 (VMSG-03): one-shot coachmark state for the
    // voice-send button (VM persists dismissal — never re-shows).
    val showVoiceCoachmark by viewModel.showVoiceCoachmark.collectAsStateWithLifecycle()
    val hasVoiceClip by viewModel.hasVoiceClip.collectAsStateWithLifecycle()
    // Phase 70 (70-02): per-turn document attachment → chip params below.
    // Only READY attachments surface (chip); other statuses keep the text
    // sendable with their contracted Snackbar notices (VM-owned).
    val attachedDoc by viewModel.attachedDocument.collectAsStateWithLifecycle()
    val readyDoc = attachedDoc?.takeIf { it.status == ChatViewModel.AttachStatus.READY }
    // Phase 67 (VMSG-01 full): recording-row state (timer + amplitude).
    val voiceElapsedSec by viewModel.voiceElapsedSec.collectAsStateWithLifecycle()
    val voiceAmplitude by viewModel.voiceAmplitude.collectAsStateWithLifecycle()
    // Phase 68 (VMSG-02): draft preview state (clip duration + playback).
    val isDraftPlaying by viewModel.isDraftPlaying.collectAsStateWithLifecycle()
    val draftPositionMs by viewModel.draftPositionMs.collectAsStateWithLifecycle()
    val draftDurationMs by viewModel.draftDurationMs.collectAsStateWithLifecycle()
    // Phase 68 Plan 03 (VMSG-06): history playback state for voice bubbles.
    val playingMessageId by viewModel.playingMessageId.collectAsStateWithLifecycle()
    val isHistoryPlaying by viewModel.isHistoryPlaying.collectAsStateWithLifecycle()
    val historyPositionMs by viewModel.historyPositionMs.collectAsStateWithLifecycle()
    val pendingToolConfirmation by viewModel.pendingToolConfirmation.collectAsStateWithLifecycle()
    DisposableEffect(viewModel) {
        viewModel.setToolConfirmationUiAttached(true)
        onDispose { viewModel.setToolConfirmationUiAttached(false) }
    }
    // 48-01 (PERF-15): keyed LazyColumn state. isAtBottom follows 48-UI-SPEC
    // §3 ("last item visible and within 48dp of the end").
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val bottomThresholdPx = remember(density) { with(density) { 48.dp.roundToPx() } }
    val isAtBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            if (info.totalItemsCount == 0) return@derivedStateOf true
            val lastVisible = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf false
            lastVisible.index == info.totalItemsCount - 1 &&
                (lastVisible.offset + lastVisible.size - info.viewportEndOffset) <= bottomThresholdPx
        }
    }
    // Latch for the Jump-to-latest pill: sets when content arrives while
    // scrolled up; clears on reaching bottom, pill tap, or send.
    var hasNewContentBelow by remember { mutableStateOf(false) }
    // One-shot: send / conversation-open land at the bottom regardless of
    // the current viewport.
    var snapToBottomOnNextContent by remember { mutableStateOf(false) }
    var attachedImages by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var inputBarHeightPx by remember { mutableIntStateOf(0) }
    var audioBytes by remember { mutableStateOf<ByteArray?>(null) }
    // 2026-10-04 leftover snapshots: what the composer held when the
    // screen last left a chat. Lets the arrival effect below tell a
    // genuine switch (previous chat's leftover → clear/apply stash)
    // from a fresh-row transition (null → created id, same session —
    // freshly typed/attached content must never be wiped).
    var lastLeftText by remember { mutableStateOf<String?>(null) }
    var lastLeftImages by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var lastLeftAudio by remember { mutableStateOf<ByteArray?>(null) }
    var hasLeftChat by remember { mutableStateOf(false) }
    var isRecording by remember { mutableStateOf(false) }
    var showModelPicker by remember { mutableStateOf(false) }
    // Phase 65 (VOICE-02): first-tap rationale visibility. Shown only when
    // RECORD_AUDIO is ungranted; confirm fires the system request.
    var showVoiceRationale by remember { mutableStateOf(false) }
    // Phase 67 (VMSG-01 full): post-grant intent distinguishing dictation
    // vs voice-send taps, routed through the EXISTING micPermissionLauncher
    // (no second launcher). Set before showing the rationale or firing
    // the request; consumed and cleared on the grant/denial result.
    // WR-04: persisted as the enum name via rememberSaveable (the enum
    // itself is not Parcelable) so rotation across the permission grant
    // no longer drops the intent into a silent no-op.
    var pendingVoiceRequestName by rememberSaveable { mutableStateOf<String?>(null) }
    // IN-02: first-tap rationale per UI-SPEC section 4. The dialog shows
    // once; later ungranted taps request the permission directly.
    // rememberSaveable so rotation does not re-trigger it (process death
    // re-shows once — the safe direction).
    var voiceRationaleSeen by rememberSaveable { mutableStateOf(false) }
    // API-03: system back dismisses the model picker through the same
    // onDismiss path as tap-outside/scrim — gesture and button identical.
    // (The sheet itself also self-dismisses; this is the explicit contract.)
    BackHandler(enabled = showModelPicker) { showModelPicker = false }

    LaunchedEffect(conversationId) {
        if (conversationId > 0) {
            snapToBottomOnNextContent = true
            viewModel.selectConversation(conversationId)
        }
    }
    // Per-conversation composer drafts: leaving a chat stashes the unsent
    // composer (text, images, send-bytes, document, settled voice draft)
    // under it; arriving restores the target's stash (or clears to fresh).
    // The dispose closure holds the leaving chat's values — never the
    // arriving chat's — so nothing is lost or leaked across chats.
    val latestInputText by rememberUpdatedState(input.inputText)
    val latestAttachedImages by rememberUpdatedState(attachedImages)
    val latestAudioBytes by rememberUpdatedState(audioBytes)
    val latestTranscriptConvId by rememberUpdatedState(transcript.conversationId)
    DisposableEffect(conversationId) {
        onDispose {
            lastLeftText = latestInputText
            lastLeftImages = latestAttachedImages
            lastLeftAudio = latestAudioBytes
            hasLeftChat = true
            viewModel.stashComposerDraft(
                latestTranscriptConvId,
                latestInputText,
                latestAttachedImages,
                latestAudioBytes,
            )
        }
    }
    // Share-in (share sheet / text selection) → draft of the visible chat.
    // Applied at once, consumed only if this screen survives 1.5 s: a cold
    // start passes through transient chat destinations that are replaced
    // right away (the restored conversation then re-applies it).
    LaunchedEffect(viewModel) {
        viewModel.sharedText.collect { text ->
            if (text != null) {
                viewModel.applySharedText(text)
                kotlinx.coroutines.delay(1_500)
                viewModel.consumeSharedText(text)
            }
        }
    }
    LaunchedEffect(transcript.conversationId) {
        val draft = viewModel.popComposerDraft(transcript.conversationId)
        // Fresh-row transition (null → newly created id, same composer
        // session): the user may have typed/attached already — never
        // wipe it when there is no stash to apply. Genuine switches
        // always arrive carrying the leftover snapshotted above, which
        // we clear/apply below.
        val isLeftover = hasLeftChat &&
            input.inputText == (lastLeftText ?: "") &&
            attachedImages == lastLeftImages &&
            // Same array instance = untouched (referential on purpose).
            audioBytes === lastLeftAudio
        if (draft == null && !isLeftover) {
            return@LaunchedEffect
        }
        attachedImages = draft?.images.orEmpty()
        audioBytes = draft?.audioBytes
        viewModel.restoreComposerDraft(draft)
    }
    LaunchedEffect(Unit) {
        if (conversationId == 0L) {
            snapToBottomOnNextContent = true
            if (newChat) {
                viewModel.newConversation(preserveSelection = true)
                viewModel.ensureDefaultModelSelected()
            } else {
                viewModel.loadLastConversation()
            }
        }
    }
    // Auto-select the first available local/remote model on empty chat so
    // the user is never blocked by an empty "Select a model" gate.
    LaunchedEffect(connection.localModels, connection.endpoints, transcript.conversationId, transcript.messages.size) {
        if (transcript.messages.isEmpty()) {
            viewModel.ensureDefaultModelSelected()
        }
    }
    // Phase 68: screen Context hoisted for the lifecycle observer (the
    // ON_RESUME branch and permission flows below need it).
    val context = LocalContext.current
    DisposableEffect(Unit) {
        onDispose {
            // Skip teardown on configuration changes (rotation) so active
            // dictation/playback survive; never unload local models here
            // (EngineManager owns idle/trim-memory unloading).
            val isConfigChange = (context as? android.app.Activity)?.isChangingConfigurations == true
            if (!isConfigChange) {
                viewModel.endLiveVoice()
                viewModel.stopPlayback()
            }
        }
    }
    // Phase 54 (RETRY-01): resume-only connectivity refresh flips the
    // Reintentar visibility gate — never triggers a fetch by itself
    // (no-auto-retry lock).
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshConnectivity()
                // WR-04: re-probe recognizer availability on resume (cheap,
                // off the main thread) so a late-installed recognizer shows
                // the mic without a process restart.
                viewModel.refreshSpeechAvailability()
            }
            // Phase 67 (VMSG-01 full): backgrounding auto-stops recording
            // and keeps the clip (no foreground service). Silent stop —
            // the 60 s cap toast belongs to the ticker path only (CR-01).
            // Rotation is a config change, not a pause, so VM-owned state
            // survives it.
            if (event == Lifecycle.Event.ON_PAUSE) {
                val isConfigChange = (context as? android.app.Activity)?.isChangingConfigurations == true
                if (!isConfigChange) {
                    viewModel.pauseLiveVoiceIfActive()
                }
                viewModel.autoStopVoiceRecording(announceCap = false)
                viewModel.pauseVoiceDraft()
                viewModel.pauseHistoryVoice()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Memory warning dialog (app-styled card + warning icon).
    if (connection.memoryWarningModel != null) {
        val model = connection.memoryWarningModel!!
        val context = androidx.compose.ui.platform.LocalContext.current
        // Snapshot once per dialog (binder call) — not on every recomposition.
        val info = androidx.compose.runtime.remember(model) {
            com.warped.data.local.inference.MemoryChecker(context).getMemoryInfo()
        }
        WarpedAlertDialog(
            onDismissRequest = { viewModel.dismissMemoryWarning() },
            icon = {
                Icon(
                    Icons.Filled.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(32.dp),
                )
            },
            title = { Text(stringResource(R.string.memory_warning_title)) },
            text = {
                Text(stringResource(R.string.memory_warning_message,
                    model.sizeBytes / (1024 * 1024),
                    info.availableBytes / (1024 * 1024)))
            },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmLoadMemoryWarning() }) {
                    Text(stringResource(R.string.continue_text))
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissMemoryWarning() }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    // Phase 66 (RATE-01): Activity handle for the ambient Play review
    // flow. The ViewModel keeps only this provider (never the Activity);
    // cleared when the screen leaves so nothing leaks.
    DisposableEffect(context) {
        viewModel.setReviewActivityProvider { context as? Activity }
        onDispose { viewModel.setReviewActivityProvider(null) }
    }

    // Phase 53 (TOGGLE-01/SRC-02): one-shot ViewModel events (toggle
    // feedback, persist-failure notice) rendered as non-blocking Snackbars.
    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is ChatEvent.Snackbar ->
                    snackbarHostState.showSnackbar(event.message, duration = SnackbarDuration.Short)
                // Phase 65 (VOICE-02): permanent-denial escape. Long duration
                // for reading time + action tap; the Settings action
                // deep-links to this app's OS details page only (fixed
                // ACTION_APPLICATION_DETAILS_SETTINGS + package URI, no
                // extras, no user-controlled destination — T-65-05).
                is ChatEvent.SnackbarWithAction ->
                    when (event.action) {
                        SnackbarAction.OPEN_APP_SETTINGS -> {
                            val result = snackbarHostState.showSnackbar(
                                message = event.message,
                                actionLabel = event.actionLabel,
                                duration = SnackbarDuration.Long,
                            )
                            if (result == SnackbarResult.ActionPerformed) {
                                context.startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                        data = Uri.fromParts("package", context.packageName, null)
                                    }
                                )
                            }
                        }
                    }
            }
        }
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val allowedMimes = setOf("image/png", "image/jpeg", "image/jpg", "image/webp", "image/heic", "image/heif")
        val supported = mutableListOf<Uri>()
        val rejected = mutableListOf<String>()
        for (uri in uris) {
            val mime = context.contentResolver.getType(uri)?.lowercase() ?: ""
            if (mime in allowedMimes) {
                supported.add(uri)
            } else {
                rejected.add(mime.ifBlank { "unknown" })
            }
        }
        if (supported.isNotEmpty()) {
            attachedImages = (attachedImages + supported).distinct()
        }
        if (rejected.isNotEmpty()) {
            val names = rejected.joinToString(", ") { it.substringAfterLast("/") }
            scope.launch {
                snackbarHostState.showSnackbar(
                    "Unsupported format: $names — PNG, JPEG, WebP, and HEIC are supported",
                    duration = SnackbarDuration.Short
                )
            }
        }
    }

    // Phase 70 (70-02): document picker (SAF OpenDocument, text-MIME
    // filter — system picker only, per-file read-only grant, no storage
    // permission). A null result (dismissed picker) is a no-op; a new pick
    // replaces the previous attachment in the VM (one document per turn).
    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.attachDocument(it) }
    }

    // Phase 65 (VOICE-02): RECORD_AUDIO runtime request. Follows the
    // imagePickerLauncher shape above with ActivityResultContracts
    // .RequestPermission. Phase 67 routes BOTH dictation and voice-send
    // intents through this launcher via pendingVoiceRequestName: granted
    // starts the requested mode; denial applies the per-mode policy
    // (dictation keeps the Phase 65 silent-transient + Settings-escape
    // permanent; voice-send emits the voice-denied Snackbar / escape).
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val request = pendingVoiceRequestName?.let { PendingVoiceRequest.valueOf(it) }
        pendingVoiceRequestName = null
        if (granted) {
            when (request) {
                PendingVoiceRequest.DICTATION -> viewModel.startDictation()
                PendingVoiceRequest.VOICE -> viewModel.startVoiceRecording()
                PendingVoiceRequest.LIVE_VOICE -> if (!viewModel.handsFree.value) viewModel.toggleHandsFree()
                null -> Unit
            }
        } else {
            // IN-01: a non-Activity context (previews, wrapped test
            // contexts) used to misclassify silently. Log the fallback so
            // the transient assumption is observable; production always
            // composes under MainActivity.
            val activity = context as? Activity
            val permanent = if (activity != null) {
                !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
            } else {
                Timber.w("Voice: non-Activity context, assuming transient denial")
                false
            }
            when (request) {
                PendingVoiceRequest.VOICE -> {
                    // Phase 67: denial never starts recording and never
                    // crashes — transient gets the plain Snackbar, permanent
                    // reuses the Settings-escape channel with voice copy.
                    if (permanent) viewModel.emitVoiceDenied()
                    else viewModel.emitVoiceDeniedTransient()
                }
                else -> {
                    if (permanent) viewModel.emitMicDenied()
                }
            }
        }
    }

    // Phase 65 (VOICE-01): mic tap gate. The permission check runs inside
    // the click lambda — never on the composition hot path, so the input
    // bar never janks. Granted toggles start/stop; first ungranted tap
    // opens the in-context rationale (IN-02), later ungranted taps request
    // directly (whose confirm fires the launcher above).
    val onMicClick = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            if (isListening) viewModel.stopDictation() else viewModel.startDictation()
        } else if (!voiceRationaleSeen) {
            pendingVoiceRequestName = PendingVoiceRequest.DICTATION.name
            showVoiceRationale = true
        } else {
            pendingVoiceRequestName = PendingVoiceRequest.DICTATION.name
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val handsFree by viewModel.handsFree.collectAsStateWithLifecycle()
    val liveVoicePaused by viewModel.liveVoicePaused.collectAsStateWithLifecycle()
    val liveVoiceRms by viewModel.liveVoiceRms.collectAsStateWithLifecycle()
    val livePartialText by viewModel.livePartialText.collectAsStateWithLifecycle()
    val liveSpeechRate by viewModel.liveSpeechRate.collectAsStateWithLifecycle()
    var liveVoiceMinimized by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(handsFree) {
        if (handsFree) liveVoiceMinimized = false
    }
    val imageMode by viewModel.images.mode.collectAsStateWithLifecycle()
    val imageQuality by viewModel.imageQuality.collectAsStateWithLifecycle()
    val imageAspectRatio by viewModel.imageAspectRatio.collectAsStateWithLifecycle()
    val voiceQuality by viewModel.voiceQuality.collectAsStateWithLifecycle()
    val musicQuality by viewModel.musicQuality.collectAsStateWithLifecycle()
    val wizardState by viewModel.images.wizard.state.collectAsStateWithLifecycle()
    var showTemplates by remember { mutableStateOf(false) }

    val creativeAudioMode by viewModel.creativeAudio.activeMode.collectAsStateWithLifecycle()
    val creativeAudioProgress by viewModel.creativeAudio.progress.collectAsStateWithLifecycle()
    val creativeAudioWizardState by viewModel.creativeAudio.wizard.state.collectAsStateWithLifecycle()
    val selectedVoiceStyle by viewModel.creativeAudio.selectedVoiceStyle.collectAsStateWithLifecycle()
    val selectedVoiceSpeed by viewModel.creativeAudio.selectedVoiceSpeed.collectAsStateWithLifecycle()
    val selectedMusicDuration by viewModel.creativeAudio.selectedMusicDurationSec.collectAsStateWithLifecycle()
    var showVoiceTemplates by remember { mutableStateOf(false) }
    var showMusicTemplates by remember { mutableStateOf(false) }

    // "Create an image": templates when the model is ready, else inline download sheet right in chat.
    val onCreateImage = {
        if (viewModel.images.modelInstalled()) {
            showTemplates = true
        } else {
            pendingImageActionTemplates = true
            showImageDownloadSheet = true
        }
    }
    val onToggleImageMode = {
        if (imageMode) {
            viewModel.images.toggleMode()
        } else if (viewModel.images.modelInstalled()) {
            viewModel.creativeAudio.clearMode()
            viewModel.images.toggleMode()
        } else {
            pendingImageActionTemplates = false
            showImageDownloadSheet = true
        }
        Unit
    }
    val onToggleVoiceMode = {
        if (creativeAudioMode == com.warped.ui.chat.creative.CreativeAudioKind.VOICE) {
            viewModel.creativeAudio.clearMode()
        } else if (viewModel.creativeAudio.isVoiceModelInstalled()) {
            if (imageMode) viewModel.images.toggleMode()
            viewModel.creativeAudio.toggleMode(com.warped.ui.chat.creative.CreativeAudioKind.VOICE)
        } else {
            onNavigateToSelector()
        }
        Unit
    }
    val onOpenVoiceTemplates = {
        if (viewModel.creativeAudio.isVoiceModelInstalled()) {
            showVoiceTemplates = true
        } else {
            onNavigateToSelector()
        }
        Unit
    }
    val onToggleMusicMode = {
        if (creativeAudioMode == com.warped.ui.chat.creative.CreativeAudioKind.MUSIC) {
            viewModel.creativeAudio.clearMode()
        } else if (viewModel.creativeAudio.isMusicModelInstalled()) {
            if (imageMode) viewModel.images.toggleMode()
            viewModel.creativeAudio.toggleMode(com.warped.ui.chat.creative.CreativeAudioKind.MUSIC)
        } else {
            onNavigateToSelector()
        }
        Unit
    }
    val onOpenMusicTemplates = {
        if (viewModel.creativeAudio.isMusicModelInstalled()) {
            showMusicTemplates = true
        } else {
            onNavigateToSelector()
        }
        Unit
    }
    // Photo templates: pick or shoot a photo, then restyle it in this chat.
    var pendingPhotoTemplate by remember { mutableStateOf<com.warped.data.local.imagegen.ImageTemplate?>(null) }
    val photoContext = LocalContext.current
    val photoScope = rememberCoroutineScope()
    val photoErrorText = stringResource(R.string.templates_photo_error)
    val onPhotoChosen: (android.net.Uri?) -> Unit = { uri ->
        val template = pendingPhotoTemplate
        pendingPhotoTemplate = null
        if (uri != null && template != null) {
            photoScope.launch {
                val bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.warped.ui.chat.imagegen.PhotoDecoder.decode(photoContext, uri, maxEdge = 1024)
                }
                if (bitmap != null) viewModel.images.startPhotoTemplate(template, bitmap)
                else android.widget.Toast.makeText(photoContext, photoErrorText, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    val pickPhoto = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri -> onPhotoChosen(uri) }
    var cameraUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val takePhoto = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.TakePicture()
    ) { ok -> onPhotoChosen(if (ok) cameraUri else null) }
    if (showTemplates) {
        com.warped.ui.chat.imagegen.ImageTemplatesSheet(
            quality = imageQuality,
            onQualityChange = { viewModel.setImageQuality(it) },
            aspectRatio = imageAspectRatio,
            onAspectRatioChange = { viewModel.setImageAspectRatio(it) },
            onPickPhoto = { t, fromCamera ->
                showTemplates = false
                pendingPhotoTemplate = t
                if (fromCamera) {
                    val uri = com.warped.ui.chat.imagegen.PhotoDecoder.newCameraUri(photoContext)
                    cameraUri = uri
                    takePhoto.launch(uri)
                } else {
                    pickPhoto.launch(
                        androidx.activity.result.PickVisualMediaRequest(
                            androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                        )
                    )
                }
            },
            onDismiss = { showTemplates = false },
            onFreePrompt = {
                showTemplates = false
                if (!imageMode) viewModel.images.toggleMode()
            },
            onTryTemplate = { t ->
                showTemplates = false
                viewModel.images.wizard.start(t)
            },
        )
    }
    if (showVoiceTemplates) {
        com.warped.ui.chat.creative.VoiceTemplatesSheet(
            selectedStyleId = selectedVoiceStyle,
            selectedSpeed = selectedVoiceSpeed,
            voiceQuality = voiceQuality,
            onStyleChange = { viewModel.creativeAudio.setVoiceStyle(it) },
            onSpeedChange = { viewModel.creativeAudio.setVoiceSpeed(it) },
            onQualityChange = { viewModel.setVoiceQuality(it) },
            onDismiss = { showVoiceTemplates = false },
            onFreeScript = {
                showVoiceTemplates = false
                if (imageMode) viewModel.images.toggleMode()
                if (creativeAudioMode != com.warped.ui.chat.creative.CreativeAudioKind.VOICE) {
                    viewModel.creativeAudio.toggleMode(com.warped.ui.chat.creative.CreativeAudioKind.VOICE)
                }
            },
            onTryTemplate = { t ->
                showVoiceTemplates = false
                viewModel.creativeAudio.wizard.startVoice(t)
            },
            onManageModels = {
                showVoiceTemplates = false
                onNavigateToSelector()
            },
        )
    }
    if (showMusicTemplates) {
        com.warped.ui.chat.creative.MusicTemplatesSheet(
            durationSec = selectedMusicDuration,
            musicQuality = musicQuality,
            onDurationChange = { viewModel.creativeAudio.setMusicDurationSec(it) },
            onQualityChange = { viewModel.setMusicQuality(it) },
            onDismiss = { showMusicTemplates = false },
            onFreePrompt = {
                showMusicTemplates = false
                if (imageMode) viewModel.images.toggleMode()
                if (creativeAudioMode != com.warped.ui.chat.creative.CreativeAudioKind.MUSIC) {
                    viewModel.creativeAudio.toggleMode(com.warped.ui.chat.creative.CreativeAudioKind.MUSIC)
                }
            },
            onTryTemplate = { t ->
                showMusicTemplates = false
                viewModel.creativeAudio.wizard.startMusic(t)
            },
            onManageModels = {
                showMusicTemplates = false
                onNavigateToSelector()
            },
        )
    }
    val onHandsFreeClick = {
        if (handsFree || ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            if (handsFree && liveVoiceMinimized) {
                liveVoiceMinimized = false
            } else {
                viewModel.toggleHandsFree()
            }
        } else {
            pendingVoiceRequestName = PendingVoiceRequest.LIVE_VOICE.name
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Phase 69 Plan 01 (VMSG-04/08): gate-driven voice explainer. Gated
    // taps never dead-end: text-only links to the model catalog, remote
    // links to the Help voice section (Plan 03 wiring below).
    // Lint-safe: strings resolved via stringResource in composition —
    // context.getString() inside the launched coroutine trips
    // LocalContextGetResourceValueCall.
    val gateAudioMsg = stringResource(R.string.voice_msg_gate_audio)
    val gateViewModelsMsg = stringResource(R.string.voice_msg_view_models)
    val gateRemoteMsg = stringResource(R.string.voice_msg_gate_remote)
    val gateLearnMoreMsg = stringResource(R.string.voice_msg_learn_more)
    val showVoiceGateExplainer: (GateState) -> Unit = { gate ->
        scope.launch {
            when (gate) {
                GateState.GatedTextOnly -> {
                    val result = snackbarHostState.showSnackbar(
                        message = gateAudioMsg,
                        actionLabel = gateViewModelsMsg,
                        duration = SnackbarDuration.Long,
                    )
                    if (result == SnackbarResult.ActionPerformed) onNavigateToCatalog()
                }
                GateState.GatedRemote -> {
                    val result = snackbarHostState.showSnackbar(
                        message = gateRemoteMsg,
                        actionLabel = gateLearnMoreMsg,
                        duration = SnackbarDuration.Long,
                    )
                    // Phase 69 Plan 03 (VMSG-03): the secondary explainer
                    // action lands on the Help voice section (all three
                    // chat entry points wire onNavigateToHelp in NavGraph).
                    if (result == SnackbarResult.ActionPerformed) onNavigateToHelp()
                }
                GateState.Allowed -> Unit
            }
        }
    }

    // Phase 67 (VMSG-01 full): voice-send tap gate. Order: the VM gate
    // first (explainer, never a dead button), then the permission flow
    // carrying the VOICE intent, then the toggle. isLoadingModel locks the
    // whole bar via inputLocked (existing gate — verified, not duplicated),
    // so the button is unreachable mid-load.
    val onVoiceClick = {
        val gate = voiceGate
        if (gate != GateState.Allowed) {
            showVoiceGateExplainer(gate)
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            if (isVoiceRecording) viewModel.stopVoiceRecording() else viewModel.startVoiceRecording()
        } else if (!voiceRationaleSeen) {
            pendingVoiceRequestName = PendingVoiceRequest.VOICE.name
            showVoiceRationale = true
        } else {
            pendingVoiceRequestName = PendingVoiceRequest.VOICE.name
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    // Phase 67 (VMSG-01 full): 60 s auto-stop toast. Collects the one-shot
    // voiceCapEvent flow (once per emission — never derived from
    // isVoiceRecording state, so recomposition cannot re-fire it).
    LaunchedEffect(Unit) {
        viewModel.voiceCapEvent.collect {
            Toast.makeText(context, R.string.voice_msg_cap_reached, Toast.LENGTH_SHORT).show()
        }
    }

    val selectedModelName = remember(
        connection.selectedLocalModelId,
        connection.selectedRemoteModelId,
        connection.selectedRemoteProvider,
        connection.localModels,
        connection.endpoints,
    ) {
        val effectiveModelId = connection.selectedLocalModelId ?: connection.selectedRemoteModelId
        val effectiveProvider = if (connection.selectedLocalModelId != null) ProviderType.LITE_RT_LM
            else connection.selectedRemoteProvider
        val local = connection.localModels.firstOrNull { it.filePath == effectiveModelId }
        val endpoint = connection.endpoints.firstOrNull {
            it.modelId == effectiveModelId && it.apiType == effectiveProvider
        }
        when {
            local != null -> local.name
            endpoint != null -> effectiveModelId?.substringAfterLast("/") ?: effectiveModelId
            else -> null
        }
    }

    // 48-01 (PERF-15): stick-to-bottom gating. The viewport moves on new
    // content ONLY when already at the bottom (scrollToItem pin — never the
    // per-token animateScrollTo defect); otherwise the hasNewContentBelow
    // latch sets and the pill takes over.
    val imageProgress by viewModel.images.view.collectAsStateWithLifecycle()
    val showStreamingBubble = transcript.streamingContent.isNotEmpty() || transcript.streamingReasoning.isNotEmpty() ||
        imageProgress != null
    // Unified turn status (quick-turn-status): the streaming gap (streaming
    // with no content or reasoning yet, and no tool/fetch row covering it)
    // renders in the bottomBar slot via TurnStatusRow — never as a trailing
    // in-list row. Precomputed here so the gap math stays in one place;
    // mutually exclusive with the streaming bubble, exactly one trailing
    // row at most, same pin/pill math.
    val isStreamingGap = transcript.isStreaming &&
        transcript.streamingContent.isEmpty() &&
        transcript.streamingReasoning.isEmpty() &&
        !input.isFetchingWeb &&
        // 56-02: the tool row already covers the gap during tool calls.
        input.toolCallActive == null &&
        // The image card already shows its own stage and progress.
        imageProgress == null
    val trailingCount = if (showStreamingBubble) 1 else 0
    val totalItems = transcript.messages.size + trailingCount
    LaunchedEffect(
        transcript.messages.size,
        transcript.streamingContent.length,
        transcript.streamingReasoning.length,
    ) {
        if (totalItems == 0) return@LaunchedEffect
        // User decision 2026-10-03: while generating, the list always
        // follows live (thinking and answer alike). At rest, the
        // at-bottom rule + pill apply as before.
        if (transcript.isStreaming || snapToBottomOnNextContent || isAtBottom) {
            snapToBottomOnNextContent = false
            hasNewContentBelow = false
            listState.pinLastItemEnd(totalItems - 1)
        } else {
            hasNewContentBelow = true
        }
    }
    LaunchedEffect(isAtBottom) {
        if (isAtBottom) hasNewContentBelow = false
    }
    // 48-UI-SPEC §2 visibility rule: non-empty list AND scrolled up AND new
    // content arrived since. Never on empty state, never at bottom.
    val isEmpty = transcript.messages.isEmpty()
        && transcript.streamingContent.isEmpty()
        && transcript.streamingReasoning.isEmpty()
    val showScrollButton = !isEmpty && !isAtBottom
    val clipboardManager = LocalClipboardManager.current
    val exportedCopiedMsg = stringResource(R.string.chat_exported_copied)

    Scaffold(
        modifier = Modifier.imePadding(),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState, modifier = Modifier.padding(bottom = with(density) { inputBarHeightPx.toDp() } + 16.dp)) },
        topBar = { /* CHAT-02: removed TopAppBar — model picker is now inline above messages */
            // Drawer remains reachable via swipe (ModalNavigationDrawer around the Scaffold)
            // and the parent NavHost provides the drawer gesture.
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {

            // CHAT-02/04/05: Inline model selector bar above messages
            // PERF-04: derivedStateOf wraps the traffic-light derivation so the inline
            // model selector doesn't re-derive it on every recomposition (e.g. when
            // a single streaming character arrives).
            // 48-01: derived over the two collected sub-states (combine-level,
            // low-frequency) — never the monolith.
            val trafficLight = remember(
                transcript.isStreaming,
                transcript.error,
                connection.selectedLocalModelId,
                connection.selectedRemoteModelId,
                connection.selectedRemoteProvider,
                connection.memoryWarningModel,
                connection.isLoadingModel,
                connection.connectionStatus,
                connection.isLocalModelLoaded,
            ) {
                trafficLightState(transcript, connection)
            }
            InlineModelSelectorBar(
                selectedModelName = selectedModelName,
                isLocal = connection.selectedLocalModelId != null,
                isLoading = connection.isLoadingModel,
                trafficLight = trafficLight,
                onClick = {
                    showModelPicker = true
                    viewModel.fetchAllEndpointModels()
                },
                onOpenDrawer = onOpenDrawer,
                showNewChat = !isEmpty,
                onNewChat = {
                    viewModel.newConversation(preserveSelection = true)
                    viewModel.ensureDefaultModelSelected()
                },
                hasActiveOptions = systemPrompt != null || (input.supportsThinking && input.enableThinking),
                onOpenOptions = { showChatOptionsSheet = true },
            )
            if (showChatOptionsSheet) {
                ChatOptionsSheet(
                    selectedModelName = selectedModelName,
                    systemPrompt = systemPrompt,
                    supportsThinking = input.supportsThinking,
                    thinkingEnabled = input.enableThinking,
                    hasMessages = !isEmpty,
                    hasSavedConversation = transcript.conversationId != null,
                    onDismiss = { showChatOptionsSheet = false },
                    onEditSystemPrompt = {
                        showChatOptionsSheet = false
                        showSystemPromptDialog = true
                    },
                    onToggleThinking = { viewModel.toggleThinking() },
                    onEditParameters = {
                        showChatOptionsSheet = false
                        showParamsDialog = true
                    },
                    onSearchInChat = {
                        showChatOptionsSheet = false
                        showInChatSearch = true
                    },
                    onCopyExport = {
                        val md = viewModel.exportConversationMarkdown()
                        if (md.isNotEmpty()) {
                            clipboardManager.setText(AnnotatedString(md))
                            Toast.makeText(context, exportedCopiedMsg, Toast.LENGTH_SHORT).show()
                        }
                        showChatOptionsSheet = false
                    },
                    onShareExport = {
                        val md = viewModel.exportConversationMarkdown()
                        if (md.isNotEmpty()) {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, md)
                            }
                            context.startActivity(Intent.createChooser(sendIntent, null))
                        }
                        showChatOptionsSheet = false
                    },
                    onDeleteConversation = {
                        showChatOptionsSheet = false
                        viewModel.deleteCurrentConversation()
                    },
                )
            }
            if (showImageDownloadSheet) {
                ImageModelDownloadSheet(
                    onDismiss = { showImageDownloadSheet = false },
                    onReady = {
                        showImageDownloadSheet = false
                        if (pendingImageActionTemplates) showTemplates = true
                        else if (!imageMode) viewModel.images.toggleMode()
                    },
                )
            }
            reportingMessage?.let { reported ->
                ReportContentDialog(
                    onDismiss = { reportingMessage = null },
                    onSubmit = { reason, comment ->
                        ContentReport.open(context, reason, comment, selectedModelName, reported.content)
                        reportingMessage = null
                    },
                )
            }
            if (showParamsDialog) {
                com.warped.ui.components.ModelParamsDialog(
                    title = stringResource(R.string.params_dialog_title_fmt, selectedModelName ?: ""),
                    initial = connection.generationParameters,
                    onDismiss = { showParamsDialog = false },
                    onSave = {
                        viewModel.saveActiveModelParameters(it)
                        showParamsDialog = false
                    },
                )
            }
            if (showSystemPromptDialog) {
                SystemPromptDialog(
                    initial = systemPrompt.orEmpty(),
                    savedPersonas = savedPersonas,
                    onSavePersona = { name, prompt -> viewModel.savePersona(name, prompt) },
                    onDeletePersona = { viewModel.deletePersona(it) },
                    onDismiss = { showSystemPromptDialog = false },
                    onSave = {
                        viewModel.setSystemPrompt(it)
                        showSystemPromptDialog = false
                    },
                )
            }

            if (showInChatSearch && !isEmpty) {
                val matchIndices = remember(inChatQuery, transcript.messages) {
                    val q = inChatQuery.trim()
                    if (q.isEmpty()) emptyList()
                    else transcript.messages.mapIndexedNotNull { idx, msg ->
                        if (msg.content.contains(q, ignoreCase = true)) idx else null
                    }
                }
                LaunchedEffect(matchIndices) {
                    inChatMatchCursor = if (matchIndices.isNotEmpty()) matchIndices.lastIndex else 0
                    matchIndices.lastOrNull()?.let { listState.animateScrollToItem(it) }
                }
                InChatSearchBar(
                    query = inChatQuery,
                    onQueryChange = { inChatQuery = it },
                    matchCount = matchIndices.size,
                    currentMatch = if (matchIndices.isEmpty()) 0 else inChatMatchCursor + 1,
                    onPrev = {
                        if (matchIndices.isNotEmpty()) {
                            inChatMatchCursor = if (inChatMatchCursor <= 0) matchIndices.lastIndex else inChatMatchCursor - 1
                            scope.launch { listState.animateScrollToItem(matchIndices[inChatMatchCursor]) }
                        }
                    },
                    onNext = {
                        if (matchIndices.isNotEmpty()) {
                            inChatMatchCursor = (inChatMatchCursor + 1) % matchIndices.size
                            scope.launch { listState.animateScrollToItem(matchIndices[inChatMatchCursor]) }
                        }
                    },
                    onClose = {
                        showInChatSearch = false
                        inChatQuery = ""
                    },
                )
            }

            Box(modifier = Modifier.weight(1f)) {
                if (isEmpty) {
                    val codeStarterPrompt = stringResource(R.string.starter_code_prompt)
                    val brainstormStarterPrompt = stringResource(R.string.starter_brainstorm_prompt)
                    val imeClosed = androidx.compose.foundation.layout.WindowInsets.ime.getBottom(
                        androidx.compose.ui.platform.LocalDensity.current
                    ) == 0
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Image(
                                painter = painterResource(id = com.warped.R.drawable.logo),
                                contentDescription = stringResource(R.string.cd_logo),
                                modifier = Modifier.size(72.dp)
                            )
                            Spacer(Modifier.height(16.dp))
                            Text(
                                text = stringResource(R.string.empty_greeting),
                                color = MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = when {
                                    selectedModelName != null && connection.selectedLocalModelId != null ->
                                        "$selectedModelName · ${stringResource(R.string.empty_subtitle_model)}"
                                    selectedModelName != null ->
                                        "$selectedModelName · ${stringResource(R.string.empty_subtitle_remote)}"
                                    else -> stringResource(R.string.empty_state_message)
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (input.inputText.isEmpty() && wizardState == null && imeClosed) {
                                Spacer(Modifier.height(28.dp))
                                val canVoiceStarter = speechAvailable &&
                                    (connection.selectedLocalModelId != null || connection.selectedRemoteModelId != null || viewModel.images.modelInstalled())
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        if (viewModel.images.supported) {
                                            StarterActionCard(
                                                icon = Icons.Outlined.Image,
                                                title = stringResource(R.string.starter_image_title),
                                                subtitle = stringResource(R.string.starter_image_sub),
                                                onClick = onCreateImage,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        if (canVoiceStarter) {
                                            StarterActionCard(
                                                icon = Icons.Filled.RecordVoiceOver,
                                                title = stringResource(R.string.starter_voice_title),
                                                subtitle = stringResource(R.string.starter_voice_sub),
                                                onClick = { if (!handsFree) onHandsFreeClick() },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        StarterActionCard(
                                            icon = Icons.Filled.Code,
                                            title = stringResource(R.string.starter_code_title),
                                            subtitle = stringResource(R.string.starter_code_sub),
                                            onClick = { viewModel.updateInput(codeStarterPrompt) },
                                            modifier = Modifier.weight(1f),
                                        )
                                        StarterActionCard(
                                            icon = Icons.Filled.Lightbulb,
                                            title = stringResource(R.string.starter_brainstorm_title),
                                            subtitle = stringResource(R.string.starter_brainstorm_sub),
                                            onClick = { viewModel.updateInput(brainstormStarterPrompt) },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Box(modifier = Modifier.fillMaxSize()) {
                        // 48-01 (PERF-15): keyed LazyColumn. Role.TOOL transcript rows
                        // are persisted ChatMessages with stable ids — keyed inline,
                        // zero extra work. Transient trailing rows use the constant
                        // ChatListKeys (never content hashes — T-48-01/T-48-02).
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 8.dp,
                                bottom = 8.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(transcript.messages, key = { it.id }, contentType = { it.role }) { message ->
                                // Phase 68 Plan 03: voice-bubble playback state.
                                // The file-exists check is remembered per
                                // message (VM helper, no streams) so composition
                                // never performs IO directly (T-68-08).
                                val voiceFileAvailable = remember(message.audioPath) {
                                    viewModel.hasVoiceFile(message.audioPath)
                                }
                                MessageBubble(
                                    message = message,
                                    codeTheme = connection.codeTheme,
                                    codeFontScale = connection.codeFontScale,
                                    isValidatedOnline = input.isValidatedOnline,
                                    isFetchingWeb = input.isFetchingWeb,
                                    isGenerating = input.isGenerating,
                                    onRetry = { viewModel.retryGrounding(it) },
                                    isVoicePlaying = playingMessageId == message.id && isHistoryPlaying,
                                    voicePositionMs = if (playingMessageId == message.id) historyPositionMs else 0,
                                    voiceFileMissing = message.audioPath != null && !voiceFileAvailable,
                                    onPlayVoice = { viewModel.toggleHistoryVoice(message) },
                                    onPauseVoice = { viewModel.pauseHistoryVoice() },
                                    onSeekVoice = { viewModel.seekHistoryVoice(it) },
                                    isSpeaking = speakingMessageId == message.id,
                                    onToggleSpeak = { viewModel.toggleReadAloud(message.id, message.content) },
                                    onRegenerate = if (!input.isGenerating && message.role == Role.ASSISTANT &&
                                        message.id == transcript.messages.lastOrNull()?.id
                                    ) {
                                        { viewModel.regenerateLastAnswer() }
                                    } else null,
                                    onEdit = if (!input.isGenerating && message.role == Role.USER) {
                                        { viewModel.editUserMessage(message.id) }
                                    } else null,
                                    onReport = if (message.role == Role.ASSISTANT) {
                                        { reportingMessage = message }
                                    } else null,
                                    onRemixImage = if (viewModel.images.supported && !input.isGenerating) {
                                        { uri ->
                                            if (viewModel.images.modelInstalled()) {
                                                attachedImages = listOf(uri)
                                                if (!imageMode) viewModel.images.toggleMode()
                                            } else {
                                                pendingImageActionTemplates = false
                                                showImageDownloadSheet = true
                                            }
                                        }
                                    } else null,
                                )
                            }
                            if (showStreamingBubble) {
                                item(key = ChatListKeys.STREAMING) {
                                    if (imageProgress != null) {
                                        ImageGenerationCard(
                                            progress = imageProgress!!,
                                            onStop = { viewModel.stopGeneration() },
                                        )
                                    } else if (creativeAudioProgress != null) {
                                        com.warped.ui.chat.creative.CreativeAudioProgressCard(
                                            progress = creativeAudioProgress!!,
                                            onCancel = { viewModel.stopGeneration() },
                                        )
                                    } else MessageBubble(
                                        message = com.warped.domain.model.ChatMessage(
                                            id = ChatListKeys.STREAMING,
                                            role = Role.ASSISTANT,
                                            content = transcript.streamingContent,
                                            reasoning = transcript.streamingReasoning.ifEmpty { null },
                                            createdAt = java.time.Instant.EPOCH,
                                        ),
                                        isStreaming = true,
                                        codeTheme = connection.codeTheme,
                                        codeFontScale = connection.codeFontScale
                                    )
                                }
                            }
                        }
                        // Top fade gradient overlay
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(24.dp)
                                .align(Alignment.TopCenter)
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            MaterialTheme.colorScheme.background,
                                            Color.Transparent
                                        )
                                    )
                                )
                        )
                        // 48-01 (48-UI-SPEC §2): Jump-to-latest pill — the only new
                        // composable. Renders above the fades, never dimmed.
                        JumpToLatestPillOverlay(
                            visible = showScrollButton,
                            hasNewContent = hasNewContentBelow,
                            onClick = {
                                snapToBottomOnNextContent = false
                                hasNewContentBelow = false
                                scope.launch {
                                    if (totalItems > 0) {
                                        listState.animateScrollToItem(totalItems - 1)
                                        val info = listState.layoutInfo
                                        val item = info.visibleItemsInfo
                                            .firstOrNull { it.index == totalItems - 1 }
                                        if (item != null) {
                                            val overflow = item.offset + item.size -
                                                info.viewportEndOffset
                                            if (overflow > 0) {
                                                listState.animateScrollBy(overflow.toFloat())
                                            }
                                        }
                                    }
                                }
                            },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 16.dp, bottom = 12.dp)
                        )
                    }
            }
            }
                // In-flow input bar (user decision: no floating overlay —
                // text never travels behind the bar, so nothing is ever
                // covered). The measured height feeds the jump-pill and
                // snackbar offsets only.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { inputBarHeightPx = it.height }
                ) {
                    // Unified turn status (quick-turn-status): ONE transient row
                    // above the input bar — priority model loading > tool >
                    // fetch/search > streaming gap. Never a transcript message, never
                    // persisted; unmounts on completion/failure/Stop. Null
                    // status renders nothing (and no spacer).
                    val turnStatus = resolveTurnStatus(
                        toolCallActive = input.toolCallActive,
                        isFetchingWeb = input.isFetchingWeb,
                        progress = input.webFetchProgress,
                        isStreamingGap = isStreamingGap,
                        isLoadingModel = connection.isLoadingModel,
                        loadingModelName = connection.loadingModelName,
                        loadingFirstTime = connection.loadingFirstTime,
                        // 2026-10-04 Caso 3: remote ping in flight — shows
                        // the loading row without locking the input.
                        isProbingRemote = connection.selectedRemoteModelId != null &&
                            connection.connectionStatus == ConnectionStatus.Connecting,
                        probingModelName = connection.selectedRemoteModelId.orEmpty(),
                    )
                    TurnStatusRow(status = turnStatus)
                    if (connection.selectedLocalModelId != null &&
                        thermalLevel >= com.warped.data.local.inference.ThermalMonitor.Level.HOT
                    ) {
                        Text(
                            stringResource(R.string.thermal_hot),
                            style = MaterialTheme.typography.labelMedium,
                            color = WarpedTheme.extendedColors.warning,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)
                        )
                    }
                    // Unified mode chips (image generation, templates, quality, hands-free)
                    // directly above the composer — usable on any turn in the same chat.
                    val hasChatModel = connection.selectedLocalModelId != null || connection.selectedRemoteModelId != null
                    val canImageGen = viewModel.images.supported
                    val canHandsFree = speechAvailable && (hasChatModel || imageMode)
                    wizardState?.let { ws ->
                        com.warped.ui.chat.imagegen.ImageWizardCard(ws, viewModel.images.wizard)
                    }
                    creativeAudioWizardState?.let { aws ->
                        com.warped.ui.chat.creative.CreativeAudioWizardCard(aws, viewModel.creativeAudio.wizard)
                    }
                    // Quick slash commands popover (ChatGPT / Claude style) when typing "/"
                    val slashMatches = remember(input.inputText, canImageGen, canHandsFree, isEmpty) {
                        SlashCommands.match(
                            input = input.inputText,
                            imageSupported = canImageGen,
                            voiceSupported = canHandsFree,
                            hasMessages = !isEmpty,
                        )
                    }
                    if (slashMatches.isNotEmpty() && wizardState == null && creativeAudioWizardState == null && !input.isGenerating) {
                        SlashCommandPalette(
                            commands = slashMatches,
                            onSelect = { cmd ->
                                viewModel.clearInput()
                                when (cmd.id) {
                                    SlashCommandId.IMAGE -> if (!imageMode) onToggleImageMode()
                                    SlashCommandId.TEMPLATES -> onCreateImage()
                                    SlashCommandId.SPEAK -> onOpenVoiceTemplates()
                                    SlashCommandId.MUSIC -> onOpenMusicTemplates()
                                    SlashCommandId.VOICE -> if (!handsFree) onHandsFreeClick()
                                    SlashCommandId.INSTRUCTIONS -> showSystemPromptDialog = true
                                    SlashCommandId.NEW_CHAT -> {
                                        viewModel.newConversation(preserveSelection = true)
                                        viewModel.ensureDefaultModelSelected()
                                    }
                                    SlashCommandId.EXPORT -> {
                                        val md = viewModel.exportConversationMarkdown()
                                        if (md.isNotEmpty()) {
                                            clipboardManager.setText(AnnotatedString(md))
                                            Toast.makeText(context, exportedCopiedMsg, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            },
                        )
                    }
                    val livePhase = remember(liveVoicePaused, input.isGenerating, imageProgress, speakingMessageId, isListening) {
                        com.warped.ui.chat.voice.resolveLiveVoicePhase(
                            isPaused = liveVoicePaused,
                            isGenerating = input.isGenerating,
                            isCreatingImage = imageProgress != null,
                            isSpeaking = speakingMessageId != null,
                            isListening = isListening,
                        )
                    }
                    val liveCaptionUser = livePartialText.ifBlank { if (isListening) input.inputText else "" }
                    if (handsFree && liveVoiceMinimized) {
                        com.warped.ui.chat.voice.LiveVoiceMiniBar(
                            phase = livePhase,
                            isCreatingImage = imageProgress != null,
                            rmsLevel = liveVoiceRms,
                            liveUserText = liveCaptionUser,
                            onExpand = { liveVoiceMinimized = false },
                            onTogglePause = { viewModel.toggleLiveVoicePause() },
                            onInterrupt = { viewModel.interruptLiveVoice() },
                            onEndSession = { viewModel.toggleHandsFree() },
                        )
                    }
                    if (wizardState == null && creativeAudioWizardState == null && !(handsFree && liveVoiceMinimized)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp)
                        ) {
                            if (imageMode && canImageGen) {
                                androidx.compose.material3.InputChip(
                                    selected = true,
                                    onClick = onToggleImageMode,
                                    label = { Text(stringResource(R.string.image_mode)) },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                                    },
                                    trailingIcon = {
                                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cd_close), modifier = Modifier.size(18.dp))
                                    },
                                )
                                androidx.compose.material3.AssistChip(
                                    onClick = onCreateImage,
                                    label = { Text(stringResource(R.string.image_mode_templates_chip)) },
                                    leadingIcon = {
                                        Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                    },
                                )
                                val qualityLabel = when (imageQuality) {
                                    com.warped.data.local.imagegen.ImageQuality.FAST ->
                                        "${stringResource(R.string.imagine_quality_fast)} · 1×"
                                    com.warped.data.local.imagegen.ImageQuality.BALANCED ->
                                        "${stringResource(R.string.imagine_quality_balanced)} · 2×"
                                    com.warped.data.local.imagegen.ImageQuality.HIGH ->
                                        "${stringResource(R.string.imagine_quality_high)} · 4×"
                                }
                                androidx.compose.material3.AssistChip(
                                    onClick = { viewModel.cycleImageQuality() },
                                    label = { Text(qualityLabel) },
                                    leadingIcon = {
                                        Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                                    },
                                )
                                androidx.compose.material3.AssistChip(
                                    onClick = { viewModel.cycleImageAspectRatio() },
                                    label = { Text(imageAspectRatio.shortLabel) },
                                )
                            } else if (creativeAudioMode == com.warped.ui.chat.creative.CreativeAudioKind.VOICE) {
                                androidx.compose.material3.InputChip(
                                    selected = true,
                                    onClick = onToggleVoiceMode,
                                    label = { Text("${stringResource(R.string.creative_chip_voice)} · $selectedVoiceStyle") },
                                    leadingIcon = {
                                        Icon(Icons.Filled.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(18.dp))
                                    },
                                    trailingIcon = {
                                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cd_close), modifier = Modifier.size(18.dp))
                                    },
                                )
                                androidx.compose.material3.AssistChip(
                                    onClick = onOpenVoiceTemplates,
                                    label = { Text(stringResource(R.string.image_mode_templates_chip)) },
                                    leadingIcon = {
                                        Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                    },
                                )
                                androidx.compose.material3.AssistChip(
                                    onClick = { viewModel.cycleVoiceQuality() },
                                    label = { Text("${voiceQuality.label.get()} · ${voiceQuality.supertonicSteps}×") },
                                    leadingIcon = {
                                        Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                                    },
                                )
                            } else if (creativeAudioMode == com.warped.ui.chat.creative.CreativeAudioKind.MUSIC) {
                                androidx.compose.material3.InputChip(
                                    selected = true,
                                    onClick = onToggleMusicMode,
                                    label = { Text(stringResource(R.string.creative_chip_music)) },
                                    leadingIcon = {
                                        Icon(Icons.Filled.MusicNote, contentDescription = null, modifier = Modifier.size(18.dp))
                                    },
                                    trailingIcon = {
                                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cd_close), modifier = Modifier.size(18.dp))
                                    },
                                )
                                androidx.compose.material3.AssistChip(
                                    onClick = onOpenMusicTemplates,
                                    label = { Text(stringResource(R.string.image_mode_templates_chip)) },
                                    leadingIcon = {
                                        Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                    },
                                )
                                androidx.compose.material3.AssistChip(
                                    onClick = { viewModel.cycleMusicQuality() },
                                    label = { Text(musicQuality.label.get()) },
                                    leadingIcon = {
                                        Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                                    },
                                )
                                androidx.compose.material3.AssistChip(
                                    onClick = { viewModel.creativeAudio.cycleMusicDuration() },
                                    label = { Text("${selectedMusicDuration}s") },
                                )
                            } else {
                                if (canImageGen) {
                                    androidx.compose.material3.FilterChip(
                                        selected = false,
                                        onClick = onToggleImageMode,
                                        label = { Text(stringResource(R.string.image_mode)) },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                                        },
                                    )
                                }
                                if (viewModel.creativeAudio.voiceAvailable) {
                                    androidx.compose.material3.FilterChip(
                                        selected = false,
                                        onClick = onOpenVoiceTemplates,
                                        label = { Text(stringResource(R.string.creative_chip_voice)) },
                                        leadingIcon = {
                                            Icon(Icons.Filled.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(18.dp))
                                        },
                                    )
                                }
                                if (viewModel.creativeAudio.musicAvailable) {
                                    androidx.compose.material3.FilterChip(
                                        selected = false,
                                        onClick = onOpenMusicTemplates,
                                        label = { Text(stringResource(R.string.creative_chip_music)) },
                                        leadingIcon = {
                                            Icon(Icons.Filled.MusicNote, contentDescription = null, modifier = Modifier.size(18.dp))
                                        },
                                    )
                                }
                            }
                        }
                    }
                    if (connection.selectedLocalModelId != null) {
                        ContextUsageBar(
                            messages = transcript.messages,
                            contextSize = connection.generationParameters.contextSize,
                            maxTokens = connection.generationParameters.maxTokens,
                        )
                    }
                    // Subtle model tool-capability pill: clearly communicates when the
                    // active model can call tools vs when it runs pure text-only weights.
                    if (hasChatModel) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                color = if (connection.activeModelSupportsTools) {
                                    MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f)
                                },
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Build,
                                        contentDescription = null,
                                        tint = if (connection.activeModelSupportsTools) {
                                            MaterialTheme.colorScheme.onTertiaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(12.dp),
                                    )
                                    Text(
                                        text = if (connection.activeModelSupportsTools) {
                                            "Tools activos"
                                        } else {
                                            "Sin soporte de tools en este modelo"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (connection.activeModelSupportsTools) {
                                            MaterialTheme.colorScheme.onTertiaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                            }
                        }
                    }
                    // Inline user confirmation card ("Ask before running") for ACTION tools
                    pendingToolConfirmation?.let { pending ->
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(14.dp),
                            tonalElevation = 2.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Build,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = "¿Permitir acción: ${pending.toolName}?",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                }
                                if (pending.argumentsSummary.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = pending.argumentsSummary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                ) {
                                    OutlinedButton(
                                        onClick = { viewModel.respondToToolConfirmation(pending.id, false) },
                                    ) {
                                        Text("Rechazar")
                                    }
                                    Button(
                                        onClick = { viewModel.respondToToolConfirmation(pending.id, true) },
                                    ) {
                                        Text("Permitir")
                                    }
                                }
                            }
                        }
                    }
                    com.warped.ui.library.LibraryChatToggle() // Library RAG toggle (hidden while the library is empty)
                    // Phase 68 (VMSG-02): the draft card sends voice + caption
                    // through the same route as the input-row send (a kept clip
                    // always takes the transcode-and-send path).
                    val onSendMessage = {
                        // CR-03: never leave the mic live without its indicator
                        // — the mic hides while generating, so stop first.
                        if (isListening) viewModel.stopDictation()
                        snapToBottomOnNextContent = true
                        hasNewContentBelow = false
                        // Phase 67 (VMSG-05 tracer): a kept voice clip routes
                        // through the transcode-and-send path with the caption.
                        // Phase 69 Plan 01 (VMSG-04/08): a gated config with a
                        // kept draft routes to the explainer instead — the
                        // draft is kept, the send never attempted.
                        if (hasVoiceClip) {
                            if (voiceGate != GateState.Allowed) showVoiceGateExplainer(voiceGate)
                            else viewModel.sendVoiceMessage(input.inputText)
                        } else {
                            viewModel.sendMessage(input.inputText, attachedImages, audioBytes)
                        }
                        attachedImages = emptyList()
                        audioBytes = null
                    }
                    ChatInputBar(
                    text = input.inputText,
                    textGeneration = input.inputTextGeneration,
                    isGenerating = input.isGenerating,
                    // Creative modes or explicit /imagine, /speak, /music slash commands need no chat LLM.
                    canSend = imageMode || creativeAudioMode != null ||
                        hasChatModel ||
                        (viewModel.images.modelInstalled() &&
                            (input.inputText.trim().startsWith("/imagine ", ignoreCase = true) ||
                                input.inputText.trim().startsWith("/imagen ", ignoreCase = true))) ||
                        (viewModel.creativeAudio.isVoiceModelInstalled() &&
                            (input.inputText.trim().startsWith("/speak ", ignoreCase = true) ||
                                input.inputText.trim().startsWith("/voz ", ignoreCase = true))) ||
                        (viewModel.creativeAudio.isMusicModelInstalled() &&
                            (input.inputText.trim().startsWith("/music ", ignoreCase = true) ||
                                input.inputText.trim().startsWith("/musica ", ignoreCase = true))),
                    onTextChange = { viewModel.updateInput(it) },
                    onSend = onSendMessage,
                    onStop = { viewModel.stopGeneration() },
                    // Verified-only capabilities: image/audio buttons hide when
                    // the selected local model lacks the modality. Remote or
                    // unselected → fail open (null → true).
                    modelHasVision = viewModel.verifiedLocalCapabilities(connection.selectedLocalModelId)?.vision
                        ?: true,
                    onAddImage = { imagePickerLauncher.launch("image/*") },
                    attachedImages = attachedImages,
                    onRemoveImage = { i -> attachedImages = attachedImages.filterIndexed { idx, _ -> idx != i } },
                    // Phase 69 Plan 01 (VMSG-04/08): the collected VM gate
                    // drives button visibility (hidden when gated — no
                    // screen-local capability read). Gated sends still
                    // route to the explainer via the VM send-path guards.
                    voiceGate = voiceGate,
                    // Phase 69 Plan 03 (VMSG-03): one-shot coachmark on the
                    // enabled voice button; any tap dismisses (VM persists).
                    showVoiceCoachmark = showVoiceCoachmark,
                    onCoachmarkDismiss = { viewModel.dismissVoiceCoachmark() },
                    onAudioRecorded = { bytes -> audioBytes = bytes },
                    onAudioRecordingChanged = { isRecording = it },
                    speechAvailable = speechAvailable,
                    isListening = isListening,
                    onMicClick = onMicClick,
                    // Phase 67 (VMSG-01 tracer): minimal voice-send toggle.
                    isVoiceRecording = isVoiceRecording,
                    onVoiceClick = onVoiceClick,
                    // Phase 67 (VMSG-01 full): recording row + cancel path.
                    voiceElapsedSec = voiceElapsedSec,
                    voiceAmplitude = voiceAmplitude,
                    onCancelRecording = { viewModel.cancelVoiceRecording() },
                    // Phase 68 (VMSG-02): draft preview card state + callbacks.
                    hasVoiceClip = hasVoiceClip,
                    isDraftPlaying = isDraftPlaying,
                    draftPositionMs = draftPositionMs,
                    draftDurationMs = draftDurationMs,
                    onPlayDraft = { viewModel.playVoiceDraft() },
                    onPauseDraft = { viewModel.pauseVoiceDraft() },
                    onSeekDraft = { viewModel.seekDraftVoice(it) },
                    onDeleteDraft = { viewModel.deleteVoiceDraft() },
                    // WR-03: report the caret so dictation inserts at cursor.
                    onCursorChange = { viewModel.updateInputCursor(it) },
                    // Model-loading gate: the whole bar locks while loading.
                    isLoadingModel = connection.isLoadingModel,
                    // Phase 70 (70-02): document attach affordance + chip. The
                    // existing SnackbarHost (Short) serves the VM
                    // unsupported/failed/truncation notices — no new channel.
                    onAttachDocument = {
                        documentPickerLauncher.launch(arrayOf("text/plain", "text/markdown", "text/*"))
                    },
                    attachedDocName = readyDoc?.filename,
                    attachedDocSize = readyDoc?.let { formatDocumentSize(it.sizeBytes) },
                    attachedDocTruncatedAt = readyDoc?.truncatedAt,
                    onRemoveDocument = { viewModel.clearDocument() },
                    imageMode = imageMode,
                    onCreateImage = if (viewModel.images.supported) onCreateImage else null,
                    handsFree = handsFree,
                    canHandsFree = canHandsFree,
                    onHandsFreeClick = onHandsFreeClick,
                )
            }

            // 2026-10-04 silent-RED fix: load failures are durable states
            // (missing file, short RAM — retrying blindly fails the same
            // way), so this banner STICKS with an explicit Retry instead
            // of auto-dismissing into an unexplained red light.
            if (connection.modelLoadError != null) {
                Snackbar(
                    modifier = Modifier.padding(16.dp),
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    action = {
                        Row {
                            TextButton(onClick = { viewModel.retryLocalMount() }) { Text(stringResource(R.string.bubble_retry)) }
                            TextButton(onClick = { viewModel.clearModelLoadError() }) { Text(stringResource(R.string.dismiss)) }
                        }
                    }
                ) {
                    Text(connection.modelLoadError?.let { ErrorLocalizer.localized(it) } ?: "")
                }
            }

            if (transcript.error != null) {
                Snackbar(
                    modifier = Modifier.padding(16.dp),
                    action = { TextButton(onClick = { viewModel.clearError() }) { Text(stringResource(R.string.dismiss)) } }
                ) {
                    Text(
                        when (val error = transcript.error) {
                            is ChatError.Network -> ErrorLocalizer.localized(error.message)
                            is ChatError.Server -> ErrorLocalizer.localized(error.message)
                            is ChatError.Auth -> ErrorLocalizer.localized(error.message)
                            is ChatError.NoModelSelected -> stringResource(R.string.no_model_selected)
                            is ChatError.DownloadModelFirst -> stringResource(R.string.download_model_first)
                            is ChatError.ConnectionLost -> stringResource(R.string.connection_lost)
                            is ChatError.ModelUnavailable -> stringResource(R.string.error_model_unavailable)
                            is ChatError.Unknown -> ErrorLocalizer.localized(error.message)
                            null -> ""
                        }
                    )
                }
            }

            // Model unavailable banner
            if (connection.modelUnavailable) {
                Snackbar(
                    modifier = Modifier.padding(16.dp),
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    action = {
                        TextButton(onClick = { viewModel.dismissModelUnavailable() }) { Text(stringResource(R.string.dismiss)) }
                    }
                ) {
                    Text(stringResource(R.string.model_no_longer_installed))
                }
            }

            // Phase 65 (VOICE-02): first-tap in-context rationale. Copies the
            // WarpedAlertDialog slot pattern below; confirm is the sole
            // trigger of the system RECORD_AUDIO request (T-65-04), dismiss
            // reuses the existing dismiss string.
            if (showVoiceRationale) {
                WarpedAlertDialog(
                    onDismissRequest = {
                        voiceRationaleSeen = true
                        showVoiceRationale = false
                        // Dismissed without confirming: drop the pending
                        // intent so a later grant result cannot act on it.
                        pendingVoiceRequestName = null
                    },
                    title = { Text(stringResource(R.string.voice_rationale_title)) },
                    text = {
                        Text(
                            stringResource(
                                if (pendingVoiceRequestName == PendingVoiceRequest.VOICE.name) {
                                    R.string.voice_msg_rationale_body
                                } else {
                                    R.string.voice_rationale_body
                                }
                            ),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            voiceRationaleSeen = true
                            showVoiceRationale = false
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }) {
                            Text(stringResource(R.string.voice_rationale_allow))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            voiceRationaleSeen = true
                            showVoiceRationale = false
                            pendingVoiceRequestName = null
                        }) {
                            Text(stringResource(R.string.dismiss))
                        }
                    }
                )
            }

            // Model switch confirmation dialog
            if (connection.pendingModelSwitch != null) {
                WarpedAlertDialog(
                    onDismissRequest = { viewModel.cancelModelSwitch() },
                    title = { Text(stringResource(R.string.model_selected_new)) },
                    text = {
                        Text(
                            stringResource(R.string.dialog_model_switch_msg),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = { viewModel.confirmModelSwitch() }) {
                            Text(stringResource(R.string.new_chat))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { viewModel.cancelModelSwitch() }) {
                            Text(stringResource(R.string.cancel))
                        }
                    }
                )
            }
        }

        // Auto-minimize Live Voice whenever an ACTION tool needs explicit user confirmation,
        // so the confirmation card is never obscured behind the full-screen overlay.
        LaunchedEffect(pendingToolConfirmation) {
            if (pendingToolConfirmation != null && handsFree && !liveVoiceMinimized) {
                liveVoiceMinimized = true
            }
        }
        // Full-screen immersive Live Voice overlay (ChatGPT Voice / Gemini Live / Claude Voice)
        if (handsFree && !liveVoiceMinimized) {
            val livePhase = remember(liveVoicePaused, input.isGenerating, imageProgress, speakingMessageId, isListening) {
                com.warped.ui.chat.voice.resolveLiveVoicePhase(
                    isPaused = liveVoicePaused,
                    isGenerating = input.isGenerating,
                    isCreatingImage = imageProgress != null,
                    isSpeaking = speakingMessageId != null,
                    isListening = isListening,
                )
            }
            val lastAssistant = transcript.messages.lastOrNull { it.role == Role.ASSISTANT }
            val liveAssistantCaption = when {
                transcript.streamingContent.isNotBlank() -> transcript.streamingContent
                lastAssistant != null -> com.warped.ui.chat.components.splitGeneratedImageCaption(lastAssistant.content).first
                else -> ""
            }
            val liveErrorMessage = connection.modelLoadError?.let { ErrorLocalizer.localized(it) }
                ?: when (val err = transcript.error) {
                    is ChatError.Network -> ErrorLocalizer.localized(err.message)
                    is ChatError.Server -> ErrorLocalizer.localized(err.message)
                    is ChatError.Auth -> ErrorLocalizer.localized(err.message)
                    is ChatError.NoModelSelected -> stringResource(R.string.no_model_selected)
                    is ChatError.DownloadModelFirst -> stringResource(R.string.download_model_first)
                    is ChatError.ConnectionLost -> stringResource(R.string.connection_lost)
                    is ChatError.ModelUnavailable -> stringResource(R.string.error_model_unavailable)
                    is ChatError.Unknown -> ErrorLocalizer.localized(err.message)
                    null -> null
                }
            com.warped.ui.chat.voice.LiveVoiceFullScreen(
                modelName = selectedModelName,
                phase = livePhase,
                isCreatingImage = imageProgress != null,
                rmsLevel = liveVoiceRms,
                speechRate = liveSpeechRate,
                liveUserText = livePartialText.ifBlank { if (isListening) input.inputText else "" },
                liveAssistantText = liveAssistantCaption,
                lastTurnHasImage = lastAssistant?.imageUris?.isNotEmpty() == true && transcript.streamingContent.isBlank(),
                errorMessage = liveErrorMessage,
                onDismissError = {
                    viewModel.clearModelLoadError()
                    viewModel.clearError()
                },
                onPickModel = {
                    liveVoiceMinimized = true
                    showModelPicker = true
                    viewModel.fetchAllEndpointModels()
                },
                onMinimize = { liveVoiceMinimized = true },
                onTogglePause = { viewModel.toggleLiveVoicePause() },
                onInterrupt = { viewModel.interruptLiveVoice() },
                onCommitNow = { viewModel.commitLiveUtteranceNow() },
                onCycleSpeed = { viewModel.cycleLiveSpeechRate() },
                onEndSession = { viewModel.toggleHandsFree() },
            )
        }

        // CHAT-04/05: ModalBottomSheet model picker
        ModelSelectorSheet(
            visible = showModelPicker,
            selectedModelId = connection.selectedLocalModelId ?: connection.selectedRemoteModelId,
            selectedProvider = if (connection.selectedLocalModelId != null) ProviderType.LITE_RT_LM else connection.selectedRemoteProvider,
            localModels = connection.localModels,
            endpoints = connection.endpoints,
            endpointModels = connection.endpointModels,
            onDismiss = { showModelPicker = false },
            onModelSelected = { modelId, providerType, endpointId ->
                viewModel.launchModelSelection(modelId, providerType, endpointId)
            },
            onNavigateToCatalog = { showModelPicker = false; onNavigateToCatalog() },
            onNavigateToEndpoints = { showModelPicker = false; onNavigateToEndpoints() }
        )
    }
}

/**
 * End-pinning follow helper. The list is NOT reversed, so scrollToItem(index)
 * pins the item TOP to the viewport top — as the trailing streaming bubble
 * grows downward, fresh tokens land below the fold. After the instant
 * scrollToItem, shift by the item's overflow past the viewport end so the
 * newest content stays visible. Pure list-state math, no new dependencies.
 * Instant (non-animated) — used by the per-token follow path (48-01 PERF-15).
 *
 * Quick-task (scroll-hardening): pure pin-target math for [pinLastItemEnd].
 * Layout can lag newly arrived items, so a target beyond the laid-out count
 * pins the current end instead of throwing. Returns -1 when there is
 * nothing to pin (empty list). Truth table: ChatPinTargetTest.
 */
internal fun clampPinTarget(index: Int, totalItemsCount: Int): Int {
    if (totalItemsCount <= 0) return -1
    return index.coerceIn(0, totalItemsCount - 1)
}

private suspend fun LazyListState.pinLastItemEnd(index: Int) {
    if (index < 0) return
    // Clamp: the follow LaunchedEffect clears its latch flags BEFORE this
    // call, so a throw here strands the viewport with no latch. Pinning the
    // current end on layout lag keeps follow alive; failures log and the
    // LaunchedEffect survives.
    val target = clampPinTarget(index, layoutInfo.totalItemsCount)
    if (target < 0) return
    try {
        scrollToItem(target)
        val info = layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == target } ?: return
        if (item.index != info.visibleItemsInfo.lastOrNull()?.index) return
        val overflow = item.offset + item.size - info.viewportEndOffset
        if (overflow > 0) scrollBy(overflow.toFloat())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.w(e, "Chat: pinLastItemEnd failed for target %d", target)
    }
}

/**
 * 48-01: file-level wrapper so the pill's fade resolves to the top-level
 * AnimatedVisibility (a direct call inside ChatScreen's Column would bind
 * the ColumnScope overload and fail to compile).
 */
@Composable
private fun JumpToLatestPillOverlay(
    visible: Boolean,
    hasNewContent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(150)),
        exit = fadeOut(animationSpec = tween(150)),
        modifier = modifier
    ) {
        JumpToLatestPill(hasNewContent = hasNewContent, onClick = onClick)
    }
}

@Composable
private fun JumpToLatestPill(
    hasNewContent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val jumpCd = stringResource(if (hasNewContent) R.string.cd_jump_latest else R.string.cd_scroll_bottom)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = jumpCd
                if (hasNewContent) liveRegion = LiveRegionMode.Polite
            }
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = if (hasNewContent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (hasNewContent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            shadowElevation = 6.dp
        ) {
            if (hasNewContent) {
                Row(
                    modifier = Modifier
                        .height(36.dp)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.latest),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
            } else {
                Box(
                    modifier = Modifier.size(38.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

/**
 * Clean 3-slot top bar (ChatGPT / Claude / Gemini style):
 * Left: Drawer menu · Center: Model pill with live status dot · Right: New Chat + Chat Options.
 */
@Composable
private fun InlineModelSelectorBar(
    selectedModelName: String?,
    isLocal: Boolean,
    isLoading: Boolean,
    trafficLight: TrafficLightState,
    onClick: () -> Unit,
    onOpenDrawer: () -> Unit,
    showNewChat: Boolean = false,
    onNewChat: () -> Unit = {},
    hasActiveOptions: Boolean = false,
    onOpenOptions: () -> Unit = {},
) {
    val lightColor = when {
        isLoading -> WarpedTheme.extendedColors.warning
        trafficLight == TrafficLightState.GREEN -> WarpedTheme.extendedColors.success
        trafficLight == TrafficLightState.YELLOW -> WarpedTheme.extendedColors.warning
        trafficLight == TrafficLightState.RED -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.outline
    }
    val stateLabel = stringResource(
        when (trafficLight) {
            TrafficLightState.GREEN -> R.string.status_connected
            TrafficLightState.YELLOW -> R.string.status_loading
            TrafficLightState.RED -> R.string.status_not_connected
            TrafficLightState.GRAY -> R.string.status_no_model
        }
    )
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 4.dp),
        color = Color.Transparent
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(onClick = onOpenDrawer) {
                Icon(
                    Icons.Filled.Menu,
                    contentDescription = stringResource(R.string.cd_open_drawer),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    onClick = onClick,
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Icon(
                            Icons.Filled.Circle,
                            contentDescription = stringResource(R.string.cd_connection_status_fmt, stateLabel),
                            tint = lightColor,
                            modifier = Modifier.size(8.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = selectedModelName ?: stringResource(R.string.select_model),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (selectedModelName != null && !isLocal) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "API",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.Filled.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.cd_select_model),
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (showNewChat) {
                IconButton(onClick = onNewChat, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Filled.AddComment,
                        contentDescription = stringResource(R.string.cd_new_chat),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(21.dp),
                    )
                }
            }
            Box {
                IconButton(onClick = onOpenOptions, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Filled.Tune,
                        contentDescription = stringResource(R.string.cd_chat_options),
                        tint = if (hasActiveOptions) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }
                if (hasActiveOptions) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 8.dp, end = 8.dp)
                            .size(7.dp)
                            .background(MaterialTheme.colorScheme.primary, CircleShape)
                    )
                }
            }
        }
    }
}

@Composable
private fun StarterActionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatOptionsSheet(
    selectedModelName: String?,
    systemPrompt: String?,
    supportsThinking: Boolean,
    thinkingEnabled: Boolean,
    hasMessages: Boolean,
    hasSavedConversation: Boolean,
    onDismiss: () -> Unit,
    onEditSystemPrompt: () -> Unit,
    onToggleThinking: () -> Unit,
    onEditParameters: () -> Unit,
    onSearchInChat: () -> Unit,
    onCopyExport: () -> Unit,
    onShareExport: () -> Unit,
    onDeleteConversation: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.chat_options_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            )
            // Chat Instructions / Persona
            ListItem(
                headlineContent = { Text(stringResource(R.string.chat_options_instructions)) },
                supportingContent = {
                    Text(
                        text = systemPrompt?.take(72) ?: stringResource(R.string.chat_options_instructions_default),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingContent = {
                    Icon(
                        Icons.AutoMirrored.Filled.Notes,
                        contentDescription = null,
                        tint = if (systemPrompt != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onEditSystemPrompt),
            )
            // Thinking toggle (when supported)
            if (supportsThinking) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.chat_options_thinking)) },
                    supportingContent = { Text(stringResource(R.string.chat_options_thinking_desc)) },
                    leadingContent = {
                        Icon(
                            painterResource(id = R.drawable.neurology_24),
                            contentDescription = null,
                            tint = if (thinkingEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    trailingContent = {
                        Switch(checked = thinkingEnabled, onCheckedChange = { onToggleThinking() })
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onToggleThinking),
                )
            }
            // Generation Parameters
            if (selectedModelName != null) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.chat_options_params)) },
                    supportingContent = { Text(stringResource(R.string.chat_options_params_desc)) },
                    leadingContent = {
                        Icon(
                            Icons.Filled.Tune,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onEditParameters),
                )
            }
            if (hasMessages) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                ListItem(
                    headlineContent = { Text(stringResource(R.string.chat_options_search)) },
                    supportingContent = { Text(stringResource(R.string.chat_options_search_desc)) },
                    leadingContent = {
                        Icon(Icons.Filled.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onSearchInChat),
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.chat_options_copy_export)) },
                    supportingContent = { Text(stringResource(R.string.chat_options_copy_export_desc)) },
                    leadingContent = {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onCopyExport),
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.chat_options_export)) },
                    supportingContent = { Text(stringResource(R.string.chat_options_export_desc)) },
                    leadingContent = {
                        Icon(Icons.Filled.Share, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onShareExport),
                )
            }
            if (hasSavedConversation) {
                ListItem(
                    headlineContent = {
                        Text(
                            stringResource(R.string.chat_options_delete),
                            color = MaterialTheme.colorScheme.error,
                        )
                    },
                    supportingContent = { Text(stringResource(R.string.chat_options_delete_desc)) },
                    leadingContent = {
                        Icon(Icons.Filled.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onDeleteConversation),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImageModelDownloadSheet(
    onDismiss: () -> Unit,
    onReady: () -> Unit,
    imagineViewModel: com.warped.ui.imagine.ImagineViewModel = hiltViewModel(),
) {
    val ui by imagineViewModel.ui.collectAsStateWithLifecycle()
    LaunchedEffect(ui.installed) {
        if (ui.installed) onReady()
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(
                    Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp),
                )
                Text(
                    text = stringResource(R.string.image_model_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = stringResource(R.string.image_model_sheet_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (ui.downloading) {
                val frac = if (ui.downloadTotal > 0) (ui.downloadDone.toFloat() / ui.downloadTotal).coerceIn(0f, 1f) else 0f
                LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${ui.downloadDone / (1024 * 1024)} / ${ui.downloadTotal / (1024 * 1024)} MB",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { imagineViewModel.cancelDownload() }) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            } else {
                ui.downloadError?.let { err ->
                    Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Button(
                    onClick = { imagineViewModel.download() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.image_model_download_btn))
                }
            }
        }
    }
}

@Composable
private fun InChatSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    matchCount: Int,
    currentMatch: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        ) {
            Icon(
                Icons.Filled.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            androidx.compose.foundation.text.BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { inner ->
                    Box {
                        if (query.isEmpty()) {
                            Text(
                                stringResource(R.string.chat_search_placeholder),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        inner()
                    }
                },
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
            )
            if (query.isNotBlank()) {
                Text(
                    text = if (matchCount > 0) stringResource(R.string.chat_search_count_fmt, currentMatch, matchCount)
                    else stringResource(R.string.chat_search_no_matches),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            IconButton(onClick = onPrev, enabled = matchCount > 0, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = stringResource(R.string.cd_search_prev), modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onNext, enabled = matchCount > 0, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.cd_search_next), modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cd_close), modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun SlashCommandPalette(
    commands: List<SlashCommand>,
    onSelect: (SlashCommand) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 6.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Column(modifier = Modifier.padding(vertical = 6.dp)) {
            commands.forEach { cmd ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(cmd) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = cmd.command,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(cmd.descriptionRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Unified turn status row (quick-turn-status): the single transient row in
 * the bottomBar slot above the input bar — model loading > tool >
 * fetch/search > streaming gap. Same slot visuals as the rows it replaces (16dp ring + 8dp gap +
 * 14sp text, single-line ellipsis so long queries/hosts can't push the
 * input bar, trailing 8dp spacer when non-null; null renders nothing).
 * Single semantics contentDescription per resolved state. Copy reuse:
 * tool text passes through, fan-out keeps reading_multi copy, single keeps
 * reading_page copy, search uses the indeterminate searching copy (no
 * counts), the gap reuses the old in-list thinking-row copy (thinking_ellipsis).
 */
@Composable
private fun TurnStatusRow(status: TurnStatus?) {
    if (status == null) return
    val text = when (status) {
        is TurnStatus.Tool -> status.text
        is TurnStatus.FetchFanout -> stringResource(R.string.reading_multi_fmt, status.done, status.total)
        TurnStatus.FetchSingle -> stringResource(R.string.reading_page)
        TurnStatus.Searching -> stringResource(R.string.searching)
        TurnStatus.ThinkingGap -> stringResource(R.string.thinking_ellipsis)
        is TurnStatus.LoadingModel -> if (status.firstTime) {
            stringResource(R.string.loading_model_first, status.modelName.substringAfterLast("/"))
        } else {
            stringResource(R.string.loading_model, status.modelName.substringAfterLast("/"))
        }
        // 2026-10-04 Caso 3: remote ping in flight — same "loading"
        // copy the user asked for, non-blocking.
        is TurnStatus.Connecting ->
            stringResource(R.string.loading_model, status.modelName.substringAfterLast("/"))
    }
    val statusCd = when (status) {
        is TurnStatus.Tool -> stringResource(R.string.cd_running_tool, status.text)
        is TurnStatus.FetchFanout -> pluralStringResource(R.plurals.reading_multi_cd_fmt, status.total, status.done, status.total)
        TurnStatus.FetchSingle -> stringResource(R.string.reading_page_cd)
        TurnStatus.Searching -> stringResource(R.string.searching_cd)
        TurnStatus.ThinkingGap -> stringResource(R.string.cd_thinking_generating)
        is TurnStatus.LoadingModel -> stringResource(
            if (status.firstTime) R.string.loading_model_first_cd else R.string.loading_model_cd
        )
        is TurnStatus.Connecting -> stringResource(R.string.loading_model_cd)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .semantics {
                contentDescription = statusCd
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
    Spacer(Modifier.height(8.dp))
}

/** Per-chat instructions (system prompt) with personas, M3 dialog. Blank clears it. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SystemPromptDialog(
    initial: String,
    savedPersonas: List<Pair<String, String>>,
    onSavePersona: (String, String) -> Unit,
    onDeletePersona: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    var naming by remember { mutableStateOf(false) }
    var personaName by remember { mutableStateOf("") }
    val builtIns = listOf(
        stringResource(R.string.persona_tutor) to stringResource(R.string.persona_tutor_prompt),
        stringResource(R.string.persona_coder) to stringResource(R.string.persona_coder_prompt),
        stringResource(R.string.persona_translator) to stringResource(R.string.persona_translator_prompt),
        stringResource(R.string.persona_summarizer) to stringResource(R.string.persona_summarizer_prompt),
        stringResource(R.string.persona_writer) to stringResource(R.string.persona_writer_prompt),
        stringResource(R.string.persona_concise) to stringResource(R.string.persona_concise_prompt),
    )
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.system_prompt_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                Text(
                    stringResource(R.string.system_prompt_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.personas_title), style = MaterialTheme.typography.labelLarge)
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    builtIns.forEach { (name, prompt) ->
                        androidx.compose.material3.SuggestionChip(
                            onClick = { text = prompt },
                            label = { Text(name) },
                        )
                    }
                    savedPersonas.forEach { (name, prompt) ->
                        androidx.compose.material3.InputChip(
                            selected = text == prompt,
                            onClick = { text = prompt },
                            label = { Text(name) },
                            trailingIcon = {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.cd_delete_persona),
                                    modifier = Modifier.size(16.dp).clickable { onDeletePersona(name) }
                                )
                            },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text(stringResource(R.string.system_prompt_hint)) },
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
                if (naming) {
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.material3.OutlinedTextField(
                        value = personaName,
                        onValueChange = { personaName = it.take(40) },
                        singleLine = true,
                        label = { Text(stringResource(R.string.persona_name)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    androidx.compose.material3.TextButton(
                        enabled = personaName.isNotBlank() && text.isNotBlank(),
                        onClick = {
                            onSavePersona(personaName, text)
                            naming = false
                            personaName = ""
                        }
                    ) { Text(stringResource(R.string.persona_save_confirm)) }
                } else if (text.isNotBlank()) {
                    androidx.compose.material3.TextButton(onClick = { naming = true }) {
                        Text(stringResource(R.string.persona_save))
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = { onSave(text) }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/**
 * Context meter for local chats: appears past 50% of the engine's input
 * budget (same estimate as ContextWindow, low-RAM cap included) and warns
 * before the sliding window starts dropping the oldest messages.
 */
@Composable
private fun ContextUsageBar(
    messages: List<com.warped.domain.model.ChatMessage>,
    contextSize: Int,
    maxTokens: Int,
) {
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val lowRam = remember { com.warped.data.local.inference.LowRamDevice.isLowRam(appContext) }
    val usage = remember(messages, contextSize, maxTokens, lowRam) {
        val ctx = if (lowRam) minOf(contextSize, com.warped.data.local.inference.LowRamDevice.LOW_RAM_MAX_NUM_TOKENS) else contextSize
        val budget = com.warped.domain.model.ContextWindow.inputBudget(ctx, maxTokens)
        (com.warped.domain.model.ContextWindow.estimateTokens(messages).toFloat() / budget).coerceIn(0f, 1f)
    }
    if (usage < 0.5f) return
    val nearLimit = usage >= com.warped.domain.model.ContextWindow.HIGH_WATER.toFloat()
    val color = if (nearLimit) WarpedTheme.extendedColors.warning else MaterialTheme.colorScheme.primary
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)) {
        androidx.compose.material3.LinearProgressIndicator(
            progress = { usage },
            color = color,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.fillMaxWidth().height(3.dp),
        )
        Text(
            text = stringResource(
                if (nearLimit) R.string.context_usage_near_limit else R.string.context_usage,
                (usage * 100).toInt()
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Report an AI answer (Play AI-generated content policy). */
@Composable
private fun ReportContentDialog(
    onDismiss: () -> Unit,
    onSubmit: (ContentReport.Reason, String) -> Unit,
) {
    var reason by remember { mutableStateOf(ContentReport.Reason.HARMFUL) }
    var comment by remember { mutableStateOf("") }
    val labels = mapOf(
        ContentReport.Reason.HARMFUL to R.string.report_reason_harmful,
        ContentReport.Reason.SEXUAL to R.string.report_reason_sexual,
        ContentReport.Reason.HATE to R.string.report_reason_hate,
        ContentReport.Reason.MISINFORMATION to R.string.report_reason_misinfo,
        ContentReport.Reason.OTHER to R.string.report_reason_other,
    )
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Flag, contentDescription = null) },
        title = { Text(stringResource(R.string.report_title)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.report_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                labels.forEach { (r, label) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { reason = r }
                    ) {
                        androidx.compose.material3.RadioButton(selected = reason == r, onClick = { reason = r })
                        Text(stringResource(label))
                    }
                }
                androidx.compose.material3.OutlinedTextField(
                    value = comment,
                    onValueChange = { comment = it.take(1_000) },
                    label = { Text(stringResource(R.string.report_comment)) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = { onSubmit(reason, comment) }) {
                Text(stringResource(R.string.report_send))
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/** One starter suggestion line in the empty chat (icon + label, full-width tap target). */
@Composable
private fun SuggestionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * In-chat feedback while an image is generated locally: an image-sized
 * placeholder with a soft pulse, the current stage in plain words, the
 * percentage and a Stop action — the user always sees what is happening.
 */
@Composable
private fun ImageGenerationCard(progress: com.warped.data.local.imagegen.ImageProgressEstimator.View, onStop: () -> Unit) {
    val fraction = progress.fraction
    val animated by androidx.compose.animation.core.animateFloatAsState(fraction, label = "imgProgress")
    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "imgPulse")
    val alpha by pulse.animateFloat(
        initialValue = 0.35f, targetValue = 0.8f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(900), androidx.compose.animation.core.RepeatMode.Reverse
        ),
        label = "imgPulseAlpha",
    )
    val stage = stringResource(
        when (progress.stage) {
            com.warped.data.local.imagegen.ImageProgressEstimator.Stage.ENCODE -> R.string.imagegen_stage_encode
            com.warped.data.local.imagegen.ImageProgressEstimator.Stage.DENOISE -> R.string.imagegen_stage_denoise
            com.warped.data.local.imagegen.ImageProgressEstimator.Stage.DECODE -> R.string.imagegen_stage_decode
            com.warped.data.local.imagegen.ImageProgressEstimator.Stage.PREPARE -> R.string.imagegen_stage_prepare
        }
    )
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth(0.8f)
                .aspectRatio(1f)
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = alpha))
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Outlined.Image, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(40.dp)
                )
                Spacer(Modifier.height(8.dp))
                Text("${(animated * 100).toInt()}%", style = MaterialTheme.typography.titleMedium)
            }
        }
        androidx.compose.material3.LinearProgressIndicator(
            progress = { animated },
            modifier = Modifier.fillMaxWidth(0.8f),
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth(0.8f)) {
            Text(
                stage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onStop) { Text(stringResource(R.string.imagegen_stop)) }
        }
    }
}
