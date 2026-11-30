package com.warped.ui.chat.imagegen

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.Chair
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.Landscape
import androidx.compose.material.icons.outlined.LocalFlorist
import androidx.compose.material.icons.outlined.Pets
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Brush as GBrush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.warped.R
import com.warped.data.local.imagegen.ImageTemplate
import com.warped.data.local.imagegen.ImageTemplates

/** Card look per template: tint pair + icon (+ an example image when bundled). */
private data class TemplateLook(val top: Color, val bottom: Color, val icon: ImageVector, val image: Int? = null)

private fun lookFor(id: String): TemplateLook = when (id) {
    "illustration" -> TemplateLook(Color(0xFFC9BEE6), Color(0xFF9C8CC9), Icons.Outlined.Brush, R.drawable.tpl_illustration)
    "poster" -> TemplateLook(Color(0xFFF2A46B), Color(0xFFD9733D), Icons.Outlined.LocalFlorist, R.drawable.tpl_poster)
    "logo" -> TemplateLook(Color(0xFFD5DCE3), Color(0xFFA8B3BF), Icons.Outlined.Verified, R.drawable.tpl_logo)
    "sticker" -> TemplateLook(Color(0xFF2F6F68), Color(0xFF1C4B46), Icons.Outlined.EmojiEmotions, R.drawable.tpl_sticker)
    "interior" -> TemplateLook(Color(0xFFE4C6E0), Color(0xFFC79BC2), Icons.Outlined.Chair, R.drawable.tpl_interior)
    "landscape" -> TemplateLook(Color(0xFF9CC7E8), Color(0xFF5E93BD), Icons.Outlined.Landscape, R.drawable.tpl_landscape)
    "character" -> TemplateLook(Color(0xFFE8D6C4), Color(0xFFC4A688), Icons.Outlined.Face, R.drawable.tpl_character)
    "product" -> TemplateLook(Color(0xFFEDE7DD), Color(0xFFCFC3B0), Icons.Outlined.ShoppingBag, R.drawable.tpl_product)
    "photo_anime" -> TemplateLook(Color(0xFFF6B7C4), Color(0xFFE07C93), Icons.Outlined.Face, R.drawable.tpl_photo_anime)
    "photo_watercolor" -> TemplateLook(Color(0xFFC9DDF0), Color(0xFF8FB3D9), Icons.Outlined.Brush, R.drawable.tpl_photo_watercolor)
    "photo_oil" -> TemplateLook(Color(0xFFE3C9A0), Color(0xFFB98F55), Icons.Outlined.Brush, R.drawable.tpl_photo_oil)
    "photo_sketch" -> TemplateLook(Color(0xFFEDEDED), Color(0xFFBDBDBD), Icons.Outlined.Brush, R.drawable.tpl_photo_sketch)
    "photo_cartoon3d" -> TemplateLook(Color(0xFFFFD59E), Color(0xFFF2A65A), Icons.Outlined.EmojiEmotions, R.drawable.tpl_photo_cartoon3d)
    "photo_80s" -> TemplateLook(Color(0xFFE7B9A8), Color(0xFFB9806C), Icons.Outlined.Face, R.drawable.tpl_photo_80s)
    "aerial" -> TemplateLook(Color(0xFF8BC48A), Color(0xFF4F8F4E), Icons.Outlined.Landscape, R.drawable.tpl_aerial)
    "collector_tin" -> TemplateLook(Color(0xFFB8D4B0), Color(0xFF86AD7C), Icons.Outlined.ShoppingBag, R.drawable.tpl_collector_tin)
    "sketch" -> TemplateLook(Color(0xFFF2F2EE), Color(0xFFD9D9D2), Icons.Outlined.Brush, R.drawable.tpl_sketch)
    "retro80s" -> TemplateLook(Color(0xFFE7B9A8), Color(0xFFB9806C), Icons.Outlined.Face, R.drawable.tpl_retro80s)
    "miniature" -> TemplateLook(Color(0xFFF3D9B1), Color(0xFFD9A869), Icons.Outlined.Chair, R.drawable.tpl_miniature)
    "clay" -> TemplateLook(Color(0xFFF7C6A3), Color(0xFFE08F5A), Icons.Outlined.EmojiEmotions, R.drawable.tpl_clay)
    "anime_scene" -> TemplateLook(Color(0xFFF6B7C4), Color(0xFFE07C93), Icons.Outlined.Face, R.drawable.tpl_anime_scene)
    "cyberpunk" -> TemplateLook(Color(0xFF1F2A56), Color(0xFF8C2D7B), Icons.Outlined.PhotoCamera, R.drawable.tpl_cyberpunk)
    "pixel_art" -> TemplateLook(Color(0xFF5FA8D3), Color(0xFF2D6A8E), Icons.Outlined.Landscape, R.drawable.tpl_pixel_art)
    "papercraft" -> TemplateLook(Color(0xFF265C6B), Color(0xFFD98B4C), Icons.Outlined.Brush, R.drawable.tpl_papercraft)
    "blueprint" -> TemplateLook(Color(0xFF1A4B8C), Color(0xFF0E2A52), Icons.Outlined.Chair)
    "botanical" -> TemplateLook(Color(0xFF7CA07A), Color(0xFF476946), Icons.Outlined.LocalFlorist)
    "comic_panel" -> TemplateLook(Color(0xFFE05A47), Color(0xFF9C2920), Icons.Filled.AutoAwesome)
    "scifi_concept" -> TemplateLook(Color(0xFF2A3D66), Color(0xFF5C4B8A), Icons.Outlined.Landscape)
    "food_photo" -> TemplateLook(Color(0xFFD98E4E), Color(0xFF9E5120), Icons.Outlined.PhotoCamera)
    "minimal_wallpaper" -> TemplateLook(Color(0xFF3A4E7A), Color(0xFF1B243B), Icons.Filled.AutoAwesome)
    "tattoo_emblem" -> TemplateLook(Color(0xFF4A4A4A), Color(0xFF1F1F1F), Icons.Outlined.Verified)
    "stained_glass" -> TemplateLook(Color(0xFF2E6CA4), Color(0xFFB85C38), Icons.Outlined.Brush)
    else -> TemplateLook(Color(0xFFB9D9A9), Color(0xFF7FAE69), Icons.Outlined.Pets, R.drawable.tpl_creature)
}

/**
 * "Create an image": template grid (ChatGPT-style) → template detail with
 * "Try it" → the guided questions start in the chat. The first tile is the
 * free prompt.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageTemplatesSheet(
    onDismiss: () -> Unit,
    onFreePrompt: () -> Unit,
    onTryTemplate: (ImageTemplate) -> Unit,
    onPickPhoto: (template: ImageTemplate, fromCamera: Boolean) -> Unit = { _, _ -> },
    quality: com.warped.data.local.imagegen.ImageQuality = com.warped.data.local.imagegen.ImageQuality.DEFAULT,
    onQualityChange: ((com.warped.data.local.imagegen.ImageQuality) -> Unit)? = null,
    aspectRatio: com.warped.data.local.imagegen.ImageAspectRatio = com.warped.data.local.imagegen.ImageAspectRatio.DEFAULT,
    onAspectRatioChange: ((com.warped.data.local.imagegen.ImageAspectRatio) -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selected by remember { mutableStateOf<ImageTemplate?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        AnimatedContent(targetState = selected, label = "templates") { template ->
            if (template == null) {
                TemplateGrid(onFreePrompt = onFreePrompt, onPick = { selected = it }, onClose = onDismiss)
            } else {
                TemplateDetail(
                    template,
                    quality = quality,
                    onQualityChange = onQualityChange,
                    aspectRatio = aspectRatio,
                    onAspectRatioChange = onAspectRatioChange,
                    onBack = { selected = null },
                    onTry = { onTryTemplate(template) },
                    onPickPhoto = { fromCamera -> onPickPhoto(template, fromCamera) },
                )
            }
        }
    }
}

@Composable
private fun TemplateGrid(onFreePrompt: () -> Unit, onPick: (ImageTemplate) -> Unit, onClose: () -> Unit) {
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(ImageTemplate.Category.TRENDING) }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 150.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    ImageTemplate.Category.TRENDING to R.string.templates_tab_trending,
                    ImageTemplate.Category.TEMPLATES to R.string.templates_tab_templates,
                ).forEach { (cat, label) ->
                    androidx.compose.material3.FilterChip(
                        selected = tab == cat,
                        onClick = { tab = cat },
                        label = { Text(stringResource(label), style = MaterialTheme.typography.titleSmall) },
                        shape = MaterialTheme.shapes.extraLarge,
                        border = null,
                    )
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, stringResource(R.string.cd_close)) }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Card(
                onClick = onFreePrompt,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AutoAwesome, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                    Spacer(Modifier.size(12.dp))
                    Column {
                        Text(stringResource(R.string.templates_free), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.templates_free_desc), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        items(ImageTemplates.ALL.filter { it.category == tab }, key = { it.id }) { t -> TemplateTile(t, onClick = { onPick(t) }) }
    }
}

@Composable
private fun TemplateArt(template: ImageTemplate, modifier: Modifier) {
    val look = lookFor(template.id)
    Box(
        modifier.background(GBrush.verticalGradient(listOf(look.top, look.bottom))),
        contentAlignment = Alignment.Center,
    ) {
        if (look.image != null) {
            Image(painterResource(look.image), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(look.icon, null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(56.dp))
        }
    }
}

@Composable
private fun TemplateTile(template: ImageTemplate, onClick: () -> Unit) {
    Box(
        Modifier
            .aspectRatio(0.82f)
            .clip(MaterialTheme.shapes.extraLarge)
            .clickable(onClick = onClick)
    ) {
        TemplateArt(template, Modifier.fillMaxSize())
        if (template.needsPhoto) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .clip(MaterialTheme.shapes.extraLarge)
                    .background(Color.Black.copy(alpha = 0.52f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Icon(Icons.Outlined.PhotoCamera, null, tint = Color.White, modifier = Modifier.size(12.dp))
                Text(
                    stringResource(R.string.templates_badge_photo),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        // Legibility scrim + label, bottom-left like the reference.
        Box(
            Modifier
                .fillMaxWidth()
                .height(72.dp)
                .align(Alignment.BottomCenter)
                .background(GBrush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f))))
        )
        Text(
            template.title.get(),
            color = Color.White,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.BottomStart).padding(14.dp)
        )
    }
}

@Composable
private fun TemplateDetail(
    template: ImageTemplate,
    quality: com.warped.data.local.imagegen.ImageQuality = com.warped.data.local.imagegen.ImageQuality.DEFAULT,
    onQualityChange: ((com.warped.data.local.imagegen.ImageQuality) -> Unit)? = null,
    aspectRatio: com.warped.data.local.imagegen.ImageAspectRatio = com.warped.data.local.imagegen.ImageAspectRatio.DEFAULT,
    onAspectRatioChange: ((com.warped.data.local.imagegen.ImageAspectRatio) -> Unit)? = null,
    onBack: () -> Unit,
    onTry: () -> Unit,
    onPickPhoto: (Boolean) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Box {
            TemplateArt(template, Modifier.fillMaxWidth().aspectRatio(1.2f))
            IconButton(onClick = onBack, modifier = Modifier.padding(8.dp)) {
                Box(Modifier.size(40.dp).clip(MaterialTheme.shapes.extraLarge).background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = Color.White)
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(
            stringResource(R.string.templates_create_fmt, template.title.get()),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).semantics { heading() }
        )
        Spacer(Modifier.height(8.dp))
        Text(
            template.description.get(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)
        )
        if (onQualityChange != null) {
            Spacer(Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            ) {
                com.warped.data.local.imagegen.ImageQuality.entries.forEach { q ->
                    val labelRes = when (q) {
                        com.warped.data.local.imagegen.ImageQuality.FAST -> R.string.imagine_quality_fast
                        com.warped.data.local.imagegen.ImageQuality.BALANCED -> R.string.imagine_quality_balanced
                        com.warped.data.local.imagegen.ImageQuality.HIGH -> R.string.imagine_quality_high
                    }
                    androidx.compose.material3.FilterChip(
                        selected = quality == q,
                        onClick = { onQualityChange(q) },
                        label = { Text(stringResource(labelRes), style = MaterialTheme.typography.labelMedium) },
                    )
                }
            }
        }
        if (onAspectRatioChange != null && !template.needsPhoto) {
            Spacer(Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            ) {
                com.warped.data.local.imagegen.ImageAspectRatio.entries.forEach { ratio ->
                    androidx.compose.material3.FilterChip(
                        selected = aspectRatio == ratio,
                        onClick = { onAspectRatioChange(ratio) },
                        label = { Text(ratio.shortLabel, style = MaterialTheme.typography.labelMedium) },
                    )
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        if (template.needsPhoto) {
            // Photo templates restyle the user's own picture (img2img).
            Button(onClick = { onPickPhoto(false) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(52.dp)) {
                Icon(Icons.Outlined.PhotoLibrary, null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.templates_upload_photo))
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { onPickPhoto(true) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(52.dp)) {
                Icon(Icons.Outlined.PhotoCamera, null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.templates_take_photo))
            }
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.templates_photo_note) + "\n" + com.warped.data.local.imagegen.ImageBundles.PHOTO_ENCODER_CREDIT,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)
            )
        } else {
            Button(onClick = onTry, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(52.dp)) {
                Text(stringResource(R.string.templates_try))
            }
        }
    }
}

/** The "1 of N" question card shown above the composer while a template is being filled. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImageWizardCard(state: ImageWizard.State, wizard: ImageWizard, modifier: Modifier = Modifier) {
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
                Text(stringResource(R.string.imgwizard_step_fmt, state.step + 1, state.total), style = MaterialTheme.typography.labelLarge)
                IconButton(onClick = wizard::next) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.imgwizard_next))
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = wizard::close) { Icon(Icons.Filled.Close, stringResource(R.string.cd_close)) }
            }
            AnimatedContent(targetState = state.step, label = "wizardStep") { step ->
                // Each animated slot renders ITS question (outgoing keeps the old text).
                val q = state.template.questions[step]
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(q.text.get(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (q.options.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            q.options.forEach { opt ->
                                val label = opt.label.get()
                                SuggestionChip(onClick = { wizard.choose(label, opt.value) }, label = { Text(label) })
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
                                focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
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
