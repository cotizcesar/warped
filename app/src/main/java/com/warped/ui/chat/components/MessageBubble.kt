package com.warped.ui.chat.components

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import com.warped.ui.components.WarpedAlertDialog
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.warped.R
import com.warped.domain.model.ChatMessage
import com.warped.domain.model.GroundedSource
import com.warped.domain.model.ModelOnlyNotice
import com.warped.domain.model.Role
import com.warped.domain.model.SyntaxTheme
import com.warped.domain.model.parseToolRow
import com.warped.domain.model.toolDisplayName
import com.warped.domain.model.toolDisplayNameCapitalized
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

@Composable
fun MessageBubble(
    message: ChatMessage,
    isStreaming: Boolean = false,
    codeTheme: SyntaxTheme = SyntaxTheme.MONOKAI,
    codeFontScale: Float = 1.0f,
    isValidatedOnline: Boolean = false,
    isFetchingWeb: Boolean = false,
    isGenerating: Boolean = false,
    onRetry: (messageId: String) -> Unit = {},
    // Phase 68 (VMSG-06): history voice playback. Resolved by the caller
    // (ChatScreen compares playingMessageId == message.id); per-row
    // duration reads message.audioDurationMs. Defaults keep previews and
    // non-voice callers compiling unchanged.
    isVoicePlaying: Boolean = false,
    voicePositionMs: Int = 0,
    voiceFileMissing: Boolean = false,
    onPlayVoice: () -> Unit = {},
    onPauseVoice: () -> Unit = {},
    // Voice-bubble scrub: caller seeks to an absolute ms position.
    // Defaults keep previews and non-voice callers compiling unchanged.
    onSeekVoice: (Int) -> Unit = {},
    // Phase 69 Plan 02 (VMSG-07): transcript caption source override.
    // Defaults to null so previews and non-voice callers compile unchanged;
    // the caption reads this first, then message.transcript hydrated from
    // history load.
    transcript: String? = null,
    // Read-aloud (system TTS). Defaults keep previews/other callers unchanged.
    isSpeaking: Boolean = false,
    onToggleSpeak: (() -> Unit)? = null,
    // Regenerate (last assistant reply) / edit (user message). Null = hidden.
    onRegenerate: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    // Play AI-content policy: report this AI answer. Null = hidden.
    onReport: (() -> Unit)? = null,
    // Remix / edit an image directly in chat (img2img). Null = hidden.
    onRemixImage: ((Uri) -> Unit)? = null,
) {
    val isUser = message.role == Role.USER
    // Phase 49 (DEL-01): persisted tool rows render as collapsed transcript
    // rows mirroring the Thinking panel — outside any bubble. Read-only;
    // no new tool calls can be produced.
    if (message.role == Role.TOOL) {
        ToolResultRow(content = message.content)
        return
    }
    var showReasoning by remember { mutableStateOf(false) }
    @Suppress("DEPRECATION")
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    val copiedText = stringResource(R.string.copied)
    // Quick-task (citation taps): Fuentes resolution lives above the
    // content render so the assistant-answer MarkdownText can plumb
    // `onCitationClick` into the same preview state the cards use.
    // Numbering stays 1-based fetch-block order (matches card taps).
    val sourceDetails = message.groundedSourceDetails
    val fuenteList = remember(sourceDetails, message.groundedSources) {
        fuenteItems(details = sourceDetails, legacyUrls = message.groundedSources)
    }
    // Local sheet state only — never the hydrated data itself, so
    // recomposition always re-resolves from the message param. Never
    // lifted into the ViewModel.
    var previewSource by remember { mutableStateOf<GroundedSource?>(null) }
    var previewNumber by remember { mutableIntStateOf(1) }
    // A null callback renders plain (no annotations, no affordance) on
    // no-source turns; out-of-range/omitida taps resolve to null and are
    // ignored — no crash, no sheet.
    val citationClick: ((Int) -> Unit)? = remember(fuenteList, sourceDetails) {
        if (fuenteList.any { it.clickable }) {
            { n ->
                val item = fuenteList.firstOrNull { it.number == n }
                if (item != null && item.clickable) {
                    val resolved = if (sourceDetails.isNotEmpty()) {
                        previewForTap(sourceDetails, n - 1)
                    } else {
                        GroundedSource(url = item.url)
                    }
                    if (resolved != null) {
                        previewSource = resolved
                        previewNumber = n
                    }
                }
            }
        } else {
            null
        }
    }
    // Live turns force the panel open (it grows with the trace); completed
    // turns respect the manual toggle (default shut — the panel collapses
    // when the answer lands, user decision 2026-10-03).
    val reasoningExpanded = isStreaming || showReasoning

    @OptIn(ExperimentalFoundationApi::class)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {},
                onLongClick = {
                    clipboardManager.setText(AnnotatedString(message.content))
                    Toast.makeText(context, copiedText, Toast.LENGTH_SHORT).show()
                }
            ),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        // Phase 50 (WEB-06): UI-rendered model-only banner — never model
        // text, never error text as context. 4dp above the qualified
        // assistant message; grounded answers render no banner.
        if (!isUser && message.modelOnlyNotice != null) {
            ModelOnlyBanner(
                notice = message.modelOnlyNotice,
                totalSources = message.modelOnlySourceCount,
                isValidatedOnline = isValidatedOnline,
                isFetchingWeb = isFetchingWeb,
                isGenerating = isGenerating,
                onRetry = { onRetry(message.id) }
            )
            Spacer(Modifier.height(4.dp))
        }
        Surface(
            color = if (isUser) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent,
            // Voice messages render rounder (20dp pill feel); everything
            // else keeps the 12dp bubble.
            shape = RoundedCornerShape(if (isUser && message.audioPath != null) 20.dp else 12.dp),
            // Assistant messages use the full chat width (ChatGPT-style
            // plain text, no bubble cap) and grow line-by-line with a
            // smooth size transition while streaming — the container
            // expands instead of jumping when text wraps. User bubbles
            // keep the 340dp cap.
            modifier = if (isUser) {
                Modifier.widthIn(max = 340.dp)
            } else if (isStreaming) {
                Modifier.fillMaxWidth()
            } else {
                Modifier
                    .fillMaxWidth()
                    .animateContentSize()
            }
        ) {
            Column(
                modifier = Modifier.padding(
                    horizontal = if (isUser) 12.dp else 0.dp,
                    vertical = 10.dp
                )
            ) {
                if (!isUser && !message.reasoning.isNullOrBlank()) {
                    Row(
                        modifier = Modifier
                            .clickable { showReasoning = !showReasoning }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.thinking),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = if (reasoningExpanded) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = if (reasoningExpanded) stringResource(R.string.bubble_hide_reasoning) else stringResource(R.string.bubble_show_reasoning),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    AnimatedVisibility(
                        visible = reasoningExpanded,
                        enter = expandVertically(),
                        exit = shrinkVertically()
                    ) {
                        Surface(
                            color = Color.Transparent,
                            modifier = Modifier.padding(start = 16.dp)
                        ) {
                            SelectionContainer {
                                MarkdownText(
                                    text = message.reasoning,
                                    baseColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 16f,
                                    modifier = Modifier
                                        .padding(vertical = 4.dp),
                                    fontStyle = FontStyle.Italic,
                                    codeTheme = codeTheme,
                                    codeFontScale = codeFontScale,
                                    isStreaming = isStreaming
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }

                // Collapsible tool-call audit cards (Claude/ChatGPT style): collapsed by default,
                // tap to inspect every tool name, arguments summary, and output.
                if (!isUser && message.toolCalls.isNotEmpty()) {
                    ToolCallsCollapsibleCard(toolCalls = message.toolCalls)
                    Spacer(Modifier.height(6.dp))
                }

                // PERF-03: extracted subcomposable. Decoding images lives in
                // its own remember(dataUrl) scope so streaming-text recomposition
                // doesn't churn the image bitmaps.
                // Both roles: user attachments and locally generated images.
                if (message.imageUris.isNotEmpty()) {
                    MessageImageStack(
                        imageUris = message.imageUris,
                        onRemixImage = onRemixImage,
                    )
                }

                // Phase 68 (VMSG-06): own-voice bubble player row — after
                // images, above the caption Text so Phase 69 transcript
                // captions slot underneath without re-layout. Players ONLY
                // on own (USER) sent bubbles; received/model-side audio is
                // future VF-03, out of scope.
                if (isUser && message.audioPath != null) {
                    VoicePlayerRow(
                        durationMs = message.audioDurationMs,
                        isPlaying = isVoicePlaying,
                        positionMs = voicePositionMs,
                        fileMissing = voiceFileMissing,
                        onPlay = onPlayVoice,
                        onPause = onPauseVoice,
                        onSeek = onSeekVoice,
                    )
                    // Phase 69 Plan 02 (VMSG-07): transcript caption
                    // UNDERNEATH the player row (Phase 68 chrome untouched —
                    // player above, caption below). NULL/blank renders the
                    // honest duration-only fallback (never empty, never a
                    // fake transcript). Missing-file rows stay caption-free;
                    // assistant bubbles never reach this branch (isUser).
                    if (!voiceFileMissing) {
                        Spacer(Modifier.height(4.dp))
                        VoiceTranscriptCaption(
                            transcript = transcript ?: message.transcript,
                            durationMs = message.audioDurationMs,
                            messageKey = message.id,
                        )
                    }
                } else if (!isUser && message.audioPath != null) {
                    val isMusicClip = message.audioPath.contains("/musicgen/")
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = stringResource(
                                        if (isMusicClip) R.string.creative_badge_music else R.string.creative_badge_voice
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f),
                                )
                                if (!voiceFileMissing) {
                                    val shareCtx = LocalContext.current
                                    val shareChooserTitle = stringResource(R.string.creative_share_audio)
                                    IconButton(
                                        onClick = {
                                            runCatching {
                                                val wavFile = File(message.audioPath)
                                                val uri = FileProvider.getUriForFile(
                                                    shareCtx,
                                                    "${shareCtx.packageName}.fileprovider",
                                                    wavFile,
                                                )
                                                val send = Intent(Intent.ACTION_SEND).apply {
                                                    type = "audio/wav"
                                                    putExtra(Intent.EXTRA_STREAM, uri)
                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                                shareCtx.startActivity(Intent.createChooser(send, shareChooserTitle))
                                            }
                                        },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.Share,
                                            contentDescription = shareChooserTitle,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                            VoicePlayerRow(
                                durationMs = message.audioDurationMs,
                                isPlaying = isVoicePlaying,
                                positionMs = voicePositionMs,
                                fileMissing = voiceFileMissing,
                                onPlay = onPlayVoice,
                                onPause = onPauseVoice,
                                onSeek = onSeekVoice,
                            )
                        }
                    }
                }

                if (message.content.isNotBlank()) {
                    if (!isUser) {
                        val (imageCaption, imagePrompt) = remember(message.content, message.imageUris.isNotEmpty()) {
                            if (message.imageUris.isNotEmpty()) splitGeneratedImageCaption(message.content)
                            else message.content to null
                        }
                        if (imagePrompt != null) {
                            var showPrompt by remember(message.id) { mutableStateOf(false) }
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = imageCaption,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = { showPrompt = !showPrompt },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier.height(30.dp),
                                    ) {
                                        Text(
                                            text = stringResource(
                                                if (showPrompt) R.string.image_hide_prompt else R.string.image_view_prompt
                                            ),
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                    }
                                }
                                AnimatedVisibility(
                                    visible = showPrompt,
                                    enter = expandVertically(),
                                    exit = shrinkVertically(),
                                ) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                    ) {
                                        SelectionContainer {
                                            Text(
                                                text = imagePrompt,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(10.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            SelectionContainer {
                                MarkdownText(
                                    text = message.content + if (isStreaming) "▌" else "",
                                    baseColor = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 16f,
                                    modifier = Modifier.fillMaxWidth(),
                                    codeTheme = codeTheme,
                                    codeFontScale = codeFontScale,
                                    isStreaming = isStreaming,
                                    onCitationClick = citationClick,
                                )
                            }
                        }
                    } else {
                        SelectionContainer {
                            Text(
                                text = message.content + if (isStreaming) "▌" else "",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        // Quick-task (DDG-default + sources carousel): clickable numbered
        // Fuentes render as a horizontal carousel of 272dp compact cards in
        // fetch-block order covering all N sources (ok + omitida from
        // hydrated details). Ok cards open the SourcePreviewSheet on body
        // tap (thumb tap fires the guarded browser intent); omitida rows
        // render struck/disabled below the carousel with no preview so no
        // source is silently dropped. Zero ok sources renders no block at
        // all (unchanged Phase 50 behavior).
        // Quick-task (all-sources sheet): ephemeral open flag only — never
        // the hydrated data, same discipline as previewSource above.
        var showAllSources by remember { mutableStateOf(false) }
        // Quick-task (phase53-trio): the block renders whenever rows exist
        // — all-omitida turns show struck rows + count instead of hiding
        // (honesty: no silently dropped sources). Title + carousel only
        // when ok rows exist; struck omitida rows keep their existing
        // language in both variants.
        if (fuentesVisible(fuenteList, isUser)) {
            if (omitidaOnly(fuenteList)) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.fuentes_all_skipped_fmt, fuenteList.size),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
            Spacer(Modifier.height(4.dp))
            // Quick-task (all-sources sheet): title + trailing "View all
            // sources" icon on the same row. The icon renders only when
            // ≥2 sources exist (single source needs no drawer).
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.sources_title),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (shouldShowViewAll(fuenteList)) {
                    IconButton(onClick = { showAllSources = true }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.List,
                            contentDescription = stringResource(R.string.cd_view_all_sources),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            // Clickable ok items first (carousel); [N] numbering stays in
            // fetch-block order so cards match the fused Source [N] block
            // and the answer-text citations.
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(
                    items = fuenteList.mapIndexedNotNull { index, item ->
                        if (item.clickable) index to item else null
                    },
                    key = { (_, item) -> item.number },
                ) { (index, item) ->
                    // Ok sources render compact carousel cards reusing the
                    // OgSourceCard pieces; tap body opens the sheet, thumb
                    // fires the guarded browser intent.
                    val cardSource = if (sourceDetails.isNotEmpty()) {
                        previewForTap(sourceDetails, index)
                    } else {
                        // Legacy ok-only rows predate hydrated details:
                        // text-only card (title falls back to host); tap
                        // opens the sheet with the empty-extract copy and
                        // the browser button available.
                        GroundedSource(url = item.url)
                    } ?: return@items
                    CompactSourceCard(
                        source = cardSource,
                        number = item.number,
                        onPreview = {
                            previewSource = cardSource
                            previewNumber = item.number
                        },
                        onOpenBrowser = { url -> openUrlInBrowser(context, url) },
                    )
                }
            }
            }
            // Omitida rows stay as struck text below the carousel (and as
            // the full honesty block on all-omitida turns).
            fuenteList.filter { !it.clickable }.forEach { item ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.fuente_skipped_fmt, item.number, item.url),
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textDecoration = TextDecoration.LineThrough,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                )
            }
        }
        // Quick-task (image-grid): image results grid below the Fuentes
        // carousel on image-intent turns. Ephemeral render-only state
        // (message.groundedImages) — tap opens the modal + gallery
        // download. Empty on non-intent turns: renders nothing.
        if (!isUser && message.groundedImages.isNotEmpty()) {
            GroundedImageGrid(images = message.groundedImages)
        }
        // Sheet host: tap an ok item sets previewSource, dismiss nulls it.
        // Reads the sheet props from local state resolved above — zero I/O.
        val currentPreview = previewSource
        if (currentPreview != null) {
            SourcePreviewSheet(
                source = currentPreview,
                number = previewNumber,
                onDismiss = { previewSource = null },
                onOpenBrowser = { url ->
                    // T-53-09/T-53-10 + T-58-08: single guarded gate in
                    // BrowserIntents; dismiss the sheet only when the
                    // browser intent actually launched.
                    if (openUrlInBrowser(context, url)) {
                        previewSource = null
                    }
                }
            )
        }
        // Quick-task (all-sources sheet): host next to the single-source
        // sheet above. Sources mirror the carousel's resolution so row
        // numbering matches fetch-block order: hydrated details when
        // present (omitida rows pass through for struck rendering),
        // legacy text-only rows otherwise. Dismiss-only-on-launch, same
        // as the single-source sheet. Drawer rows are the same
        // CompactSourceCard as the carousel (full-width): card tap opens
        // the preview sheet (drawer dismissed first — no stacked sheets),
        // thumb tap fires the guarded browser intent.
        if (showAllSources) {
            val allSheetSources = if (sourceDetails.isNotEmpty()) {
                sourceDetails
            } else {
                fuenteList.map { item -> GroundedSource(url = item.url) }
            }
            AllSourcesSheet(
                sources = allSheetSources,
                onDismiss = { showAllSources = false },
                onOpenBrowser = { url ->
                    if (openUrlInBrowser(context, url)) {
                        showAllSources = false
                    }
                },
                onPreview = { src, n ->
                    showAllSources = false
                    previewSource = src
                    previewNumber = n
                },
            )
        }

        val actionScope = rememberCoroutineScope()
        var copiedRecently by remember(message.id) { mutableStateOf(false) }

        // User message actions: Copy + Edit
        if (isUser && !isStreaming && (message.content.isNotBlank() || onEdit != null)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (message.content.isNotBlank()) {
                    IconButton(
                        onClick = {
                            clipboardManager.setText(AnnotatedString(message.content))
                            copiedRecently = true
                            actionScope.launch {
                                delay(1500)
                                copiedRecently = false
                            }
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = if (copiedRecently) Icons.Filled.Check else Icons.Filled.ContentCopy,
                            contentDescription = stringResource(R.string.cd_copy_message),
                            tint = if (copiedRecently) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                if (onEdit != null) {
                    IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Filled.Edit,
                            contentDescription = stringResource(R.string.cd_edit_message),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
        // Assistant action bar (ChatGPT / Claude / Gemini style): Copy · Read aloud · Regenerate · Share · Report + stats
        val canSpeak = !isUser && !isStreaming && onToggleSpeak != null && message.content.isNotBlank()
        val hasAssistantText = !isUser && !isStreaming && message.content.isNotBlank()
        if (!isUser && (!message.stats.isNullOrBlank() || hasAssistantText || canSpeak || onRegenerate != null || onReport != null)) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (hasAssistantText) {
                        IconButton(
                            onClick = {
                                clipboardManager.setText(AnnotatedString(message.content))
                                copiedRecently = true
                                actionScope.launch {
                                    delay(1500)
                                    copiedRecently = false
                                }
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = if (copiedRecently) Icons.Filled.Check else Icons.Filled.ContentCopy,
                                contentDescription = stringResource(R.string.cd_copy_message),
                                tint = if (copiedRecently) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                    if (canSpeak) {
                        IconButton(
                            onClick = onToggleSpeak,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = if (isSpeaking) Icons.Filled.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = stringResource(
                                    if (isSpeaking) R.string.cd_stop_reading else R.string.cd_read_aloud
                                ),
                                tint = if (isSpeaking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    if (onRegenerate != null && !isStreaming) {
                        IconButton(onClick = onRegenerate, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = stringResource(R.string.cd_regenerate),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    if (hasAssistantText) {
                        IconButton(
                            onClick = {
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, message.content)
                                }
                                context.startActivity(Intent.createChooser(sendIntent, null))
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                Icons.Filled.Share,
                                contentDescription = stringResource(R.string.cd_share_message),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                    if (onReport != null && !isStreaming) {
                        IconButton(onClick = onReport, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.Outlined.Flag,
                                contentDescription = stringResource(R.string.cd_report_content),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
                if (!message.stats.isNullOrBlank()) {
                    Text(
                        text = message.stats,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        modifier = Modifier.padding(start = 6.dp, bottom = 2.dp)
                    )
                }
            }
        }
    }
}

/**
 * Phase 50 (WEB-06): model-only notice banner. UI-rendered from ephemeral
 * state (never model-generated, never a Snackbar, not dismissible) — scrolls
 * with its message inside MessageBubble.
 *
 * Phase 52 (FETCH-02): renders ONLY on all-fail (the ViewModel never sets
 * a notice on partial grounding). The fetch-failure copy pluralizes when
 * M > 1 attempted URLs died; OFFLINE copy is unchanged (worst-case
 * collapse already resolved upstream).
 */
@Composable
private fun ModelOnlyBanner(
    notice: ModelOnlyNotice,
    totalSources: Int = 1,
    isValidatedOnline: Boolean = false,
    isFetchingWeb: Boolean = false,
    isGenerating: Boolean = false,
    onRetry: () -> Unit = {},
) {
    // Phase 54 (RETRY-01): queued OFFLINE row — existing v2.2 copy + the
    // " En espera." suffix on the same row, plus a trailing-slot Reintentar
    // TextButton gated on validated-online && idle. FETCH_FAILED branch
    // below is byte-identical (OFFLINE-only scope).
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = Icons.Filled.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = when (notice) {
                ModelOnlyNotice.OFFLINE ->
                    stringResource(R.string.bubble_offline_queued)
                ModelOnlyNotice.FETCH_FAILED ->
                    if (totalSources > 1) {
                        stringResource(R.string.bubble_fetch_failed_many)
                    } else {
                        stringResource(R.string.bubble_fetch_failed_one)
                    }
                // Phase 57 (57-02): tools[] rejected by the endpoint —
                // one retry without tools, model-only answer. Copy
                // mirrors ToolCapabilityMatrix.TOOLS_UNSUPPORTED_NOTICE
                // (routing keys on the typed StreamToken.ToolsUnsupported
                // token, never on this string; this branch renders the
                // same words in the banner slot). Ends with the next
                // step — retrying the same endpoint cannot help, so no
                // Retry button (OFFLINE-only gate below untouched).
                ModelOnlyNotice.TOOLS_UNSUPPORTED ->
                    stringResource(R.string.bubble_tools_unsupported)
            },
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f, fill = false)
        )
        // WR-03: hidden while a retry fetch is in flight AND while
        // inference is streaming — mirrors the retryGrounding VM guard
        // so the button is never visible-but-dead.
        if (notice == ModelOnlyNotice.OFFLINE && isValidatedOnline && !isFetchingWeb && !isGenerating) {
            val retryHint = stringResource(R.string.bubble_retry_hint)
            TextButton(
                onClick = onRetry,
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .semantics {
                        contentDescription = retryHint
                    }
            ) {
                Text(
                    text = stringResource(R.string.bubble_retry),
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

/**
 * Phase 49 (DEL-01): collapsed transcript row for a completed tool call
 * (role:tool), mirroring the Thinking panel above byte-for-byte in styling.
 * Collapsed by default; expanded shows the truncated result (~200 chars).
 * Malformed payloads render as plain muted text without crashing history load.
 */
@Composable
fun ToolResultRow(
    content: String,
    codeTheme: SyntaxTheme = SyntaxTheme.MONOKAI,
    codeFontScale: Float = 1.0f,
) {
    val (toolId, summary) = remember(content) { parseToolRow(content) }
    var expanded by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .clickable { expanded = !expanded }
                .padding(vertical = 4.dp)
                .semanticsForToolResult(toolId, expanded),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = formatToolTranscriptHeader(toolId),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = if (expanded) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(),
            exit = shrinkVertically()
        ) {
            Surface(
                color = Color.Transparent,
                modifier = Modifier.padding(start = 16.dp)
            ) {
                SelectionContainer {
                    MarkdownText(
                        text = truncateToolSummary(summary),
                        baseColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 4.dp),
                        fontStyle = FontStyle.Italic,
                        codeTheme = codeTheme,
                        codeFontScale = codeFontScale
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

private fun Modifier.semanticsForToolResult(toolId: String, expanded: Boolean): Modifier =
    this.then(
        Modifier.semantics {
            contentDescription = formatToolTranscriptA11y(toolId, expanded)
        }
    )

/**
 * Phase 49 (DEL-01): read-only legacy transcript header. The `"Used {Display}"`
 * header renders, never stored, so history reload shows the collapsed rows.
 */
private const val TOOL_TRANSCRIPT_TEMPLATE = "Used {Display}"
private const val TOOL_TRANSCRIPT_A11Y_TEMPLATE = "Tool result from {display}, {state}, tap to toggle"

private fun formatToolTranscriptHeader(toolId: String): String =
    TOOL_TRANSCRIPT_TEMPLATE.replace("{Display}", toolDisplayNameCapitalized(toolId))

private fun formatToolTranscriptA11y(toolId: String, expanded: Boolean): String =
    TOOL_TRANSCRIPT_A11Y_TEMPLATE
        .replace("{display}", toolDisplayName(toolId))
        .replace("{state}", if (expanded) "expanded" else "collapsed")

/** Truncated results cap at ~200 chars + "…". */
private fun truncateToolSummary(text: String, maxChars: Int = 200): String =
    if (text.length <= maxChars) text else text.take(maxChars) + "…"

/**
 * Bounded in-memory decode for base64 data-URL images (Play bitmap-memory
 * warning). Bounds-first pass + power-of-2 `inSampleSize` caps the decoded
 * bitmap at [MAX_MESSAGE_IMAGE_DIMENSION_PX] on the long edge, so a
 * multi-megapixel camera photo attached to a message can never OOM the
 * transcript. Null on any failure (caller renders nothing, as before).
 */
private const val MAX_MESSAGE_IMAGE_DIMENSION_PX = 1024

private fun decodeSampledBitmap(bytes: ByteArray, maxDimension: Int): android.graphics.Bitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    } catch (_: Exception) { null }
}

/**
 * Splits a generated-image assistant message into its clean display caption
 * and the optional technical prompt block (`Prompt: ...`) so the prompt stays
 * collapsed behind a "View prompt" toggle by default while preserving the full
 * persisted content for Regenerate and follow-up chat context.
 */
internal fun splitGeneratedImageCaption(content: String): Pair<String, String?> {
    val marker = "\n\nPrompt: "
    val idx = content.indexOf(marker)
    if (idx >= 0) {
        val caption = content.substring(0, idx).trim()
        val prompt = content.substring(idx + marker.length).trim()
        if (caption.isNotEmpty() && prompt.isNotEmpty()) return caption to prompt
    }
    val singleMarker = "\nPrompt: "
    val idx2 = content.indexOf(singleMarker)
    if (idx2 >= 0) {
        val caption = content.substring(0, idx2).trim()
        val prompt = content.substring(idx2 + singleMarker.length).trim()
        if (caption.isNotEmpty() && prompt.isNotEmpty()) return caption to prompt
    }
    return content to null
}

@Composable
private fun MessageImageStack(
    imageUris: List<String>,
    onRemixImage: ((Uri) -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        imageUris.forEach { dataUrl ->
            var showFullImage by remember { mutableStateOf(false) }
            val bitmap by produceState<Bitmap?>(initialValue = null, dataUrl) {
                value = withContext(Dispatchers.Default) {
                    try {
                        val base64 = dataUrl.substringAfter("base64,")
                        val bytes = Base64.decode(base64, Base64.DEFAULT)
                        decodeSampledBitmap(bytes, MAX_MESSAGE_IMAGE_DIMENSION_PX)
                    } catch (_: Exception) {
                        null
                    }
                }
            }
            if (showFullImage && bitmap != null) {
                FullscreenImageViewer(
                    bitmap = bitmap!!,
                    onDismiss = { showFullImage = false },
                    onRemix = if (onRemixImage != null) {
                        { uri ->
                            showFullImage = false
                            onRemixImage(uri)
                        }
                    } else null,
                )
            }
            bitmap?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = stringResource(R.string.cd_image_tap_enlarge),
                    // Whole picture, never cropped: square images (generated
                    // ones) get a square box, others keep their aspect.
                    modifier = Modifier
                        .fillMaxWidth(if (it.width == it.height) 0.85f else 1f)
                        .heightIn(max = 360.dp)
                        .aspectRatio(it.width.toFloat() / it.height.coerceAtLeast(1), matchHeightConstraintsFirst = true)
                        .clip(MaterialTheme.shapes.medium)
                        .clickable { showFullImage = true },
                    contentScale = ContentScale.Fit
                )
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun FullscreenImageViewer(
    bitmap: Bitmap,
    onDismiss: () -> Unit,
    onRemix: ((Uri) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val savedMsg = stringResource(R.string.image_saved_gallery)
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.96f))
                .systemBarsPadding(),
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = stringResource(R.string.cd_full_image),
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextScale = (scale * zoom).coerceIn(1f, 4f)
                            scale = nextScale
                            offset = if (nextScale > 1f) offset + pan else Offset.Zero
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (scale > 1.05f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    scale = 2.2f
                                }
                            },
                        )
                    }
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y,
                    ),
            )

            // Top-right close button
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp)
                    .size(44.dp)
                    .background(Color.White.copy(alpha = 0.14f), CircleShape),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.cd_close),
                    tint = Color.White,
                )
            }

            // Bottom floating glass action bar: Save · Share · Remix
            Surface(
                color = Color(0xFF1F1F23).copy(alpha = 0.92f),
                shape = RoundedCornerShape(28.dp),
                tonalElevation = 4.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 20.dp, vertical = 20.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    TextButton(
                        onClick = {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) { saveBitmapToGallery(context, bitmap) }
                                if (ok) Toast.makeText(context, savedMsg, Toast.LENGTH_SHORT).show()
                            }
                        },
                    ) {
                        Icon(
                            Icons.Filled.Download,
                            contentDescription = stringResource(R.string.cd_save_image),
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.image_save_gallery), color = Color.White)
                    }
                    TextButton(
                        onClick = {
                            scope.launch {
                                val uri = withContext(Dispatchers.IO) { writeBitmapToShareCache(context, bitmap) }
                                if (uri != null) {
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = "image/png"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        clipData = android.content.ClipData.newRawUri(null, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(intent, null))
                                }
                            }
                        },
                    ) {
                        Icon(
                            Icons.Filled.Share,
                            contentDescription = stringResource(R.string.cd_share_image),
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.image_share_action), color = Color.White)
                    }
                    if (onRemix != null) {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    val uri = withContext(Dispatchers.IO) { writeBitmapToShareCache(context, bitmap) }
                                    if (uri != null) onRemix(uri)
                                }
                            },
                        ) {
                            Icon(
                                Icons.Filled.AutoAwesome,
                                contentDescription = stringResource(R.string.cd_remix_image),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.image_remix_action), color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

private fun saveBitmapToGallery(context: Context, bitmap: Bitmap): Boolean {
    return try {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "warped_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Warped")
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return false
        context.contentResolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        true
    } catch (_: Exception) {
        false
    }
}

private fun writeBitmapToShareCache(context: Context, bitmap: Bitmap): Uri? {
    return try {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        // Keep cache small by trimming older temp files
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(10)?.forEach { it.delete() }
        val file = File(dir, "warped_${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    } catch (_: Exception) {
        null
    }
}

/**
 * Phase 68 (VMSG-06): own-voice bubble player row. Renders inside the exact
 * same user-bubble chrome (container, shape, padding untouched).
 *
 * Duration convention (locked, same as the draft card): the readout is
 * ALWAYS the total m:ss — live position shows only as progress fill
 * (kept across pause for one-tap resume, clamped 0..1 against absurd
 * stored durations).
 * A missing file renders the informational unavailable row in the same
 * chrome — onSurfaceVariant icon + text, no play button, never error-red,
 * never a silent drop, never a crash.
 */
@Composable
fun VoicePlayerRow(
    durationMs: Long,
    isPlaying: Boolean,
    positionMs: Int,
    fileMissing: Boolean,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    modifier: Modifier = Modifier,
    onSeek: (Int) -> Unit = {},
) {
    if (fileMissing) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.AutoMirrored.Filled.VolumeOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.voice_msg_clip_unavailable),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    val totalSec = (durationMs / 1000).toInt().coerceAtLeast(0)
    // Draft-card parity: row-level TalkBack state so the bubble announces
    // play state without focusing the inner button first.
    val rowState = stringResource(
        if (isPlaying) R.string.voice_msg_pause_message
        else R.string.voice_msg_play_message,
        totalSec / 60,
        totalSec % 60,
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.semantics { stateDescription = rowState },
    ) {
        IconButton(
            onClick = { if (isPlaying) onPause() else onPlay() },
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                stringResource(
                    if (isPlaying) R.string.voice_msg_pause_message
                    else R.string.voice_msg_play_message,
                    totalSec / 60,
                    totalSec % 60,
                ),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
        }
        Spacer(Modifier.width(4.dp))
        // Scrubbable progress: tap jumps, horizontal drag previews and
        // seeks on release. The touch target (28dp box) is taller than
        // the bar visual so a finger lands it easily; the bar itself
        // keeps the LinearProgressIndicator look. While scrubbing, the
        // preview fraction wins over the polled position; release hands
        // the absolute ms to the VM (which also refreshes its flow, so
        // the bar never snaps back).
        var barWidthPx by remember { mutableIntStateOf(1) }
        var scrubFraction by remember { mutableStateOf<Float?>(null) }
        val baseFraction = if (durationMs > 0) {
            (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
        } else {
            0f
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .height(28.dp)
                .onSizeChanged { barWidthPx = it.width.coerceAtLeast(1) },
            contentAlignment = Alignment.CenterStart,
        ) {
            LinearProgressIndicator(
                progress = { scrubFraction ?: baseFraction },
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            )
            Spacer(
                Modifier
                    .matchParentSize()
                    .pointerInput(durationMs) {
                        detectTapGestures { offset ->
                            val fraction = (offset.x / size.width).coerceIn(0f, 1f)
                            onSeek((fraction * durationMs).toInt())
                        }
                    }
                    .pointerInput(durationMs) {
                        var dragX = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { offset -> dragX = offset.x },
                            onDragCancel = { scrubFraction = null },
                            onDragEnd = {
                                scrubFraction?.let { onSeek((it * durationMs).toInt()) }
                                scrubFraction = null
                            },
                        ) { _, dragAmount ->
                            dragX += dragAmount
                            scrubFraction = (dragX / barWidthPx).coerceIn(0f, 1f)
                        }
                    }
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            "%d:%02d".format(totalSec / 60, totalSec % 60),
            style = MaterialTheme.typography.labelLarge.copy(
                fontFeatureSettings = "tnum"
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Phase 69 Plan 02 (VMSG-07): own-voice bubble transcript caption. Label
 * 14sp in onSurfaceVariant (the existing duration-readout convention):
 * non-blank transcripts cap at 2 lines with ellipsis plus a
 * primary-tinted expand/collapse affordance shown ONLY when the text
 * exceeds 2 lines (latched from onTextLayout overflow — expanded text
 * never overflows, so a plain read would hide the collapse affordance). NULL/blank
 * renders nothing (the row's m:ss readout already covers duration).
 *
 * Expansion state is plain remember keyed by message id — rotation resets
 * to collapsed, acceptable per UI-SPEC.
 */
@Composable
private fun VoiceTranscriptCaption(
    transcript: String?,
    durationMs: Long,
    messageKey: String,
) {
    // No transcript → no caption line. The player row already shows the
    // total m:ss readout, so the old duration-only fallback
    // ("0:07 voice message") was redundant — removed per design. Real
    // transcripts still render below.
    if (transcript.isNullOrBlank()) return
    var expanded by remember(messageKey) { mutableStateOf(false) }
    var overflowed by remember(messageKey) { mutableStateOf(false) }
    Text(
        text = transcript,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = if (expanded) Int.MAX_VALUE else 2,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { layout ->
            if (layout.hasVisualOverflow) overflowed = true
        },
    )
    if (overflowed) {
        val toggleStateDescription = stringResource(
            if (expanded) R.string.voice_msg_transcript_expanded
            else R.string.voice_msg_transcript_collapsed
        )
        TextButton(
            onClick = { expanded = !expanded },
            modifier = Modifier.sizeIn(minHeight = 48.dp).semantics {
                stateDescription = toggleStateDescription
            },
            contentPadding = PaddingValues(0.dp),
        ) {
            Text(
                text = stringResource(
                    if (expanded) R.string.voice_msg_show_less
                    else R.string.voice_msg_show_more
                ),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun ToolCallsCollapsibleCard(
    toolCalls: List<com.warped.domain.model.ToolCallRecord>,
) {
    var expanded by remember(toolCalls) { mutableStateOf(false) }
    val distinctNames = remember(toolCalls) {
        toolCalls.map { it.toolName }.distinct().take(3).joinToString(", ")
    }
    val headerLabel = if (toolCalls.size == 1) {
        "Usó 1 herramienta · $distinctNames"
    } else {
        "Usó ${toolCalls.size} herramientas · $distinctNames"
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.Build,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = headerLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(),
                exit = shrinkVertically(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    toolCalls.forEach { call ->
                        Surface(
                            color = if (call.failed) {
                                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer
                            },
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = call.displayTitle.ifBlank { call.toolName },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (call.failed) {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                )
                                if (call.argumentsSummary.isNotBlank()) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = call.argumentsSummary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (call.resultSummary.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = call.resultSummary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
