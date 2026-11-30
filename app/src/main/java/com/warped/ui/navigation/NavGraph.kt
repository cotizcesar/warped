package com.warped.ui.navigation

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.warped.R
import com.warped.data.backup.BackupOutcome
import com.warped.data.backup.ChatBackupManager
import com.warped.data.backup.ChatExportFormat
import com.warped.data.local.preferences.WizardPreferences
import com.warped.domain.repository.ChatRepository
import com.warped.ui.chat.ChatScreen
import com.warped.ui.chat.components.LocalInputAutoFocus
import com.warped.ui.help.HelpScreen
import com.warped.ui.huggingface.HuggingFaceScreen
import com.warped.ui.presets.PresetsScreen
import com.warped.ui.selector.UnifiedSelectorScreen
import com.warped.ui.settings.SettingsScreen
import com.warped.ui.wizard.WizardScreen
import com.warped.util.QuickAccessDestination
import com.warped.util.QuickAccessRouter
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WarpedNavGraph() {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var activeConversationId by rememberSaveable { mutableStateOf<Long?>(null) }

    var savedRoute by rememberSaveable { mutableStateOf<String?>(null) }
    var savedConvId by rememberSaveable { mutableStateOf<Long?>(null) }

    val currentRoute = currentDestination?.route
    LaunchedEffect(currentRoute, activeConversationId) {
        savedRoute = currentRoute
        savedConvId = activeConversationId
    }

    LaunchedEffect(Unit) {
        val route = savedRoute
        if (route != null && currentDestination?.hasRoute(Screen.Chat::class) != true) {
            activeConversationId = savedConvId
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val entryPoint = remember {
        val appContext = context.applicationContext
        EntryPointAccessors.fromApplication(appContext, ChatRepoEntryPoint::class.java)
    }
    val chatRepository = remember { entryPoint.chatRepository() }
    val activeModelSelection = remember { entryPoint.activeModelSelection() }
    val engineManager = remember { entryPoint.engineManager() }
    val wizardPreferences = remember { entryPoint.wizardPreferences() }
    val chatBackupManager = remember { entryPoint.chatBackupManager() }

    // Single-chat export (drawer long-press menu). The target survives the
    // SAF picker even across process death; the launchers live at this
    // level, not inside a lazy row that may scroll away.
    var pendingExportId by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingExportFormat by rememberSaveable { mutableStateOf<String?>(null) }
    fun finishExport(uri: android.net.Uri?) {
        val id = pendingExportId
        val format = pendingExportFormat?.let { name -> ChatExportFormat.entries.firstOrNull { it.name == name } }
        pendingExportId = null
        pendingExportFormat = null
        if (uri == null || id == null || format == null) return
        scope.launch {
            val outcome = chatBackupManager.exportConversation(uri, id, format)
            val msg = if (outcome is BackupOutcome.Exported) R.string.export_done else R.string.export_failed
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val markdownExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ChatExportFormat.MARKDOWN.mimeType),
    ) { uri -> finishExport(uri) }
    val jsonExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ChatExportFormat.JSON.mimeType),
    ) { uri -> finishExport(uri) }
    fun startExport(conv: com.warped.domain.model.Conversation, format: ChatExportFormat) {
        pendingExportId = conv.id
        pendingExportFormat = format.name
        val name = ChatBackupManager.suggestedFileName(conv.title, format.extension)
        if (format == ChatExportFormat.MARKDOWN) markdownExportLauncher.launch(name) else jsonExportLauncher.launch(name)
    }
    val shareChooserTitle = stringResource(R.string.export_share_chooser)
    fun shareMarkdown(conv: com.warped.domain.model.Conversation) {
        scope.launch {
            val md = chatBackupManager.conversationMarkdown(conv.id)
            if (md == null) {
                android.widget.Toast.makeText(context, R.string.export_failed, android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }
            val text = if (md.length > SHARE_MAX_CHARS) md.take(SHARE_MAX_CHARS) + "\n\n…" else md
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_SUBJECT, conv.title)
                putExtra(android.content.Intent.EXTRA_TEXT, text)
            }
            try {
                context.startActivity(android.content.Intent.createChooser(send, shareChooserTitle))
            } catch (_: android.content.ActivityNotFoundException) {
                android.widget.Toast.makeText(context, R.string.export_failed, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    val allConversations by chatRepository.observeConversations().collectAsStateWithLifecycle(emptyList())
    // Drawer search over titles AND message content (blank = full list).
    var searchQuery by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var debouncedQuery by remember { mutableStateOf("") }
    LaunchedEffect(searchQuery) {
        if (searchQuery.isBlank()) {
            debouncedQuery = ""
        } else {
            kotlinx.coroutines.delay(180)
            debouncedQuery = searchQuery
        }
    }
    val searchResults by remember(debouncedQuery) {
        if (debouncedQuery.isBlank()) kotlinx.coroutines.flow.flowOf(null)
        else chatRepository.searchConversations(debouncedQuery)
    }.collectAsStateWithLifecycle(null)
    val conversations = if (debouncedQuery.isBlank()) allConversations else searchResults ?: emptyList()

    val isWizardComplete by wizardPreferences.isWizardComplete
        .collectAsStateWithLifecycle(initialValue = null)

    LaunchedEffect(isWizardComplete) {
        if (isWizardComplete == false &&
            currentDestination?.hierarchy?.any { it.hasRoute(Screen.Wizard::class) } != true
        ) {
            navController.navigate(Screen.Wizard) {
                popUpTo(navController.graph.id) { inclusive = true }
            }
        }
    }

    // Widget / Quick Settings tile / app shortcut requests (offered by
    // MainActivity). Held until the wizard is done so first-run setup is
    // never skipped; consumed exactly once per tap.
    val quickAccessRequest by entryPoint.quickAccessInbox().pending.collectAsStateWithLifecycle()
    LaunchedEffect(quickAccessRequest, isWizardComplete) {
        val request = quickAccessRequest ?: return@LaunchedEffect
        if (isWizardComplete != true) return@LaunchedEffect
        val destination = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            QuickAccessRouter.resolve(
                action = request.action,
                lastConversationId = { activeModelSelection.getLastConversation() },
                conversationExists = { chatRepository.getConversationTitle(it) != null },
            )
        }
        entryPoint.quickAccessInbox().consume(request)
        drawerState.snapTo(DrawerValue.Closed)
        when (destination) {
            QuickAccessDestination.NewChat -> {
                activeConversationId = null
                navController.navigate(Screen.NewChat(newChat = true, focusInput = true)) {
                    popUpTo(navController.graph.id) { inclusive = true }
                }
            }
            is QuickAccessDestination.Conversation -> {
                activeConversationId = destination.id
                navController.navigate(Screen.ChatDetail(destination.id)) {
                    popUpTo(navController.graph.id) { inclusive = true }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (activeConversationId == null) {
            val lastConvId = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                activeModelSelection.getLastConversation()
            }
            if (lastConvId > 0) activeConversationId = lastConvId
        }
    }

    fun isOn(destinationClass: kotlin.reflect.KClass<*>): Boolean =
        currentDestination?.hierarchy?.any { it.hasRoute(destinationClass) } == true

    // Adaptive layout: on expanded widths (tablets, unfolded foldables) the
    // drawer is a permanent side pane next to the content; phones keep the
    // modal full-width sheet. Uses LocalWindowInfo containerSize (non-deprecated).
    val windowWidthDp = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width /
        androidx.compose.ui.platform.LocalDensity.current.density
    val isWide = windowWidthDp >= 840f
    val localModelRepository = remember { entryPoint.localModelRepository() }
    val localModels by localModelRepository.observeModels().collectAsStateWithLifecycle(emptyList())
    val localSel by activeModelSelection.localSelection.collectAsStateWithLifecycle()
    val remoteSel by activeModelSelection.remoteSelection.collectAsStateWithLifecycle()
    val activeModelDisplayName = remember(localSel, remoteSel, localModels) {
        when {
            localSel.modelId != null ->
                localModels.firstOrNull { it.filePath == localSel.modelId }?.name
                    ?: localSel.modelId?.substringAfterLast("/")
            remoteSel.modelId != null ->
                remoteSel.modelId?.substringAfterLast("/")
            else -> null
        }
    }
    val activeModelIsLocal = localSel.modelId != null
    val activeModelConnected = if (activeModelIsLocal) localSel.isConnected else remoteSel.modelId != null

    val drawerPrefs = remember(context) {
        context.getSharedPreferences("warped_drawer_prefs", Context.MODE_PRIVATE)
    }
    var pinnedIds by remember {
        mutableStateOf(
            drawerPrefs.getStringSet("pinned_chat_ids", emptySet()).orEmpty()
                .mapNotNull { it.toLongOrNull() }
                .toSet()
        )
    }
    fun togglePin(id: Long) {
        val next = if (id in pinnedIds) pinnedIds - id else pinnedIds + id
        pinnedIds = next
        drawerPrefs.edit()
            .putStringSet("pinned_chat_ids", next.map { it.toString() }.toSet())
            .apply()
    }

    val isModels = isOn(Screen.Selector::class)
    val isLibrary = isOn(Screen.Library::class)
    val isPromptLab = isOn(Screen.PromptLab::class)
    val isHelp = isOn(Screen.Help::class)
    val isSettings = isOn(Screen.Settings::class)
    val isSecondary = isModels || isLibrary || isPromptLab || isHelp || isSettings
    fun navigateSecondary(dest: Screen) {
        if (isSecondary) navController.popBackStack()
        navController.navigate(dest) { launchSingleTop = true }
        scope.launch { drawerState.close() }
    }

    val drawerPane: @Composable () -> Unit = {
        WarpedDrawerContent(
            isWide = isWide,
            allConversations = allConversations,
            displayedConversations = conversations,
            activeConversationId = activeConversationId,
            pinnedIds = pinnedIds,
            searchQuery = searchQuery,
            onSearchQueryChange = { searchQuery = it },
            activeModelDisplayName = activeModelDisplayName,
            activeModelIsLocal = activeModelIsLocal,
            activeModelConnected = activeModelConnected,
            localModelCount = localModels.size,
            isOnModels = isModels,
            isOnLibrary = isLibrary,
            isOnPromptLab = isPromptLab,
            isOnHelp = isHelp,
            isOnSettings = isSettings,
            onNewChat = {
                activeConversationId = null
                scope.launch {
                    drawerState.close()
                    navController.navigate(Screen.NewChat(newChat = true, preserveSelection = true)) {
                        popUpTo(navController.graph.id) { inclusive = true }
                    }
                }
            },
            onOpenConversation = { conv ->
                activeConversationId = conv.id
                navController.navigate(Screen.ChatDetail(conv.id)) { launchSingleTop = true }
                scope.launch { drawerState.close() }
            },
            onTogglePin = ::togglePin,
            onRenameConversation = { id, newTitle ->
                scope.launch { chatRepository.updateConversationTitle(id, newTitle) }
            },
            onDeleteConversation = { conv ->
                scope.launch {
                    val wasActive = conv.id == activeConversationId
                    chatRepository.deleteConversation(conv.id)
                    if (conv.id in pinnedIds) togglePin(conv.id)
                    if (wasActive) {
                        activeConversationId = null
                        activeModelSelection.clearLastConversation()
                        navController.navigate(Screen.NewChat(newChat = true, preserveSelection = true)) {
                            popUpTo(navController.graph.id) { inclusive = true }
                        }
                    }
                }
            },
            onDeleteConversations = { ids ->
                scope.launch {
                    val wasActive = activeConversationId != null && activeConversationId in ids
                    ids.forEach { id -> chatRepository.deleteConversation(id) }
                    val remainingPins = pinnedIds - ids
                    if (remainingPins != pinnedIds) {
                        pinnedIds = remainingPins
                        drawerPrefs.edit()
                            .putStringSet("pinned_chat_ids", remainingPins.map { it.toString() }.toSet())
                            .apply()
                    }
                    if (wasActive) {
                        activeConversationId = null
                        activeModelSelection.clearLastConversation()
                        navController.navigate(Screen.NewChat(newChat = true, preserveSelection = true)) {
                            popUpTo(navController.graph.id) { inclusive = true }
                        }
                    }
                }
            },
            onDeleteAllConversations = {
                scope.launch {
                    chatRepository.deleteAllConversations()
                    pinnedIds = emptySet()
                    drawerPrefs.edit().remove("pinned_chat_ids").apply()
                    activeConversationId = null
                    activeModelSelection.clearLastConversation()
                    engineManager.scheduleUnload()
                    navController.navigate(Screen.NewChat(newChat = true, preserveSelection = true)) {
                        popUpTo(navController.graph.id) { inclusive = true }
                    }
                }
            },
            onShareConversation = { conv -> shareMarkdown(conv) },
            onExportConversation = { conv, fmt -> startExport(conv, fmt) },
            onOpenModels = {
                if (!isModels) navigateSecondary(Screen.Selector(initialTab = 0))
                else scope.launch { drawerState.close() }
            },
            onOpenLibrary = {
                if (!isLibrary) navigateSecondary(Screen.Library)
                else scope.launch { drawerState.close() }
            },
            onOpenPromptLab = {
                if (!isPromptLab) navigateSecondary(Screen.PromptLab)
                else scope.launch { drawerState.close() }
            },
            onOpenHelp = {
                if (!isHelp) navigateSecondary(Screen.Help)
                else scope.launch { drawerState.close() }
            },
            onOpenSettings = {
                if (!isSettings) navigateSecondary(Screen.Settings)
                else scope.launch { drawerState.close() }
            },
        )
    }
    val mainContent: @Composable () -> Unit = mainContent@{
        if (isWizardComplete == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            )
            return@mainContent
        }

        val startDest: Any = if (isWizardComplete == true) Screen.Chat else Screen.Wizard
        NavHost(navController, startDestination = startDest) {
            // IN-04: single help-navigation target shared by all chat
            // destinations (identical lambda was pasted 3x).
            val navigateToHelp = {
                navController.navigate(Screen.Help) {
                    launchSingleTop = true
                }
            }
            val navigateToModelsHub: (Int) -> Unit = { tab ->
                navController.navigate(Screen.Selector(initialTab = tab)) {
                    launchSingleTop = true
                }
            }
            composable<Screen.Chat> {
                ChatScreen(
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    onNavigateToSelector = { navigateToModelsHub(0) },
                    onNavigateToCatalog = { navigateToModelsHub(1) },
                    onNavigateToEndpoints = { navigateToModelsHub(2) },
                    onNavigateToHelp = navigateToHelp
                )
            }
            composable<Screen.NewChat> { backStackEntry ->
                val args = backStackEntry.toRoute<Screen.NewChat>()
                CompositionLocalProvider(LocalInputAutoFocus provides args.focusInput) {
                    ChatScreen(
                        newChat = true,
                        preserveSelection = args.preserveSelection,
                        onOpenDrawer = { scope.launch { drawerState.open() } },
                        onNavigateToSelector = { navigateToModelsHub(0) },
                        onNavigateToCatalog = { navigateToModelsHub(1) },
                        onNavigateToEndpoints = { navigateToModelsHub(2) },
                        onNavigateToHelp = navigateToHelp
                    )
                }
            }
            composable<Screen.ChatDetail> { backStackEntry ->
                val args = backStackEntry.toRoute<Screen.ChatDetail>()
                LaunchedEffect(args.conversationId) {
                    activeConversationId = args.conversationId
                }
                ChatScreen(
                    conversationId = args.conversationId,
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    onNavigateToSelector = { navigateToModelsHub(0) },
                    onNavigateToCatalog = { navigateToModelsHub(1) },
                    onNavigateToEndpoints = { navigateToModelsHub(2) },
                    onNavigateToHelp = navigateToHelp
                )
            }
            composable<Screen.Selector> { backStackEntry ->
                val args = backStackEntry.toRoute<Screen.Selector>()
                UnifiedSelectorScreen(
                    initialTab = args.initialTab,
                    onNavigateToChat = {
                        navController.navigate(Screen.NewChat(newChat = true, preserveSelection = true)) {
                            popUpTo(navController.graph.id) { inclusive = true }
                        }
                    },
                    onOpenHuggingFace = {
                        navController.navigate(Screen.HuggingFace) {
                            launchSingleTop = true
                        }
                    },
                    onNavigateToPresets = {
                        navController.navigate(Screen.Presets) {
                            launchSingleTop = true
                        }
                    },
                    onBack = { navController.popBackStack() }
                )
            }
            composable<Screen.HuggingFace> {
                HuggingFaceScreen(
                    onNavigateToModels = {
                        navController.popBackStack()
                    },
                )
            }
            composable<Screen.Presets> {
                PresetsScreen(
                    onBack = { navController.popBackStack() }
                )
            }
            composable<Screen.Settings> {
                SettingsScreen(
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    onNavigateToWizard = {
                        navController.navigate(Screen.WizardReview(review = true)) {
                            launchSingleTop = true
                        }
                    },
                    onNavigateToPromptLab = {
                        navController.navigate(Screen.PromptLab) { launchSingleTop = true }
                    },
                    onNavigateToBenchmark = {
                        navController.navigate(Screen.Benchmark) { launchSingleTop = true }
                    },
                    onNavigateToLibrary = {
                        navController.navigate(Screen.Library) { launchSingleTop = true }
                    },
                    onNavigateToHelp = {
                        navController.navigate(Screen.Help) { launchSingleTop = true }
                    },
                    conversationCount = allConversations.size,
                    onDeleteAllChats = {
                        scope.launch {
                            chatRepository.deleteAllConversations()
                            pinnedIds = emptySet()
                            drawerPrefs.edit().remove("pinned_chat_ids").apply()
                            activeConversationId = null
                            activeModelSelection.clearLastConversation()
                            engineManager.scheduleUnload()
                            navController.navigate(Screen.NewChat(newChat = true, preserveSelection = true)) {
                                popUpTo(navController.graph.id) { inclusive = true }
                            }
                        }
                    },
                    onBack = { navController.popBackStack() }
                )
            }
            composable<Screen.Help> {
                HelpScreen(onNavigateBack = { navController.popBackStack() })
            }
            composable<Screen.Wizard> {
                WizardScreen(
                    isReEntry = false,
                    onWizardComplete = {
                        navController.navigate(Screen.Chat) {
                            popUpTo(Screen.Wizard) { inclusive = true }
                        }
                    },
                    onNavigate = { destination ->
                        navController.navigate(destination) {
                            launchSingleTop = true
                        }
                    },
                    onBackFromReEntry = {
                        navController.popBackStack()
                    }
                )
            }
            composable<Screen.WizardReview> { backStackEntry ->
                val args = backStackEntry.toRoute<Screen.WizardReview>()
                WizardScreen(
                    isReEntry = args.review,
                    onWizardComplete = {
                        navController.navigate(Screen.Chat) {
                            popUpTo(navController.graph.id) { inclusive = true }
                        }
                    },
                    onNavigate = { destination ->
                        navController.navigate(destination) {
                            launchSingleTop = true
                        }
                    },
                    onBackFromReEntry = {
                        navController.popBackStack()
                    }
                )
            }
            composable<Screen.PromptLab> {
                com.warped.ui.promptlab.PromptLabScreen(onBack = { navController.popBackStack() })
            }
            composable<Screen.Benchmark> {
                com.warped.ui.benchmark.BenchmarkScreen(onBack = { navController.popBackStack() })
            }
            composable<Screen.Library> {
                com.warped.ui.library.LibraryScreen(onBack = { navController.popBackStack() })
            }
        }
    }
    val isOnWizard = currentDestination?.hasRoute<Screen.Wizard>() == true
    if (isWide && !isOnWizard) {
        androidx.compose.material3.PermanentNavigationDrawer(
            drawerContent = {
                Box(modifier = Modifier.width(320.dp).fillMaxHeight()) { drawerPane() }
            }
        ) { mainContent() }
    } else {
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = !isOnWizard,
            drawerContent = drawerPane
        ) { mainContent() }
    }
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface ChatRepoEntryPoint {
    fun chatRepository(): ChatRepository
    fun localModelRepository(): com.warped.domain.repository.LocalModelRepository
    fun activeModelSelection(): com.warped.domain.model.ActiveModelSelection
    fun engineManager(): com.warped.data.local.inference.EngineManager
    fun wizardPreferences(): WizardPreferences
    fun imageGenerationEngine(): com.warped.data.local.imagegen.ImageGenerationEngine
    fun chatBackupManager(): ChatBackupManager
    fun quickAccessInbox(): com.warped.util.QuickAccessInbox
}

/** Share-sheet text cap: EXTRA_TEXT rides a Binder transaction (~1 MB limit). */
private const val SHARE_MAX_CHARS = 100_000

/**
 * Groups conversations into Pinned -> Today -> Yesterday -> Previous 7 days -> Older
 * (ChatGPT / Claude drawer pattern). While searching, returns a single flat group.
 */
internal fun groupConversationsForDrawer(
    conversations: List<com.warped.domain.model.Conversation>,
    pinnedIds: Set<Long>,
    isSearching: Boolean,
    today: LocalDate = LocalDate.now(),
    zone: ZoneId = ZoneId.systemDefault(),
): List<Pair<Int?, List<com.warped.domain.model.Conversation>>> {
    if (conversations.isEmpty()) return emptyList()
    if (isSearching) return listOf(null to conversations)

    val pinned = mutableListOf<com.warped.domain.model.Conversation>()
    val todayList = mutableListOf<com.warped.domain.model.Conversation>()
    val yesterdayList = mutableListOf<com.warped.domain.model.Conversation>()
    val weekList = mutableListOf<com.warped.domain.model.Conversation>()
    val olderList = mutableListOf<com.warped.domain.model.Conversation>()

    val yesterday = today.minusDays(1)
    val weekAgo = today.minusDays(7)

    for (conv in conversations) {
        if (conv.id in pinnedIds) {
            pinned.add(conv)
            continue
        }
        val date = conv.updatedAt.atZone(zone).toLocalDate()
        when {
            !date.isBefore(today) -> todayList.add(conv)
            !date.isBefore(yesterday) -> yesterdayList.add(conv)
            !date.isBefore(weekAgo) -> weekList.add(conv)
            else -> olderList.add(conv)
        }
    }

    return buildList {
        if (pinned.isNotEmpty()) add(R.string.drawer_group_pinned to pinned)
        if (todayList.isNotEmpty()) add(R.string.drawer_group_today to todayList)
        if (yesterdayList.isNotEmpty()) add(R.string.drawer_group_yesterday to yesterdayList)
        if (weekList.isNotEmpty()) add(R.string.drawer_group_week to weekList)
        if (olderList.isNotEmpty()) add(R.string.drawer_group_older to olderList)
    }
}
