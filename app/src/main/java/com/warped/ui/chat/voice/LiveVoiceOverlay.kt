package com.warped.ui.chat.voice

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.SubtitlesOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.warped.R
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

enum class LiveVoicePhase {
    LISTENING,
    THINKING,
    SPEAKING,
    PAUSED,
    IDLE,
}

/** Pure state resolution for Live Voice UI (unit-tested). */
internal fun resolveLiveVoicePhase(
    isPaused: Boolean,
    isGenerating: Boolean,
    isCreatingImage: Boolean,
    isSpeaking: Boolean,
    isListening: Boolean,
): LiveVoicePhase = when {
    isGenerating || isCreatingImage -> LiveVoicePhase.THINKING
    isSpeaking -> LiveVoicePhase.SPEAKING
    isPaused -> LiveVoicePhase.PAUSED
    isListening -> LiveVoicePhase.LISTENING
    else -> LiveVoicePhase.IDLE
}

/** Formats TTS playback speed cleanly (e.g. 1.0 -> "1.0", 1.15 -> "1.15"). */
internal fun formatLiveSpeechRate(rate: Float): String {
    val hundredths = kotlin.math.round(rate * 100f).toInt()
    return if (hundredths % 10 == 0) {
        String.format(Locale.US, "%.1f", hundredths / 100f)
    } else {
        String.format(Locale.US, "%.2f", hundredths / 100f)
    }
}

/**
 * Full-screen immersive Live Voice canvas (ChatGPT Voice / Gemini Live / Claude Voice style):
 * - Reactive animated orb driven by real microphone RMS + distinct Thinking / Speaking / Paused states
 * - Tap orb to interrupt (barge-in), send immediately, or resume
 * - Toggleable live captions showing user's partial words & streaming AI response
 * - 1-tap Minimize into [LiveVoiceMiniBar] over the chat to save space & view code/images
 * - 4-button ergonomic dock: Mute/Unmute · Speed (0.9x..1.5x) · View Chat · End Live
 */
@Composable
fun LiveVoiceFullScreen(
    modelName: String?,
    phase: LiveVoicePhase,
    isCreatingImage: Boolean,
    rmsLevel: Float,
    speechRate: Float,
    liveUserText: String,
    liveAssistantText: String,
    lastTurnHasImage: Boolean,
    errorMessage: String? = null,
    onDismissError: () -> Unit = {},
    onPickModel: () -> Unit = {},
    onMinimize: () -> Unit,
    onTogglePause: () -> Unit,
    onInterrupt: () -> Unit,
    onCommitNow: () -> Unit,
    onCycleSpeed: () -> Unit,
    onEndSession: () -> Unit,
) {
    var showCaptions by rememberSaveable { mutableStateOf(true) }
    var elapsedSec by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            elapsedSec++
        }
    }

    val primaryAccent = MaterialTheme.colorScheme.primary
    val orbAccent by animateColorAsState(
        targetValue = when (phase) {
            LiveVoicePhase.LISTENING -> primaryAccent
            LiveVoicePhase.THINKING -> Color(0xFF7C8BFF)
            LiveVoicePhase.SPEAKING -> Color(0xFF34D399)
            LiveVoicePhase.PAUSED -> Color(0xFF6B7280)
            LiveVoicePhase.IDLE -> primaryAccent.copy(alpha = 0.7f)
        },
        animationSpec = tween(420),
        label = "orbAccent",
    )

    val handleOrbTap: () -> Unit = {
        when (phase) {
            LiveVoicePhase.SPEAKING, LiveVoicePhase.THINKING -> onInterrupt()
            LiveVoicePhase.PAUSED, LiveVoicePhase.IDLE -> onTogglePause()
            LiveVoicePhase.LISTENING -> {
                if (liveUserText.isNotBlank()) onCommitNow() else onTogglePause()
            }
        }
    }

    Dialog(
        onDismissRequest = onMinimize,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        BackHandler(onBack = onMinimize)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF0C0C0F),
                            Color(0xFF101015),
                            Color(0xFF0A0A0D),
                        )
                    )
                )
                .systemBarsPadding(),
        ) {
            // Subtle atmospheric aura glow behind the orb
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            orbAccent.copy(alpha = 0.22f),
                            orbAccent.copy(alpha = 0.06f),
                            Color.Transparent,
                        ),
                        center = Offset(size.width / 2f, size.height * 0.42f),
                        radius = size.minDimension * 0.62f,
                    ),
                    center = Offset(size.width / 2f, size.height * 0.42f),
                    radius = size.minDimension * 0.62f,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 1. Minimal Top Bar: Minimize · Live Pill + Timer · Captions Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(
                        onClick = onMinimize,
                        modifier = Modifier
                            .size(42.dp)
                            .background(Color.White.copy(alpha = 0.08f), CircleShape),
                    ) {
                        Icon(
                            Icons.Filled.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.cd_live_minimize),
                            tint = Color.White,
                        )
                    }

                    Surface(
                        onClick = onPickModel,
                        shape = RoundedCornerShape(20.dp),
                        color = Color.White.copy(alpha = 0.08f),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Icon(
                                Icons.Filled.Circle,
                                contentDescription = null,
                                tint = orbAccent,
                                modifier = Modifier.size(8.dp),
                            )
                            Text(
                                text = buildString {
                                    append(stringResource(R.string.live_voice_badge))
                                    append(" · ")
                                    append(modelName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.select_model))
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.92f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Text(
                                text = String.format(Locale.US, "%02d:%02d", elapsedSec / 60, elapsedSec % 60),
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = Color.White.copy(alpha = 0.6f),
                            )
                        }
                    }

                    IconButton(
                        onClick = { showCaptions = !showCaptions },
                        modifier = Modifier
                            .size(42.dp)
                            .background(
                                if (showCaptions) orbAccent.copy(alpha = 0.22f)
                                else Color.White.copy(alpha = 0.08f),
                                CircleShape,
                            ),
                    ) {
                        Icon(
                            imageVector = if (showCaptions) Icons.Filled.Subtitles else Icons.Outlined.SubtitlesOff,
                            contentDescription = stringResource(R.string.cd_live_captions),
                            tint = if (showCaptions) Color.White else Color.White.copy(alpha = 0.6f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                // 2. Center Reactive Organic Orb + Status
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    LiveVoiceOrb(
                        phase = phase,
                        rmsLevel = rmsLevel,
                        accentColor = orbAccent,
                        onClick = handleOrbTap,
                        modifier = Modifier.size(216.dp),
                    )

                    Spacer(Modifier.height(18.dp))

                    val statusText = when {
                        phase == LiveVoicePhase.THINKING && isCreatingImage ->
                            stringResource(R.string.live_voice_creating_image)
                        phase == LiveVoicePhase.THINKING ->
                            stringResource(R.string.live_voice_thinking)
                        phase == LiveVoicePhase.SPEAKING ->
                            stringResource(R.string.live_voice_speaking)
                        phase == LiveVoicePhase.PAUSED ->
                            stringResource(R.string.live_voice_paused)
                        phase == LiveVoicePhase.LISTENING ->
                            stringResource(R.string.live_voice_listening)
                        else ->
                            stringResource(R.string.live_voice_ready)
                    }
                    val hintText = when (phase) {
                        LiveVoicePhase.LISTENING -> if (liveUserText.isNotBlank()) {
                            stringResource(R.string.live_voice_hint_listening_commit)
                        } else {
                            stringResource(R.string.live_voice_hint_listening)
                        }
                        LiveVoicePhase.THINKING -> stringResource(R.string.live_voice_hint_thinking)
                        LiveVoicePhase.SPEAKING -> stringResource(R.string.live_voice_hint_speaking)
                        LiveVoicePhase.PAUSED, LiveVoicePhase.IDLE -> stringResource(R.string.live_voice_hint_paused)
                    }

                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = hintText,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.62f),
                        textAlign = TextAlign.Center,
                    )
                }

                // Visible error card inside Live Voice (never hidden behind Dialog)
                if (!errorMessage.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF451A1D),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                        ) {
                            Icon(
                                Icons.Filled.Warning,
                                contentDescription = null,
                                tint = Color(0xFFFFB4AB),
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFFFDAD6),
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = onDismissError, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.dismiss),
                                    tint = Color(0xFFFFDAD6),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }

                // 3. Toggleable Live Captions Card (Claude Voice / ChatGPT Live Captions)
                val hasCaptionContent = liveUserText.isNotBlank() || liveAssistantText.isNotBlank() || lastTurnHasImage
                AnimatedVisibility(
                    visible = showCaptions && hasCaptionContent,
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(180)),
                ) {
                    val captionScroll = rememberScrollState()
                    LaunchedEffect(liveAssistantText.length, liveUserText.length) {
                        captionScroll.animateScrollTo(captionScroll.maxValue)
                    }
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = Color.White.copy(alpha = 0.07f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 18.dp)
                            .heightIn(max = 136.dp),
                    ) {
                        Column(
                            modifier = Modifier
                                .verticalScroll(captionScroll)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (liveUserText.isNotBlank()) {
                                Text(
                                    text = "${stringResource(R.string.live_voice_caption_you)}: $liveUserText",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontStyle = FontStyle.Italic,
                                    color = Color.White.copy(alpha = 0.72f),
                                )
                            }
                            if (liveAssistantText.isNotBlank()) {
                                Text(
                                    text = liveAssistantText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.94f),
                                )
                            }
                            if (lastTurnHasImage) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(orbAccent.copy(alpha = 0.2f))
                                        .clickable(onClick = onMinimize)
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                ) {
                                    Icon(
                                        Icons.Outlined.Image,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.live_voice_image_created_hint),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White,
                                    )
                                }
                            }
                        }
                    }
                }

                // 4. Ergonomic 4-Button Bottom Control Dock (ChatGPT Voice / Gemini Live)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Mute / Resume Mic
                    val isMuted = phase == LiveVoicePhase.PAUSED
                    Surface(
                        onClick = onTogglePause,
                        shape = CircleShape,
                        color = if (isMuted) Color.White else Color.White.copy(alpha = 0.14f),
                        modifier = Modifier.size(56.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                                contentDescription = stringResource(
                                    if (isMuted) R.string.cd_live_unmute else R.string.cd_live_mute
                                ),
                                tint = if (isMuted) Color(0xFF111114) else Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }

                    // Voice Speed pill (0.9x .. 1.5x)
                    Surface(
                        onClick = onCycleSpeed,
                        shape = RoundedCornerShape(24.dp),
                        color = Color.White.copy(alpha = 0.14f),
                        modifier = Modifier.height(48.dp),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.live_voice_speed_fmt, formatLiveSpeechRate(speechRate)),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                            )
                        }
                    }

                    // View Chat (Minimize to compact bar)
                    Surface(
                        onClick = onMinimize,
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.14f),
                        modifier = Modifier.size(52.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.AutoMirrored.Filled.Chat,
                                contentDescription = stringResource(R.string.cd_live_minimize),
                                tint = Color.White,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }

                    // End Live Session
                    Surface(
                        onClick = onEndSession,
                        shape = CircleShape,
                        color = Color(0xFFE5484D),
                        modifier = Modifier.size(56.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.cd_live_end),
                                tint = Color.White,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Space-saving Docked Live Mini-Bar right above the chat composer:
 * lets the user read chat replies, scroll code, and view generated images
 * while keeping full 1-tap control of the live voice conversation.
 */
@Composable
fun LiveVoiceMiniBar(
    phase: LiveVoicePhase,
    isCreatingImage: Boolean,
    rmsLevel: Float,
    liveUserText: String,
    onExpand: () -> Unit,
    onTogglePause: () -> Unit,
    onInterrupt: () -> Unit,
    onEndSession: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val primaryAccent = MaterialTheme.colorScheme.primary
    val accentColor by animateColorAsState(
        targetValue = when (phase) {
            LiveVoicePhase.LISTENING -> primaryAccent
            LiveVoicePhase.THINKING -> Color(0xFF7C8BFF)
            LiveVoicePhase.SPEAKING -> Color(0xFF34D399)
            LiveVoicePhase.PAUSED -> MaterialTheme.colorScheme.outline
            LiveVoicePhase.IDLE -> primaryAccent.copy(alpha = 0.7f)
        },
        animationSpec = tween(300),
        label = "miniAccent",
    )

    val label = when {
        phase == LiveVoicePhase.LISTENING && liveUserText.isNotBlank() -> liveUserText
        phase == LiveVoicePhase.THINKING && isCreatingImage -> stringResource(R.string.live_voice_creating_image)
        phase == LiveVoicePhase.THINKING -> stringResource(R.string.live_voice_thinking)
        phase == LiveVoicePhase.SPEAKING -> stringResource(R.string.live_voice_speaking)
        phase == LiveVoicePhase.PAUSED -> stringResource(R.string.live_voice_paused)
        phase == LiveVoicePhase.LISTENING -> stringResource(R.string.live_voice_listening)
        else -> stringResource(R.string.live_voice_ready)
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp,
        shadowElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onExpand)
                .padding(start = 14.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
        ) {
            MiniWaveformIndicator(
                phase = phase,
                rmsLevel = rmsLevel,
                color = accentColor,
                modifier = Modifier.size(width = 24.dp, height = 20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${stringResource(R.string.live_voice_badge)} · $label",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (phase == LiveVoicePhase.SPEAKING || phase == LiveVoicePhase.THINKING) {
                IconButton(onClick = onInterrupt, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Filled.Stop,
                        contentDescription = stringResource(R.string.cd_live_interrupt),
                        tint = accentColor,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
            IconButton(onClick = onTogglePause, modifier = Modifier.size(36.dp)) {
                val isPaused = phase == LiveVoicePhase.PAUSED
                Icon(
                    imageVector = if (isPaused) Icons.Filled.MicOff else Icons.Filled.Mic,
                    contentDescription = stringResource(
                        if (isPaused) R.string.cd_live_unmute else R.string.cd_live_mute
                    ),
                    tint = if (isPaused) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp),
                )
            }
            IconButton(onClick = onExpand, modifier = Modifier.size(34.dp)) {
                Icon(
                    Icons.Filled.OpenInFull,
                    contentDescription = stringResource(R.string.cd_live_expand),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp),
                )
            }
            IconButton(onClick = onEndSession, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(R.string.cd_live_end),
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}

@Composable
private fun LiveVoiceOrb(
    phase: LiveVoicePhase,
    rmsLevel: Float,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val smoothRms by animateFloatAsState(
        targetValue = if (phase == LiveVoicePhase.LISTENING) rmsLevel.coerceIn(0f, 1f) else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "smoothRms",
    )
    val infinite = rememberInfiniteTransition(label = "orbInfinite")
    val wavePhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "wavePhase",
    )
    val spinAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "spinAngle",
    )
    val breathe by infinite.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Reverse),
        label = "breathe",
    )

    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier.clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val baseR = size.minDimension * 0.30f
            val activeScale = when (phase) {
                LiveVoicePhase.LISTENING -> 1f + smoothRms * 0.24f + (breathe - 1f) * 0.35f
                LiveVoicePhase.SPEAKING -> breathe
                LiveVoicePhase.THINKING -> 0.98f + (breathe - 1f) * 0.4f
                LiveVoicePhase.PAUSED, LiveVoicePhase.IDLE -> 0.92f
            }
            val coreR = baseR * activeScale

            // Outer soft halo rings
            drawCircle(
                color = accentColor.copy(alpha = if (phase == LiveVoicePhase.PAUSED) 0.08f else 0.16f),
                radius = coreR * 1.48f,
                center = Offset(cx, cy),
            )
            drawCircle(
                color = accentColor.copy(alpha = if (phase == LiveVoicePhase.PAUSED) 0.14f else 0.28f),
                radius = coreR * 1.22f,
                center = Offset(cx, cy),
            )

            // Rotating orbital arc while Thinking
            if (phase == LiveVoicePhase.THINKING) {
                val ringR = coreR * 1.32f
                drawArc(
                    brush = Brush.sweepGradient(
                        listOf(Color.Transparent, accentColor, Color.White, Color.Transparent)
                    ),
                    startAngle = spinAngle,
                    sweepAngle = 210f,
                    useCenter = false,
                    topLeft = Offset(cx - ringR, cy - ringR),
                    size = Size(ringR * 2f, ringR * 2f),
                    style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round),
                )
            }

            // Luminous core sphere
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (phase == LiveVoicePhase.PAUSED) 0.35f else 0.92f),
                        accentColor,
                        accentColor.copy(alpha = 0.72f),
                    ),
                    center = Offset(cx - coreR * 0.22f, cy - coreR * 0.22f),
                    radius = coreR * 1.35f,
                ),
                radius = coreR,
                center = Offset(cx, cy),
            )

            // 7 reactive audio equalizer bars centered inside the orb
            val barCount = 7
            val barWidth = 5.dp.toPx()
            val gap = 6.dp.toPx()
            val totalW = barCount * barWidth + (barCount - 1) * gap
            val startX = cx - totalW / 2f
            val maxBarH = coreR * 0.92f
            val minBarH = 10.dp.toPx()

            for (i in 0 until barCount) {
                val centerWeight = 1f - kotlin.math.abs(i - 3) * 0.18f
                val factor = when (phase) {
                    LiveVoicePhase.LISTENING -> {
                        val ripple = (sin(wavePhase + i * 0.7f) + 1f) * 0.5f
                        (0.18f + smoothRms * 0.75f + ripple * 0.18f) * centerWeight
                    }
                    LiveVoicePhase.SPEAKING -> {
                        val ripple = (sin(wavePhase * 1.4f + i * 0.85f) + 1f) * 0.5f
                        (0.28f + ripple * 0.68f) * centerWeight
                    }
                    LiveVoicePhase.THINKING -> {
                        val ripple = (sin(wavePhase + i * 0.6f) + 1f) * 0.5f
                        (0.15f + ripple * 0.32f) * centerWeight
                    }
                    LiveVoicePhase.PAUSED, LiveVoicePhase.IDLE -> 0.12f * centerWeight
                }.coerceIn(0.08f, 1f)

                val h = minBarH + (maxBarH - minBarH) * factor
                val x = startX + i * (barWidth + gap)
                drawRoundRect(
                    color = Color(0xFF0E0E12).copy(alpha = 0.78f),
                    topLeft = Offset(x, cy - h / 2f),
                    size = Size(barWidth, h),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
                )
            }
        }
    }
}

@Composable
private fun MiniWaveformIndicator(
    phase: LiveVoicePhase,
    rmsLevel: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val infinite = rememberInfiniteTransition(label = "miniWave")
    val wave by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart),
        label = "miniWavePhase",
    )
    Canvas(modifier = modifier) {
        val bars = 4
        val barW = 3.dp.toPx()
        val gap = 3.dp.toPx()
        val totalW = bars * barW + (bars - 1) * gap
        val x0 = (size.width - totalW) / 2f
        val cy = size.height / 2f
        for (i in 0 until bars) {
            val hFrac = when (phase) {
                LiveVoicePhase.LISTENING -> 0.30f + rmsLevel * 0.55f + ((sin(wave + i * 0.9f) + 1f) * 0.15f)
                LiveVoicePhase.SPEAKING -> 0.30f + ((sin(wave * 1.5f + i * 1.0f) + 1f) * 0.34f)
                LiveVoicePhase.THINKING -> 0.25f + ((sin(wave + i * 0.7f) + 1f) * 0.22f)
                LiveVoicePhase.PAUSED, LiveVoicePhase.IDLE -> 0.22f
            }.coerceIn(0.18f, 1f)
            val h = size.height * hFrac
            drawRoundRect(
                color = color,
                topLeft = Offset(x0 + i * (barW + gap), cy - h / 2f),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f),
            )
        }
    }
}
