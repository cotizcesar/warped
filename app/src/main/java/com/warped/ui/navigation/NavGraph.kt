package com.warped.ui.navigation

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.warped.R
import com.warped.ui.components.WarpedAlertDialog
import com.warped.data.local.preferences.WizardPreferences
import com.warped.domain.repository.ChatRepository
import com.warped.ui.chat.ChatScreen
import com.warped.ui.help.HelpScreen
import com.warped.ui.huggingface.HuggingFaceScreen
import com.warped.ui.models.ModelsScreen
import com.warped.ui.presets.PresetsScreen
import com.warped.ui.selector.UnifiedSelectorScreen
import com.warped.ui.settings.SettingsScreen
import com.warped.ui.wizard.WizardScreen
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch

// Drawer palette resolved from the active M3 scheme (light / dark / dynamic).
private val DrawerBg: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surfaceContainerLow
private val DrawerAccent: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primary
private val DrawerTextPrimary: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurface
private val DrawerTextSecondary: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurfaceVariant
private val DrawerSelectedBg: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surfaceContainerHighest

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
    val allConversations by chatRepository.observeConversations().collectAsStateWithLifecycle(emptyList())
    // Drawer search over titles AND message content (blank = full list).
    var searchQuery by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val searchResults by remember(searchQuery) {
        if (searchQuery.isBlank()) kotlinx.coroutines.flow.flowOf(null)
        else chatRepository.searchConversations(searchQuery)
    }.collectAsStateWithLifecycle(null)
    val conversations = if (searchQuery.isBlank()) allConversations else searchResults ?: emptyList()

    val isWizardComplete by wizardPreferences.isWizardComplete
        .collectAsStateWithLifecycle(initialValue = null)

    LaunchedEffect(isWizardComplete) {
        if (isWizardComplete == false &&
            currentDestination?.hierarchy?.any { it.hasRoute(Screen.Wizard::class) } != true
        ) {
            navController.navigate(Screen.Wizard) {
                popUpTo(Screen.Chat) { inclusive = true }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (activeConversationId == null) {
            val lastConvId = activeModelSelection.getLastConversation()
            if (lastConvId > 0) activeConversationId = lastConvId
        }
    }

    fun isOn(destinationClass: kotlin.reflect.KClass<*>): Boolean =
        currentDestination?.hierarchy?.any { it.hasRoute(destinationClass) } == true

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            // QUICK-C: full-width sheet. ModalDrawerSheet caps width at 360dp
            // internally (M3 DrawerSheet sizeIn maxWidth = ContainerWidth,
            // applied AFTER the caller modifier — verified against the
            // material3 1.4.0 sources this BOM resolves), so a bare
            // fillMaxWidth on ModalDrawerSheet would NOT widen it. This
            // Surface replicates the sheet (0dp shape, DrawerBg /
            // DrawerTextPrimary, system-bars insets) at full size.
            // Gestures + scrim stay with ModalNavigationDrawer; every item
            // below is untouched.
            Surface(
                modifier = Modifier.fillMaxSize(),
                shape = RoundedCornerShape(0.dp),
                color = DrawerBg,
                contentColor = DrawerTextPrimary
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .windowInsetsPadding(DrawerDefaults.windowInsets)
                ) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Image(
                            painter = painterResource(id = com.warped.R.drawable.logo),
                            contentDescription = stringResource(R.string.cd_logo_nav),
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("Warped", color = DrawerTextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)
                    }

                    NavigationDrawerItem(
                        icon = { Icon(Icons.Filled.Add, null, tint = DrawerAccent, modifier = Modifier.size(24.dp)) },
                        label = { Text(stringResource(R.string.new_chat), color = DrawerAccent, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) },
                        selected = false,
                        colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent),
                        onClick = {
                            activeConversationId = null
                            // Close FIRST, then navigate: NewChat opens the model
                            // sheet immediately, which interrupted the concurrent
                            // close animation and left the drawer stuck open over
                            // the chat (device repro, Pixel 8, 2026-11-27).
                            scope.launch {
                                drawerState.close()
                                navController.navigate(Screen.NewChat(newChat = true)) {
                                    popUpTo(Screen.Chat) { inclusive = true }
                                }
                            }
                        }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    Text(stringResource(R.string.recents), color = DrawerTextSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
                    if (allConversations.size > 1 || searchQuery.isNotEmpty()) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            placeholder = { Text(stringResource(R.string.search_chats)) },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cd_clear_search))
                                    }
                                }
                            },
                            shape = MaterialTheme.shapes.extraLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                        if (searchQuery.isNotBlank() && searchResults?.isEmpty() == true) {
                            Text(
                                stringResource(R.string.search_no_results),
                                color = DrawerTextSecondary,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                            )
                        }
                    }

                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(conversations, key = { it.id }) { conv ->
                            var showDeleteConfirm by remember { mutableStateOf(false) }
                            val isActive = conv.id == activeConversationId
                            if (showDeleteConfirm) {
                                WarpedAlertDialog(
                                    onDismissRequest = { showDeleteConfirm = false },
                                    title = { Text(stringResource(R.string.delete_chat_title)) },
                                    text = { Text(stringResource(R.string.delete_chat_message, conv.title)) },
                                    confirmButton = {
                                        TextButton(onClick = {
                                            scope.launch {
                                                val wasActive = conv.id == activeConversationId
                                                chatRepository.deleteConversation(conv.id)
                                                showDeleteConfirm = false
                                                if (wasActive) {
                                                    activeConversationId = null
                                                    activeModelSelection.clearLastConversation()
                                                    engineManager.scheduleUnload()
                                                    navController.navigate(Screen.NewChat(newChat = true)) {
                                                        popUpTo(Screen.Chat) { inclusive = true }
                                                    }
                                                }
                                            }
                                        }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
                                    },
                                    dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text(stringResource(R.string.cancel)) } }
                                )
                            }
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isActive) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent
                                ),
                                shape = MaterialTheme.shapes.medium,
                                onClick = {
                                    activeConversationId = conv.id
                                    navController.navigate(Screen.ChatDetail(conv.id)) { launchSingleTop = true }
                                    scope.launch { drawerState.close() }
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(
                                        start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp
                                    ),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.Chat, null,
                                        tint = if (isActive) DrawerAccent else DrawerTextPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        conv.title, color = DrawerTextPrimary,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        fontSize = 14.sp,
                                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { showDeleteConfirm = true },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            Icons.Filled.Close, stringResource(R.string.delete),
                                            tint = MaterialTheme.colorScheme.error.copy(alpha = 0.7f),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // DRAWER-04: drawer-owned bulk delete. Gated on non-empty
                    // recents (T-64-01) with the per-row WarpedAlertDialog
                    // confirm intact.
                    if (allConversations.isNotEmpty() && searchQuery.isEmpty()) {
                        var showDeleteAllConfirm by remember { mutableStateOf(false) }
                        if (showDeleteAllConfirm) {
                            WarpedAlertDialog(
                                onDismissRequest = { showDeleteAllConfirm = false },
                                title = { Text(stringResource(R.string.settings_delete_chats_title)) },
                                text = { Text(pluralStringResource(R.plurals.settings_delete_chats_msg, allConversations.size, allConversations.size)) },
                                confirmButton = {
                                    TextButton(onClick = {
                                        scope.launch {
                                            chatRepository.deleteAllConversations()
                                            showDeleteAllConfirm = false
                                            activeConversationId = null
                                            activeModelSelection.clearLastConversation()
                                            engineManager.scheduleUnload()
                                            navController.navigate(Screen.NewChat(newChat = true)) {
                                                popUpTo(Screen.Chat) { inclusive = true }
                                            }
                                        }
                                    }) { Text(stringResource(R.string.settings_delete_all), color = MaterialTheme.colorScheme.error) }
                                },
                                dismissButton = { TextButton(onClick = { showDeleteAllConfirm = false }) { Text(stringResource(R.string.cancel)) } }
                            )
                        }
                        TextButton(
                            onClick = { showDeleteAllConfirm = true },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(stringResource(R.string.settings_delete_all), color = MaterialTheme.colorScheme.error) }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly) {
                        val isModels = isOn(Screen.Selector::class)
                        NavigationDrawerItem(
                            icon = { Icon(Icons.Filled.Memory, null, tint = if (isModels) DrawerAccent else DrawerTextSecondary, modifier = Modifier.size(20.dp)) },
                            label = { Text(stringResource(R.string.tab_models), color = if (isModels) DrawerAccent else DrawerTextSecondary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            selected = isModels,
                            colors = NavigationDrawerItemDefaults.colors(selectedContainerColor = DrawerSelectedBg, unselectedContainerColor = Color.Transparent),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                navController.navigate(Screen.Selector) {
                                    popUpTo(Screen.Chat) { inclusive = false }
                                    launchSingleTop = true
                                }
                                scope.launch { drawerState.close() }
                            }
                        )
                        val isHelp = isOn(Screen.Help::class)
                        NavigationDrawerItem(
                            icon = { Icon(Icons.Filled.Info, null, tint = if (isHelp) DrawerAccent else DrawerTextSecondary, modifier = Modifier.size(20.dp)) },
                            label = { Text(stringResource(R.string.help_title), color = if (isHelp) DrawerAccent else DrawerTextSecondary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            selected = isHelp,
                            colors = NavigationDrawerItemDefaults.colors(selectedContainerColor = DrawerSelectedBg, unselectedContainerColor = Color.Transparent),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                navController.navigate(Screen.Help) {
                                    popUpTo(Screen.Chat) { inclusive = false }
                                    launchSingleTop = true
                                }
                                scope.launch { drawerState.close() }
                            }
                        )
                        val isSettings = isOn(Screen.Settings::class)
                        NavigationDrawerItem(
                            icon = { Icon(Icons.Filled.Settings, null, tint = if (isSettings) DrawerAccent else DrawerTextSecondary, modifier = Modifier.size(20.dp)) },
                            label = { Text(stringResource(R.string.settings), color = if (isSettings) DrawerAccent else DrawerTextSecondary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            selected = isSettings,
                            colors = NavigationDrawerItemDefaults.colors(selectedContainerColor = DrawerSelectedBg, unselectedContainerColor = Color.Transparent),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                navController.navigate(Screen.Settings) {
                                    popUpTo(Screen.Chat) { inclusive = false }
                                    launchSingleTop = true
                                }
                                scope.launch { drawerState.close() }
                            }
                        )
                    }
                }
            }
        }
    ) {
        if (isWizardComplete == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            )
            return@ModalNavigationDrawer
        }

        NavHost(navController, startDestination = Screen.Chat) {
            // IN-04: single help-navigation target shared by all chat
            // destinations (identical lambda was pasted 3x).
            val navigateToHelp = {
                navController.navigate(Screen.Help) {
                    launchSingleTop = true
                }
            }
            composable<Screen.Chat> {
                ChatScreen(
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    onNavigateToSelector = {
                        navController.navigate(Screen.Selector) {
                            popUpTo(Screen.Selector) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                    onNavigateToCatalog = {
                        navController.navigate(Screen.HuggingFace) {
                            launchSingleTop = true
                        }
                    },
                    onNavigateToEndpoints = {
                        // 2026-10-04: the unified Models & Endpoints view
                        // hosts the "Connect to an API" endpoint form.
                        navController.navigate(Screen.Selector) {
                            launchSingleTop = true
                        }
                    },
                    onNavigateToHelp = navigateToHelp
                )
            }
            composable<Screen.NewChat> {
                ChatScreen(
                    newChat = true,
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    onNavigateToSelector = {
                        navController.navigate(Screen.Selector) {
                            popUpTo(Screen.Selector) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                    onNavigateToCatalog = {
                        navController.navigate(Screen.HuggingFace) {
                            launchSingleTop = true
                        }
                    },
                    onNavigateToEndpoints = {
                        // 2026-10-04: the unified Models & Endpoints view
                        // hosts the "Connect to an API" endpoint form.
                        navController.navigate(Screen.Selector) {
                            launchSingleTop = true
                        }
                    },
                    onNavigateToHelp = navigateToHelp
                )
            }
            composable<Screen.ChatDetail> { backStackEntry ->
                val args = backStackEntry.toRoute<Screen.ChatDetail>()
                LaunchedEffect(args.conversationId) {
                    activeConversationId = args.conversationId
                }
                ChatScreen(
                    conversationId = args.conversationId,
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    onNavigateToSelector = {
                        navController.navigate(Screen.Selector) {
                            popUpTo(Screen.Chat) { inclusive = false }
                            launchSingleTop = true
                        }
                    },
                    onNavigateToCatalog = {
                        navController.navigate(Screen.HuggingFace) {
                            launchSingleTop = true
                        }
                    },
                    onNavigateToEndpoints = {
                        // 2026-10-04: the unified Models & Endpoints view
                        // hosts the "Connect to an API" endpoint form.
                        navController.navigate(Screen.Selector) {
                            launchSingleTop = true
                        }
                    },
                    onNavigateToHelp = navigateToHelp
                )
            }
            composable<Screen.Selector> {
                UnifiedSelectorScreen(
                    onNavigateToChat = {
                        navController.navigate(Screen.NewChat(newChat = true)) {
                            popUpTo(Screen.Chat) { inclusive = true }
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
            composable<Screen.Models> {
                ModelsScreen(
                    onUseInChat = { conversationId ->
                        navController.navigate(Screen.ChatDetail(conversationId)) {
                            popUpTo(Screen.Chat) { inclusive = true }
                        }
                    },
                    onOpenHuggingFace = {
                        navController.navigate(Screen.HuggingFace) {
                            launchSingleTop = true
                        }
                    },
                    onOpenDrawer = { scope.launch { drawerState.open() } }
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
                    // API-03: system back on Settings pops — same destination
                    // the drawer back-stack would resolve to.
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
            composable<Screen.PromptLab> {
                com.warped.ui.promptlab.PromptLabScreen(onBack = { navController.popBackStack() })
            }
            composable<Screen.Benchmark> {
                com.warped.ui.benchmark.BenchmarkScreen(onBack = { navController.popBackStack() })
            }
        }
    }
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface ChatRepoEntryPoint {
    fun chatRepository(): ChatRepository
    fun activeModelSelection(): com.warped.domain.model.ActiveModelSelection
    fun engineManager(): com.warped.data.local.inference.EngineManager
    fun wizardPreferences(): WizardPreferences
}
