package com.warped.ui.chat.creative

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.warped.R
import com.warped.data.local.musicgen.MusicQuality
import com.warped.data.local.musicgen.MusicTemplate
import com.warped.data.local.musicgen.MusicTemplates
import com.warped.data.local.voicegen.VoiceBundles
import com.warped.data.local.voicegen.VoiceQuality
import com.warped.data.local.voicegen.VoiceTemplate
import com.warped.data.local.voicegen.VoiceTemplates

private data class CreativeCardLook(val top: Color, val bottom: Color, val icon: ImageVector)

private fun voiceLookFor(id: String): CreativeCardLook = when (id) {
    "podcast_intro" -> CreativeCardLook(Color(0xFF4F46E5), Color(0xFF312E81), Icons.Filled.RecordVoiceOver)
    "audiobook" -> CreativeCardLook(Color(0xFF9A5B32), Color(0xFF5C3218), Icons.Filled.RecordVoiceOver)
    "news_anchor" -> CreativeCardLook(Color(0xFF1D4ED8), Color(0xFF1E3A8A), Icons.Filled.GraphicEq)
    "meditation" -> CreativeCardLook(Color(0xFF0D9488), Color(0xFF134E4A), Icons.Filled.GraphicEq)
    "commercial_ad" -> CreativeCardLook(Color(0xFFEA580C), Color(0xFF9A3412), Icons.Filled.RecordVoiceOver)
    "language_coach" -> CreativeCardLook(Color(0xFF2563EB), Color(0xFF1D4ED8), Icons.Filled.RecordVoiceOver)
    "video_hook" -> CreativeCardLook(Color(0xFFDB2777), Color(0xFF831843), Icons.Filled.GraphicEq)
    "documentary" -> CreativeCardLook(Color(0xFF15803D), Color(0xFF14532D), Icons.Filled.RecordVoiceOver)
    "character_voice" -> CreativeCardLook(Color(0xFF7C3AED), Color(0xFF4C1D95), Icons.Filled.RecordVoiceOver)
    else -> CreativeCardLook(Color(0xFF0891B2), Color(0xFF164E63), Icons.Filled.GraphicEq)
}

private fun musicLookFor(id: String): CreativeCardLook = when (id) {
    "lofi_study" -> CreativeCardLook(Color(0xFF6D4C7D), Color(0xFF362244), Icons.Filled.MusicNote)
    "cinematic" -> CreativeCardLook(Color(0xFFB45309), Color(0xFF451A03), Icons.Filled.MusicNote)
    "synthwave" -> CreativeCardLook(Color(0xFFC026D3), Color(0xFF1E1B4B), Icons.Filled.MusicNote)
    "ambient_focus" -> CreativeCardLook(Color(0xFF0F766E), Color(0xFF115E59), Icons.Filled.GraphicEq)
    "acoustic_chill" -> CreativeCardLook(Color(0xFFCA8A04), Color(0xFF713F12), Icons.Filled.MusicNote)
    "edm_house" -> CreativeCardLook(Color(0xFF2563EB), Color(0xFF7E22CE), Icons.Filled.MusicNote)
    "chiptune" -> CreativeCardLook(Color(0xFF16A34A), Color(0xFF065F46), Icons.Filled.MusicNote)
    "jazz_lounge" -> CreativeCardLook(Color(0xFF9F1239), Color(0xFF4C0519), Icons.Filled.MusicNote)
    "latin_groove" -> CreativeCardLook(Color(0xFFEA580C), Color(0xFFB91C1C), Icons.Filled.MusicNote)
    else -> CreativeCardLook(Color(0xFF0284C7), Color(0xFF1E3A8A), Icons.Filled.MusicNote)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceTemplatesSheet(
    selectedStyleId: String,
    selectedSpeed: Float,
    voiceQuality: VoiceQuality = VoiceQuality.DEFAULT,
    onStyleChange: (String) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onQualityChange: (VoiceQuality) -> Unit = {},
    onDismiss: () -> Unit,
    onFreeScript: () -> Unit,
    onTryTemplate: (VoiceTemplate) -> Unit,
    onManageModels: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selected by remember { mutableStateOf<VoiceTemplate?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        AnimatedContent(targetState = selected, label = "voiceTemplates") { template ->
            if (template == null) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 150.dp),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.voice_studio_title),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = onManageModels) {
                                Text(stringResource(R.string.creative_manage_models))
                            }
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Filled.Close, stringResource(R.string.cd_close))
                            }
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                stringResource(R.string.voice_studio_speaker_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                            ) {
                                VoiceBundles.SUPERTONIC_STYLES.forEach { st ->
                                    FilterChip(
                                        selected = selectedStyleId == st.id,
                                        onClick = { onStyleChange(st.id) },
                                        label = { Text(st.name.get(), style = MaterialTheme.typography.labelMedium) },
                                    )
                                }
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    stringResource(R.string.voice_studio_speed_label),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                listOf(0.85f to "0.85×", 1.0f to "1.0×", 1.12f to "1.12×").forEach { (spd, lbl) ->
                                    FilterChip(
                                        selected = kotlin.math.abs(selectedSpeed - spd) < 0.03f,
                                        onClick = { onSpeedChange(spd) },
                                        label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                    )
                                }
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                            ) {
                                Text(
                                    stringResource(R.string.imagine_quality_label),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                VoiceQuality.entries.forEach { q ->
                                    FilterChip(
                                        selected = voiceQuality == q,
                                        onClick = { onQualityChange(q) },
                                        label = {
                                            Text(
                                                "${q.label.get()} · ${q.supertonicSteps}×",
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Card(
                            onClick = onFreeScript,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                        ) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.AutoAwesome, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                Spacer(Modifier.size(12.dp))
                                Column {
                                    Text(stringResource(R.string.voice_studio_free), style = MaterialTheme.typography.titleMedium)
                                    Text(stringResource(R.string.voice_studio_free_desc), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    items(VoiceTemplates.ALL, key = { it.id }) { tpl ->
                        val look = voiceLookFor(tpl.id)
                        CreativeTile(
                            title = tpl.title.get(),
                            badge = tpl.recommendedStyleId,
                            look = look,
                            onClick = { selected = tpl },
                        )
                    }
                }
            } else {
                val look = voiceLookFor(template.id)
                CreativeTemplateDetail(
                    title = template.title.get(),
                    description = template.description.get(),
                    look = look,
                    onBack = { selected = null },
                    onTry = { onTryTemplate(template) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicTemplatesSheet(
    durationSec: Int,
    musicQuality: MusicQuality = MusicQuality.DEFAULT,
    onDurationChange: (Int) -> Unit,
    onQualityChange: (MusicQuality) -> Unit = {},
    onDismiss: () -> Unit,
    onFreePrompt: () -> Unit,
    onTryTemplate: (MusicTemplate) -> Unit,
    onManageModels: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selected by remember { mutableStateOf<MusicTemplate?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        AnimatedContent(targetState = selected, label = "musicTemplates") { template ->
            if (template == null) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 150.dp),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.music_studio_title),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = onManageModels) {
                                Text(stringResource(R.string.creative_manage_models))
                            }
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Filled.Close, stringResource(R.string.cd_close))
                            }
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                            ) {
                                Text(
                                    stringResource(R.string.music_studio_duration_label),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                listOf(4 to "4 s", 6 to "6 s", 10 to "10 s", 15 to "15 s").forEach { (sec, lbl) ->
                                    FilterChip(
                                        selected = durationSec == sec,
                                        onClick = { onDurationChange(sec) },
                                        label = { Text(lbl, style = MaterialTheme.typography.labelMedium) },
                                    )
                                }
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                            ) {
                                Text(
                                    stringResource(R.string.imagine_quality_label),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                MusicQuality.entries.forEach { q ->
                                    FilterChip(
                                        selected = musicQuality == q,
                                        onClick = { onQualityChange(q) },
                                        label = { Text(q.label.get(), style = MaterialTheme.typography.labelMedium) },
                                    )
                                }
                            }
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Card(
                            onClick = onFreePrompt,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                        ) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.MusicNote, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                Spacer(Modifier.size(12.dp))
                                Column {
                                    Text(stringResource(R.string.music_studio_free), style = MaterialTheme.typography.titleMedium)
                                    Text(stringResource(R.string.music_studio_free_desc), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    items(MusicTemplates.ALL, key = { it.id }) { tpl ->
                        val look = musicLookFor(tpl.id)
                        CreativeTile(
                            title = tpl.title.get(),
                            badge = "${tpl.recommendedDurationSec}s",
                            look = look,
                            onClick = { selected = tpl },
                        )
                    }
                }
            } else {
                val look = musicLookFor(template.id)
                CreativeTemplateDetail(
                    title = template.title.get(),
                    description = template.description.get(),
                    look = look,
                    onBack = { selected = null },
                    onTry = { onTryTemplate(template) },
                )
            }
        }
    }
}

@Composable
private fun CreativeTile(
    title: String,
    badge: String,
    look: CreativeCardLook,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .aspectRatio(1.15f)
            .clip(MaterialTheme.shapes.extraLarge)
            .background(Brush.verticalGradient(listOf(look.top, look.bottom)))
            .clickable(onClick = onClick)
    ) {
        Icon(
            look.icon,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.25f),
            modifier = Modifier
                .size(56.dp)
                .align(Alignment.Center),
        )
        Text(
            text = badge,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
                .clip(MaterialTheme.shapes.extraLarge)
                .background(Color.Black.copy(alpha = 0.35f))
                .padding(horizontal = 8.dp, vertical = 3.dp),
        )
        Text(
            text = title,
            color = Color.White,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(14.dp),
        )
    }
}

@Composable
private fun CreativeTemplateDetail(
    title: String,
    description: String,
    look: CreativeCardLook,
    onBack: () -> Unit,
    onTry: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(160.dp)
                .background(Brush.verticalGradient(listOf(look.top, look.bottom)))
        ) {
            Icon(
                look.icon,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.size(64.dp).align(Alignment.Center),
            )
            IconButton(onClick = onBack, modifier = Modifier.padding(8.dp)) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(MaterialTheme.shapes.extraLarge)
                        .background(Color.Black.copy(alpha = 0.35f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = Color.White)
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        )
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = onTry,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(52.dp),
        ) {
            Text(stringResource(R.string.templates_try))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreativeAudioWizardCard(
    state: CreativeAudioWizard.State,
    wizard: CreativeAudioWizard,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = wizard::back, enabled = state.step > 0) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.imgwizard_prev))
                }
                Text(
                    stringResource(R.string.imgwizard_step_fmt, state.step + 1, state.total),
                    style = MaterialTheme.typography.labelLarge,
                )
                IconButton(onClick = wizard::next) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.imgwizard_next))
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = wizard::close) {
                    Icon(Icons.Filled.Close, stringResource(R.string.cd_close))
                }
            }
            AnimatedContent(targetState = state.step, label = "creativeAudioWizardStep") { step ->
                val q = state.target.questions[step]
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(q.text.get(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (q.options.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            q.options.forEach { opt ->
                                val label = opt.label.get()
                                SuggestionChip(
                                    onClick = { wizard.choose(label, opt.value) },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextField(
                            value = state.draft,
                            onValueChange = wizard::setDraft,
                            placeholder = { Text(q.placeholder.get()) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = if (state.isLast) ImeAction.Done else ImeAction.Next),
                            keyboardActions = KeyboardActions(onAny = { wizard.next() }),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        val hasText = state.draft.isNotBlank()
                        if (hasText) {
                            Button(onClick = wizard::next) {
                                Text(stringResource(if (state.isLast) R.string.imgwizard_create else R.string.imgwizard_next))
                            }
                        } else {
                            OutlinedButton(onClick = wizard::next) {
                                Text(stringResource(if (state.isLast) R.string.imgwizard_create else R.string.imgwizard_skip))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CreativeAudioProgressCard(
    progress: CreativeAudioProgress,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (progress.kind == CreativeAudioKind.VOICE) Icons.Filled.RecordVoiceOver else Icons.Filled.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    text = if (progress.kind == CreativeAudioKind.VOICE) {
                        stringResource(R.string.creative_voice_generating)
                    } else if (progress.totalSteps > 0) {
                        stringResource(R.string.creative_music_generating_steps, progress.step, progress.totalSteps)
                    } else {
                        stringResource(R.string.creative_music_generating)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Stop, contentDescription = stringResource(R.string.stop))
                }
            }
            LinearProgressIndicator(
                progress = { progress.progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
