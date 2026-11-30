package com.warped.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DrawerDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.warped.R
import com.warped.data.backup.ChatExportFormat
import com.warped.domain.model.Conversation
import com.warped.ui.components.WarpedAlertDialog
import com.warped.ui.theme.WarpedTheme
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Compact, feature-packed navigation drawer inspired by ChatGPT, Claude, and Gemini:
 * - 85% modal sheet width on phones (chat peeks on the right edge) with rounded right corners.
 * - Single compact top row: Search pill + New Chat circular button (saves ~100dp vertically).
 * - Compact workspace shortcuts (Models with local count, Library, Prompt Lab) that hide while searching.
 * - Collapsible date-grouped Recents (Pinned / Today / Yesterday / Previous 7 days / Older),
 *   pinned filter chips, batch multi-select delete mode, and native BottomSheet chat actions.
 * - Sleek single-row bottom footer: Warped + active model status (tap -> Models) + Help + Settings.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun WarpedDrawerContent(
    isWide: Boolean,
    allConversations: List<Conversation>,
    displayedConversations: List<Conversation>,
    activeConversationId: Long?,
    pinnedIds: Set<Long>,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    activeModelDisplayName: String?,
    activeModelIsLocal: Boolean,
    activeModelConnected: Boolean,
    localModelCount: Int,
    isOnModels: Boolean,
    isOnLibrary: Boolean,
    isOnPromptLab: Boolean,
    isOnHelp: Boolean,
    isOnSettings: Boolean,
    onNewChat: () -> Unit,
    onOpenConversation: (Conversation) -> Unit,
    onTogglePin: (Long) -> Unit,
    onRenameConversation: (Long, String) -> Unit,
    onDeleteConversation: (Conversation) -> Unit,
    onDeleteConversations: (Set<Long>) -> Unit,
    onDeleteAllConversations: () -> Unit,
    onShareConversation: (Conversation) -> Unit,
    onExportConversation: (Conversation, ChatExportFormat) -> Unit,
    onOpenModels: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenPromptLab: () -> Unit,
    onOpenHelp: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val bgColor = MaterialTheme.colorScheme.surfaceContainerLow
    val accentColor = MaterialTheme.colorScheme.primary
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val selectedBg = MaterialTheme.colorScheme.surfaceContainerHighest

    val isSearching = searchQuery.isNotBlank()
    var pinnedOnly by rememberSaveable { mutableStateOf(false) }
    var collapsedGroups by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    var actionSheetConv by remember { mutableStateOf<Conversation?>(null) }
    var renamingConv by remember { mutableStateOf<Conversation?>(null) }
    var deletingConv by remember { mutableStateOf<Conversation?>(null) }
    var showDeleteSelectedConfirm by remember { mutableStateOf(false) }
    var showDeleteAllConfirm by remember { mutableStateOf(false) }
    var showRecentsMenu by remember { mutableStateOf(false) }

    // Exit batch selection cleanly on back gesture or when all chats disappear.
    BackHandler(enabled = selectionMode) {
        selectionMode = false
        selectedIds = emptySet()
    }
    val activePinnedCount = remember(allConversations, pinnedIds) {
        allConversations.count { it.id in pinnedIds }
    }
    LaunchedEffect(allConversations.isEmpty()) {
        if (allConversations.isEmpty() && selectionMode) {
            selectionMode = false
            selectedIds = emptySet()
        }
    }
    LaunchedEffect(activePinnedCount) {
        if (activePinnedCount == 0 && pinnedOnly) {
            pinnedOnly = false
        }
    }

    val filteredList = remember(displayedConversations, pinnedIds, pinnedOnly, isSearching) {
        if (!isSearching && pinnedOnly) displayedConversations.filter { it.id in pinnedIds }
        else displayedConversations
    }
    val grouped = remember(filteredList, pinnedIds, isSearching) {
        groupConversationsForDrawer(filteredList, pinnedIds, isSearching = isSearching)
    }
    val allGroupKeys = remember(grouped) { grouped.mapNotNull { it.first }.toSet() }
    val allCollapsed = allGroupKeys.isNotEmpty() && allGroupKeys.all { it in collapsedGroups }

    val sheetModifier = if (isWide) {
        Modifier.fillMaxHeight().fillMaxWidth()
    } else {
        Modifier.fillMaxHeight().fillMaxWidth(0.86f).widthIn(max = 360.dp)
    }
    val sheetShape = if (isWide) {
        RoundedCornerShape(0.dp)
    } else {
        RoundedCornerShape(topEnd = 20.dp, bottomEnd = 20.dp)
    }

    Surface(
        modifier = sheetModifier,
        shape = sheetShape,
        color = bgColor,
        contentColor = textPrimary,
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .windowInsetsPadding(DrawerDefaults.windowInsets)
        ) {
            // 1. Compact ChatGPT / Gemini top bar: Search pill + New Chat button (single 44dp row)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 14.dp, end = 6.dp),
                    ) {
                        Icon(
                            Icons.Filled.Search,
                            contentDescription = null,
                            tint = textSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = textPrimary),
                            cursorBrush = SolidColor(accentColor),
                            decorationBox = { inner ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (searchQuery.isEmpty()) {
                                        Text(
                                            stringResource(R.string.search_chats),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    inner()
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { onSearchQueryChange("") },
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.cd_clear_search),
                                    tint = textSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
                Surface(
                    onClick = onNewChat,
                    shape = CircleShape,
                    color = accentColor.copy(alpha = 0.16f),
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.AddComment,
                            contentDescription = stringResource(R.string.new_chat),
                            tint = accentColor,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            // 2. Compact Workspace Shortcuts (auto-hidden while searching to maximize results space)
            AnimatedVisibility(
                visible = !isSearching && !selectionMode,
                enter = expandVertically(),
                exit = shrinkVertically(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    DrawerWorkspaceRow(
                        icon = Icons.Filled.Memory,
                        label = stringResource(R.string.tab_models),
                        badge = if (localModelCount > 0) stringResource(R.string.drawer_workspace_models_badge_fmt, localModelCount) else null,
                        selected = isOnModels,
                        onClick = onOpenModels,
                    )
                    DrawerWorkspaceRow(
                        icon = Icons.Filled.FolderCopy,
                        label = stringResource(R.string.library_title),
                        badge = stringResource(R.string.drawer_workspace_library_sub),
                        selected = isOnLibrary,
                        onClick = onOpenLibrary,
                    )
                    DrawerWorkspaceRow(
                        icon = Icons.Filled.Science,
                        label = stringResource(R.string.lab_title),
                        badge = null,
                        selected = isOnPromptLab,
                        onClick = onOpenPromptLab,
                    )
                }
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                thickness = 0.5.dp,
                modifier = Modifier.padding(top = 6.dp),
            )

            // 3. Recents Header OR Batch Multi-Select Action Bar
            if (selectionMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f))
                        .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.drawer_selected_count_fmt, selectedIds.size),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            val allIds = filteredList.map { it.id }.toSet()
                            selectedIds = if (selectedIds.size == allIds.size) emptySet() else allIds
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(stringResource(R.string.drawer_select_all))
                    }
                    IconButton(
                        onClick = { if (selectedIds.isNotEmpty()) showDeleteSelectedConfirm = true },
                        enabled = selectedIds.isNotEmpty(),
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = stringResource(R.string.delete),
                            tint = if (selectedIds.isNotEmpty()) MaterialTheme.colorScheme.error
                            else textSecondary.copy(alpha = 0.4f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    TextButton(
                        onClick = {
                            selectionMode = false
                            selectedIds = emptySet()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(stringResource(R.string.drawer_done))
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isSearching) {
                            pluralStringResource(R.plurals.drawer_search_results_fmt, displayedConversations.size, displayedConversations.size)
                        } else {
                            stringResource(R.string.recents).uppercase()
                        },
                        style = MaterialTheme.typography.labelSmall,
                        letterSpacing = 0.8.sp,
                        color = textSecondary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    if (!isSearching && allConversations.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                selectionMode = true
                                selectedIds = emptySet()
                            },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                Icons.Filled.Checklist,
                                contentDescription = stringResource(R.string.cd_drawer_select_mode),
                                tint = textSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Box {
                            IconButton(
                                onClick = { showRecentsMenu = true },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    Icons.Filled.MoreVert,
                                    contentDescription = stringResource(R.string.drawer_recents_menu),
                                    tint = textSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            DropdownMenu(
                                expanded = showRecentsMenu,
                                onDismissRequest = { showRecentsMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.drawer_select_chats)) },
                                    leadingIcon = { Icon(Icons.Filled.Checklist, contentDescription = null) },
                                    onClick = {
                                        showRecentsMenu = false
                                        selectionMode = true
                                        selectedIds = emptySet()
                                    },
                                )
                                if (allGroupKeys.size > 1) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(
                                                    if (allCollapsed) R.string.drawer_expand_all
                                                    else R.string.drawer_collapse_all
                                                )
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                if (allCollapsed) Icons.Filled.UnfoldMore else Icons.Filled.UnfoldLess,
                                                contentDescription = null,
                                            )
                                        },
                                        onClick = {
                                            showRecentsMenu = false
                                            collapsedGroups = if (allCollapsed) emptySet() else allGroupKeys
                                        },
                                    )
                                }
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(R.string.settings_delete_all),
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Filled.Delete,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    },
                                    onClick = {
                                        showRecentsMenu = false
                                        showDeleteAllConfirm = true
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // Optional All / Pinned filter strip when user has pinned chats
            if (!isSearching && !selectionMode && pinnedIds.isNotEmpty()) {
                val activePinnedCount = remember(allConversations, pinnedIds) {
                    allConversations.count { it.id in pinnedIds }
                }
                if (activePinnedCount > 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = !pinnedOnly,
                            onClick = { pinnedOnly = false },
                            label = { Text(stringResource(R.string.drawer_filter_all), style = MaterialTheme.typography.labelMedium) },
                            modifier = Modifier.height(30.dp),
                        )
                        FilterChip(
                            selected = pinnedOnly,
                            onClick = { pinnedOnly = true },
                            label = {
                                Text(
                                    stringResource(R.string.drawer_filter_pinned_fmt, activePinnedCount),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Filled.PushPin, contentDescription = null, modifier = Modifier.size(14.dp))
                            },
                            modifier = Modifier.height(30.dp),
                        )
                    }
                }
            }

            // 4. Conversations list (takes maximum vertical space!)
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 10.dp),
            ) {
                if (filteredList.isEmpty()) {
                    item(key = "empty-recents") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = stringResource(
                                    if (isSearching) R.string.search_no_results
                                    else R.string.drawer_empty_chats
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = textSecondary,
                            )
                            if (!isSearching) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = stringResource(R.string.drawer_empty_chats_sub),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = textSecondary.copy(alpha = 0.7f),
                                )
                            }
                        }
                    }
                } else {
                    grouped.forEach { (groupResId, groupItems) ->
                        val isCollapsed = groupResId != null && groupResId in collapsedGroups && !selectionMode
                        if (groupResId != null) {
                            item(key = "hdr_$groupResId") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            collapsedGroups = if (groupResId in collapsedGroups) {
                                                collapsedGroups - groupResId
                                            } else {
                                                collapsedGroups + groupResId
                                            }
                                        }
                                        .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(groupResId),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = textSecondary.copy(alpha = 0.85f),
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (isCollapsed) {
                                        Text(
                                            text = "${groupItems.size}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = textSecondary.copy(alpha = 0.65f),
                                            modifier = Modifier.padding(end = 2.dp),
                                        )
                                    }
                                    Icon(
                                        imageVector = if (isCollapsed) Icons.AutoMirrored.Filled.KeyboardArrowRight
                                        else Icons.Filled.KeyboardArrowDown,
                                        contentDescription = null,
                                        tint = textSecondary.copy(alpha = 0.6f),
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                        if (!isCollapsed) {
                            items(groupItems, key = { it.id }) { conv ->
                                val haptics = LocalHapticFeedback.current
                                val isActive = conv.id == activeConversationId
                                val isPinned = conv.id in pinnedIds
                                val isChecked = conv.id in selectedIds
                                val rowBg = when {
                                    selectionMode && isChecked -> accentColor.copy(alpha = 0.14f)
                                    !selectionMode && isActive -> selectedBg
                                    else -> Color.Transparent
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 1.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(rowBg)
                                        .combinedClickable(
                                            onLongClickLabel = stringResource(R.string.cd_chat_options),
                                            onLongClick = {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                if (!selectionMode) actionSheetConv = conv
                                            },
                                            onClick = {
                                                if (selectionMode) {
                                                    selectedIds = if (isChecked) selectedIds - conv.id else selectedIds + conv.id
                                                } else {
                                                    onOpenConversation(conv)
                                                }
                                            },
                                        )
                                        .padding(start = 10.dp, end = 2.dp, top = 7.dp, bottom = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (selectionMode) {
                                        Checkbox(
                                            checked = isChecked,
                                            onCheckedChange = {
                                                selectedIds = if (isChecked) selectedIds - conv.id else selectedIds + conv.id
                                            },
                                            modifier = Modifier.size(24.dp),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                    } else if (isPinned) {
                                        Icon(
                                            Icons.Filled.PushPin,
                                            contentDescription = null,
                                            tint = accentColor,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Text(
                                        text = conv.title,
                                        color = if (isActive && !selectionMode) textPrimary else textPrimary.copy(alpha = 0.9f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isActive && !selectionMode) FontWeight.SemiBold else FontWeight.Normal,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (!selectionMode) {
                                        IconButton(
                                            onClick = { actionSheetConv = conv },
                                            modifier = Modifier.size(30.dp),
                                        ) {
                                            Icon(
                                                Icons.Filled.MoreVert,
                                                contentDescription = stringResource(R.string.drawer_more_actions),
                                                tint = textSecondary.copy(alpha = if (isActive) 0.85f else 0.45f),
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 5. Sleek Single-Row ChatGPT / Claude / Gemini Bottom Footer (58dp)
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                thickness = 0.5.dp,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenModels)
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.logo),
                        contentDescription = stringResource(R.string.cd_logo_nav),
                        modifier = Modifier.size(28.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Warped",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            fontStyle = FontStyle.Italic,
                            color = textPrimary,
                            maxLines = 1,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            val dotColor = when {
                                activeModelDisplayName == null -> MaterialTheme.colorScheme.outline
                                activeModelConnected -> WarpedTheme.extendedColors.success
                                else -> accentColor
                            }
                            Icon(
                                Icons.Filled.Circle,
                                contentDescription = null,
                                tint = dotColor,
                                modifier = Modifier.size(7.dp),
                            )
                            val subtitle = when {
                                activeModelDisplayName == null -> stringResource(R.string.drawer_footer_no_model)
                                activeModelIsLocal -> stringResource(R.string.drawer_footer_local_fmt, activeModelDisplayName)
                                else -> stringResource(R.string.drawer_footer_remote_fmt, activeModelDisplayName)
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                IconButton(
                    onClick = onOpenHelp,
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.HelpOutline,
                        contentDescription = stringResource(R.string.cd_drawer_help),
                        tint = if (isOnHelp) accentColor else textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        Icons.Filled.Settings,
                        contentDescription = stringResource(R.string.cd_drawer_settings),
                        tint = if (isOnSettings) accentColor else textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }

    // Native BottomSheet for per-chat actions (ChatGPT / Claude / Gemini pattern)
    actionSheetConv?.let { conv ->
        val isPinned = conv.id in pinnedIds
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val formattedTime = remember(conv.updatedAt) {
            DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                .withZone(ZoneId.systemDefault())
                .format(conv.updatedAt)
        }
        ModalBottomSheet(
            onDismissRequest = { actionSheetConv = null },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                    Text(
                        text = conv.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = formattedTime,
                        style = MaterialTheme.typography.labelSmall,
                        color = textSecondary,
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                DrawerActionSheetItem(
                    icon = Icons.Filled.PushPin,
                    label = stringResource(if (isPinned) R.string.drawer_unpin_chat else R.string.drawer_pin_chat),
                    onClick = {
                        actionSheetConv = null
                        onTogglePin(conv.id)
                    },
                )
                DrawerActionSheetItem(
                    icon = Icons.Filled.Edit,
                    label = stringResource(R.string.drawer_rename_chat),
                    onClick = {
                        actionSheetConv = null
                        renamingConv = conv
                    },
                )
                DrawerActionSheetItem(
                    icon = Icons.Filled.Share,
                    label = stringResource(R.string.chat_menu_share),
                    onClick = {
                        actionSheetConv = null
                        onShareConversation(conv)
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                DrawerActionSheetItem(
                    icon = Icons.Filled.Description,
                    label = stringResource(R.string.chat_menu_export_md),
                    onClick = {
                        actionSheetConv = null
                        onExportConversation(conv, ChatExportFormat.MARKDOWN)
                    },
                )
                DrawerActionSheetItem(
                    icon = Icons.Filled.DataObject,
                    label = stringResource(R.string.chat_menu_export_json),
                    onClick = {
                        actionSheetConv = null
                        onExportConversation(conv, ChatExportFormat.JSON)
                    },
                )
                DrawerActionSheetItem(
                    icon = Icons.Filled.Image,
                    label = stringResource(R.string.chat_menu_export_json_images),
                    onClick = {
                        actionSheetConv = null
                        onExportConversation(conv, ChatExportFormat.JSON_WITH_IMAGES)
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                DrawerActionSheetItem(
                    icon = Icons.Filled.Delete,
                    label = stringResource(R.string.delete),
                    destructive = true,
                    onClick = {
                        actionSheetConv = null
                        deletingConv = conv
                    },
                )
            }
        }
    }

    // Rename dialog
    renamingConv?.let { conv ->
        var draftTitle by remember(conv.id, conv.title) { mutableStateOf(conv.title) }
        WarpedAlertDialog(
            onDismissRequest = { renamingConv = null },
            title = { Text(stringResource(R.string.drawer_rename_title)) },
            text = {
                OutlinedTextField(
                    value = draftTitle,
                    onValueChange = { draftTitle = it },
                    label = { Text(stringResource(R.string.drawer_rename_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = draftTitle.trim().isNotEmpty(),
                    onClick = {
                        val trimmed = draftTitle.trim()
                        renamingConv = null
                        onRenameConversation(conv.id, trimmed)
                    },
                ) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(onClick = { renamingConv = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    // Single delete confirmation
    deletingConv?.let { conv ->
        WarpedAlertDialog(
            onDismissRequest = { deletingConv = null },
            title = { Text(stringResource(R.string.delete_chat_title)) },
            text = { Text(stringResource(R.string.delete_chat_message, conv.title)) },
            confirmButton = {
                TextButton(onClick = {
                    val target = conv
                    deletingConv = null
                    onDeleteConversation(target)
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deletingConv = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    // Batch delete confirmation
    if (showDeleteSelectedConfirm && selectedIds.isNotEmpty()) {
        val count = selectedIds.size
        WarpedAlertDialog(
            onDismissRequest = { showDeleteSelectedConfirm = false },
            title = { Text(stringResource(R.string.drawer_delete_selected_title)) },
            text = { Text(pluralStringResource(R.plurals.drawer_delete_selected_msg, count, count)) },
            confirmButton = {
                TextButton(onClick = {
                    val targets = selectedIds
                    showDeleteSelectedConfirm = false
                    selectionMode = false
                    selectedIds = emptySet()
                    onDeleteConversations(targets)
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteSelectedConfirm = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    // Delete all confirmation
    if (showDeleteAllConfirm) {
        val count = allConversations.size.coerceAtLeast(1)
        WarpedAlertDialog(
            onDismissRequest = { showDeleteAllConfirm = false },
            title = { Text(stringResource(R.string.settings_delete_chats_title)) },
            text = { Text(pluralStringResource(R.plurals.settings_delete_chats_msg, count, count)) },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteAllConfirm = false
                    onDeleteAllConversations()
                }) { Text(stringResource(R.string.settings_delete_all), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAllConfirm = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun DrawerWorkspaceRow(
    icon: ImageVector,
    label: String,
    badge: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) accent else textSecondary,
            modifier = Modifier.size(19.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) accent else textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!badge.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = textSecondary,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun DrawerActionSheetItem(
    icon: ImageVector,
    label: String,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    val iconColor = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    ListItem(
        headlineContent = { Text(label, color = color) },
        leadingContent = { Icon(icon, contentDescription = null, tint = iconColor) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    )
}
