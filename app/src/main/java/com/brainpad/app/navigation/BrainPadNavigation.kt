package com.brainpad.app.navigation

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.adaptive.navigation.BackNavigationBehavior
import androidx.compose.material3.adaptive.navigation3.ListDetailSceneStrategy
import androidx.compose.material3.adaptive.navigation3.rememberListDetailSceneStrategy
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.brainpad.app.R
import com.brainpad.app.data.network.ConnectivityObserver
import com.brainpad.app.model.*
import com.brainpad.app.ui.screens.NoteDetailScreen
import com.brainpad.app.ui.screens.NoteEditScreen
import com.brainpad.app.ui.screens.NotesListScreen
import com.brainpad.app.ui.screens.SettingsScreen
import com.brainpad.app.ui.theme.*
import com.brainpad.app.viewmodel.NotesView
import java.util.UUID

enum class AppSection(
    @StringRes val labelRes: Int,
    val icon: ImageVector
) {
    ALL_NOTES(R.string.nav_all_notes, Icons.Default.Description),
    FAVORITES(R.string.nav_favorites, Icons.Default.Star),
    SETTINGS(R.string.nav_settings, Icons.Default.Settings)
}

fun NavBackStack<NavKey>.selectNote(id: String) {
    while (size > 1 && (last() is NoteDetailKey || last() is NoteEditKey)) {
        removeLastOrNull()
    }
    add(NoteDetailKey(id))
}

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun BrainPadApp(
    viewModel: NotesView,
    deepLinkNoteId: String? = null,
    onDeepLinkConsumed: () -> Unit = {},
    onShareNote: (String) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val connectivityObserver = remember(context) { ConnectivityObserver(context) }
    val isOnline by connectivityObserver.observe().collectAsStateWithLifecycle(
        initialValue = connectivityObserver.isCurrentlyOnline()
    )

    SideEffect {
        viewModel.setOnlineStatus(isOnline)
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val backStack = rememberNavBackStack(NoteListKey)
    var isForwardTransition by remember { mutableStateOf(true) }
    var isSearchVisible by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(uiState.query) {
        if (uiState.query.isNotEmpty()) {
            isSearchVisible = true
        }
    }

    val onToggleSearch = {
        if (isSearchVisible && uiState.query.isNotEmpty()) {
            viewModel.onAction(NotesAction.SearchQueryChanged(""))
        }
        isSearchVisible = !isSearchVisible
    }

    val adaptiveInfo = currentWindowAdaptiveInfoV2()
    val directive = calculatePaneScaffoldDirective(adaptiveInfo).copy(
        horizontalPartitionSpacerSize = AppSizes.borderThin
    )
    val isWideScreen = directive.maxHorizontalPartitions > 1
    val listDetailStrategy = rememberListDetailSceneStrategy<NavKey>(
        directive = directive,
        backNavigationBehavior = BackNavigationBehavior.PopLatest
    )

    val currentSection = when {
        backStack.any { it is SettingsKey } -> AppSection.SETTINGS
        backStack.any { it is FavoritesListKey } -> AppSection.FAVORITES
        else -> AppSection.ALL_NOTES
    }

    val onSelectSection: (AppSection) -> Unit = { target ->
        val current = when {
            backStack.any { it is SettingsKey } -> AppSection.SETTINGS
            backStack.any { it is FavoritesListKey } -> AppSection.FAVORITES
            else -> AppSection.ALL_NOTES
        }
        if (target != current) {
            isForwardTransition = target.ordinal > current.ordinal
            val openRightPane = if (isWideScreen) {
                backStack.lastOrNull { it is NoteDetailKey || it is NoteEditKey }
            } else {
                null
            }
            while (backStack.size > 1) {
                backStack.removeLastOrNull()
            }
            when (target) {
                AppSection.ALL_NOTES -> Unit
                AppSection.FAVORITES -> backStack.add(FavoritesListKey)
                AppSection.SETTINGS -> backStack.add(SettingsKey)
            }
            if (openRightPane != null) {
                backStack.add(openRightPane)
            }
        }
    }

    val topKey = backStack.lastOrNull()
    val showBottomBar = isWideScreen || topKey is NoteListKey || topKey is FavoritesListKey || topKey is SettingsKey

    LaunchedEffect(deepLinkNoteId) {
        deepLinkNoteId?.let { targetId ->
            isForwardTransition = true
            viewModel.openNote(targetId)
            while (backStack.size > 1) {
                backStack.removeLastOrNull()
            }
            viewModel.openNote(targetId, forceRemote = true)
            backStack.selectNote(targetId)
            onDeepLinkConsumed()
        }
    }

    LaunchedEffect(uiState.userMessageRes) {
        uiState.userMessageRes?.let { resId ->
            snackbarHostState.showSnackbar(context.getString(resId))
            viewModel.onAction(NotesAction.MessageShown)
        }
    }

    BrainPadTheme(
        themeMode = uiState.themeMode,
        colorPalette = uiState.colorPalette
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.outlineVariant
            ) {
                NavDisplay(
                    backStack = backStack,
                    onBack = {
                        if (backStack.lastOrNull() is NoteDetailKey) {
                            viewModel.onAction(NotesAction.CloseNote)
                        }
                        backStack.removeLastOrNull()
                    },
                    sceneStrategies = listOf(listDetailStrategy),
                    entryDecorators = listOf(
                        rememberSaveableStateHolderNavEntryDecorator(),
                        rememberViewModelStoreNavEntryDecorator()
                    ),
                    transitionSpec = {
                        if (isForwardTransition) {
                            slideInHorizontally { it } togetherWith slideOutHorizontally { -it }
                        } else {
                            slideInHorizontally { -it } togetherWith slideOutHorizontally { it }
                        }
                    },
                    popTransitionSpec = {
                        slideInHorizontally { -it } togetherWith slideOutHorizontally { it }
                    },
                    predictivePopTransitionSpec = {
                        slideInHorizontally { -it } togetherWith slideOutHorizontally { it }
                    },
                    entryProvider = { key ->
                        when (key) {
                            is NoteListKey -> NavEntry(
                                key = key,
                                metadata = ListDetailSceneStrategy.listPane(
                                    sceneKey = "notes_scene",
                                    detailPlaceholder = { DetailPlaceholderView() }
                                )
                            ) {
                                NotesListScreen(
                                    state = uiState,
                                    isFavoritesTab = false,
                                    isSearchVisible = isSearchVisible,
                                    onToggleSearch = onToggleSearch,
                                    onAction = { action ->
                                        when (action) {
                                            is NotesAction.OpenNote -> {
                                                isForwardTransition = true
                                                viewModel.onAction(action)
                                                backStack.selectNote(action.noteId)
                                            }
                                            else -> viewModel.onAction(action)
                                        }
                                    },
                                    onCreateNoteClick = {
                                        isForwardTransition = true
                                        val newId = UUID.randomUUID().toString()
                                        backStack.add(NoteEditKey(newId))
                                    }
                                )
                            }

                            is FavoritesListKey -> NavEntry(
                                key = key,
                                metadata = ListDetailSceneStrategy.listPane(
                                    sceneKey = "notes_scene",
                                    detailPlaceholder = { DetailPlaceholderView() }
                                )
                            ) {
                                val filteredResult = when (val res = uiState.result) {
                                    is NotesResult.Content -> {
                                        val favs = res.notes.filter { it.isFavorite }
                                        if (favs.isEmpty()) {
                                            if (uiState.query.isNotBlank()) {
                                                NotesResult.EmptySearch(uiState.query)
                                            } else {
                                                NotesResult.Empty
                                            }
                                        } else {
                                            NotesResult.Content(favs)
                                        }
                                    }
                                    else -> res
                                }
                                val favoritesUiState = uiState.copy(result = filteredResult)

                                NotesListScreen(
                                    state = favoritesUiState,
                                    isFavoritesTab = true,
                                    isSearchVisible = isSearchVisible,
                                    onToggleSearch = onToggleSearch,
                                    onAction = { action ->
                                        when (action) {
                                            is NotesAction.OpenNote -> {
                                                isForwardTransition = true
                                                viewModel.onAction(action)
                                                backStack.selectNote(action.noteId)
                                            }
                                            else -> viewModel.onAction(action)
                                        }
                                    },
                                    onCreateNoteClick = {
                                        isForwardTransition = true
                                        val newId = UUID.randomUUID().toString()
                                        backStack.add(NoteEditKey(newId))
                                    }
                                )
                            }

                            is SettingsKey -> NavEntry(
                                key = key,
                                metadata = ListDetailSceneStrategy.listPane(
                                    sceneKey = "notes_scene",
                                    detailPlaceholder = { DetailPlaceholderView() }
                                )
                            ) {
                                SettingsScreen(
                                    themeMode = uiState.themeMode,
                                    colorPalette = uiState.colorPalette,
                                    onThemeModeChange = { mode ->
                                        viewModel.onAction(NotesAction.ChangeThemeMode(mode))
                                    },
                                    onColorPaletteChange = { palette ->
                                        viewModel.onAction(NotesAction.ChangeColorPalette(palette))
                                    }
                                )
                            }

                            is NoteDetailKey -> NavEntry(
                                key = key,
                                metadata = ListDetailSceneStrategy.detailPane(sceneKey = "notes_scene")
                            ) {
                                LaunchedEffect(key.noteId) {
                                    viewModel.openNote(key.noteId)
                                }

                                val activeForThisScreen = uiState.activeNote?.takeIf { it.id == key.noteId }

                                var retainedNote by remember(key.noteId) {
                                    mutableStateOf(
                                        activeForThisScreen
                                            ?: (uiState.result as? NotesResult.Content)
                                                ?.notes?.find { it.id == key.noteId }
                                            ?: viewModel.getNoteById(key.noteId)
                                    )
                                }

                                if (activeForThisScreen != null) {
                                    retainedNote = activeForThisScreen
                                }

                                val displayNote = if (uiState.isDetailLoading) null else (activeForThisScreen ?: retainedNote)

                                NoteDetailScreen(
                                    noteId = key.noteId,
                                    note = displayNote,
                                    isLoading = uiState.isDetailLoading && displayNote == null,
                                    isRefreshing = uiState.isRefreshing,
                                    isCacheStale = uiState.isCacheStale,
                                    networkError = uiState.detailError,
                                    onBackClick = {
                                        viewModel.onAction(NotesAction.CloseNote)
                                        backStack.removeLastOrNull()
                                    },
                                    onRetryClick = {
                                        viewModel.openNote(key.noteId, forceRemote = true)
                                    },
                                    onRefreshClick = {
                                        viewModel.refreshActiveNote(noteId = key.noteId, isManual = true)
                                    },
                                    onEditClick = { id ->
                                        isForwardTransition = true
                                        backStack.add(NoteEditKey(id))
                                    },
                                    onShareClick = { id ->
                                        viewModel.exportNoteForSharing(
                                            noteId = id,
                                            onExportSuccess = onShareNote
                                        )
                                    },
                                    onToggleFavoriteClick = { id ->
                                        viewModel.onAction(NotesAction.ToggleFavorite(id))
                                    },
                                    onScheduleReminderClick = { id, delayMs ->
                                        viewModel.onAction(NotesAction.ScheduleReminder(id, delayMs))
                                    },
                                    onCancelReminderClick = { id ->
                                        viewModel.onAction(NotesAction.CancelReminder(id))
                                    }
                                )
                            }

                            is NoteEditKey -> NavEntry(
                                key = key,
                                metadata = ListDetailSceneStrategy.detailPane(sceneKey = "notes_scene")
                            ) {
                                val existingNote = uiState.activeNote?.takeIf { it.id == key.noteId }
                                    ?: (uiState.result as? NotesResult.Content)
                                        ?.notes?.find { it.id == key.noteId }
                                    ?: viewModel.getNoteById(key.noteId)

                                NoteEditScreen(
                                    noteId = key.noteId,
                                    initialTitle = existingNote?.title.orEmpty(),
                                    initialContent = existingNote?.content.orEmpty(),
                                    onBackClick = { backStack.removeLastOrNull() },
                                    onSaveClick = { newTitle, newContent ->
                                        viewModel.onAction(NotesAction.SaveNote(key.noteId, newTitle, newContent))
                                        backStack.removeLastOrNull()
                                        if (backStack.lastOrNull() !is NoteDetailKey) {
                                            isForwardTransition = true
                                            backStack.selectNote(key.noteId)
                                        }
                                    }
                                )
                            }

                            else -> NavEntry(key = key) {}
                        }
                    }
                )
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = AppSpacing.snackbarAboveFloatingBar)
            ) { data ->
                Surface(
                    shape = AppShapes.pillButton,
                    color = SnackbarContainerColor,
                    contentColor = SnackbarContentColor,
                    shadowElevation = AppSizes.strokeMedium
                ) {
                    Text(
                        text = data.visuals.message,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(
                            horizontal = AppSpacing.cardPadding,
                            vertical = AppSpacing.l
                        )
                    )
                }
            }

            AnimatedVisibility(
                visible = showBottomBar,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(
                    if (isWideScreen) Alignment.BottomStart else Alignment.BottomCenter
                )
            ) {
                Box(
                    modifier = if (isWideScreen) {
                        Modifier.width(directive.defaultPanePreferredWidth)
                    } else {
                        Modifier.fillMaxWidth()
                    },
                    contentAlignment = Alignment.Center
                ) {
                    FloatingBottomBar(
                        currentSection = currentSection,
                        onSelectSection = onSelectSection
                    )
                }
            }
        }
    }
}

@Composable
fun FloatingBottomBar(
    currentSection: AppSection,
    onSelectSection: (AppSection) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = AppSpacing.screenPadding, vertical = AppSpacing.m)
            .widthIn(max = AppSizes.floatingBarMaxWidth)
            .fillMaxWidth()
            .height(AppSizes.floatingBarHeight),
        shape = AppShapes.pillButton,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = AppTokens.alphaFloatingBar),
        border = BorderStroke(
            width = AppSizes.borderThin,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = AppTokens.alphaFloatingBarBorder)
        ),
        shadowElevation = AppSizes.elevationLarge
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = AppSpacing.xs, vertical = AppSpacing.xs),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppSection.entries.forEach { section ->
                val selected = currentSection == section
                val contentColor = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(AppShapes.pillButton)
                        .background(
                            if (selected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = AppTokens.alphaSelectedTab)
                            } else {
                                MaterialTheme.colorScheme.surface.copy(alpha = 0f)
                            }
                        )
                        .clickable(
                            role = Role.Tab,
                            onClick = { onSelectSection(section) }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = section.icon,
                            contentDescription = stringResource(section.labelRes),
                            tint = contentColor,
                            modifier = Modifier.size(AppSizes.iconSmall)
                        )
                        Text(
                            text = stringResource(section.labelRes),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailPlaceholderView() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(AppSpacing.m)
        ) {
            Icon(
                imageVector = Icons.Default.Description,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = AppTokens.alphaNotebookLine),
                modifier = Modifier.size(AppSizes.errorIconCircleSize)
            )
            Text(
                text = stringResource(R.string.detail_placeholder),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}