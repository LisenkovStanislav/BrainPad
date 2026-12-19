package com.brainpad.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MicNone
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.brainpad.app.R
import com.brainpad.app.data.network.userMessageRes
import com.brainpad.app.model.*
import com.brainpad.core.model.*
import com.brainpad.app.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesListScreen(
    state: NotesUiState,
    onAction: (NotesAction) -> Unit,
    isFavoritesTab: Boolean = false,
    isSearchVisible: Boolean = state.query.isNotEmpty(),
    onToggleSearch: () -> Unit = {},
    onCreateNoteClick: () -> Unit = {},
    onRecordVoiceClick: () -> Unit = {}
) {
    val showFabs = state.result is NotesResult.Content && !isFavoritesTab

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical),
        topBar = {
            Column(modifier = Modifier.background(MaterialTheme.colorScheme.surface)) {
                TopAppBar(
                    expandedHeight = AppSizes.topBarHeight,
                    windowInsets = WindowInsets.statusBars.only(WindowInsetsSides.Top),
                    title = {
                        Text(
                            text = if (isFavoritesTab) stringResource(R.string.nav_favorites)
                            else stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge
                        )
                    },
                    actions = {
                        IconButton(onClick = onToggleSearch) {
                            Icon(
                                imageVector = if (isSearchVisible) Icons.Default.Close else Icons.Default.Search,
                                contentDescription = stringResource(R.string.cd_search)
                            )
                        }
                        IconButton(onClick = { onAction(NotesAction.ToggleSort) }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Sort,
                                contentDescription = stringResource(R.string.cd_sort)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )

                AnimatedVisibility(visible = isSearchVisible) {
                    OutlinedTextField(
                        value = state.query,
                        onValueChange = { onAction(NotesAction.SearchQueryChanged(it)) },
                        placeholder = { Text(stringResource(R.string.search_placeholder)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null
                            )
                        },
                        trailingIcon = {
                            if (state.query.isNotEmpty()) {
                                IconButton(onClick = { onAction(NotesAction.SearchQueryChanged("")) }) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = stringResource(R.string.clear_search)
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        shape = AppShapes.pillButton,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = AppSpacing.screenPadding,
                                end = AppSpacing.screenPadding,
                                bottom = AppSpacing.m
                            )
                    )
                }
            }
        },
        floatingActionButton = {
            if (showFabs) {
                Column(
                    modifier = Modifier.padding(bottom = AppSpacing.fabAboveFloatingBar),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(AppSpacing.xl)
                ) {
                    SmallFloatingActionButton(
                        onClick = onRecordVoiceClick,
                        modifier = Modifier.size(AppSizes.fabSmallSize),
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        shape = AppShapes.fabSmall
                    ) {
                        Icon(
                            imageVector = Icons.Default.MicNone,
                            contentDescription = stringResource(R.string.cd_record_voice)
                        )
                    }
                    FloatingActionButton(
                        onClick = onCreateNoteClick,
                        modifier = Modifier.size(AppSizes.fabPrimarySize),
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        shape = AppShapes.fabPrimary
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = stringResource(R.string.cd_add_note)
                        )
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            when (val result = state.result) {
                is NotesResult.Loading -> {
                    LoadingNotesView(modifier = Modifier.fillMaxSize())
                }

                is NotesResult.Empty -> {
                    EmptyNotesContent(
                        isFavoritesTab = isFavoritesTab,
                        onCreateNoteClick = onCreateNoteClick,
                        onRecordVoiceClick = onRecordVoiceClick,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                top = innerPadding.calculateTopPadding(),
                                bottom = innerPadding.calculateBottomPadding() + AppSpacing.fabAboveFloatingBar
                            )
                    )
                }

                is NotesResult.EmptySearch -> {
                    EmptySearchNotesContent(
                        query = result.query,
                        onClearSearchClick = { onAction(NotesAction.SearchQueryChanged("")) },
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                top = innerPadding.calculateTopPadding(),
                                bottom = innerPadding.calculateBottomPadding() + AppSpacing.fabAboveFloatingBar
                            )
                    )
                }

                is NotesResult.Error -> {
                    NoteNotFoundContent(
                        noteId = result.notFoundId,
                        networkError = result.networkError,
                        onBackToAllNotesClick = { onAction(NotesAction.RetrySearch) },
                        onReauthorizeClick = { onAction(NotesAction.ReauthorizeAndRetry) },
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                top = innerPadding.calculateTopPadding(),
                                bottom = innerPadding.calculateBottomPadding() + AppSpacing.fabAboveFloatingBar
                            )
                    )
                }

                is NotesResult.Content -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = innerPadding.calculateTopPadding()),
                        contentPadding = PaddingValues(
                            start = AppSpacing.screenPadding,
                            end = AppSpacing.screenPadding,
                            top = AppSpacing.m,
                            bottom = innerPadding.calculateBottomPadding() + AppSpacing.listBottomFloatingBarPadding
                        ),
                        verticalArrangement = Arrangement.spacedBy(AppSpacing.xl)
                    ) {
                        items(
                            count = result.notes.size,
                            key = { index -> result.notes[index].id }
                        ) { index ->
                            val note = result.notes[index]
                            NoteCard(
                                note = note,
                                onClick = { onAction(NotesAction.OpenNote(note.id)) }
                            )
                        }

                        if (state.nextCursor != null || state.appendLoading || state.appendError != null) {
                            item(key = "pagination_footer") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = AppSpacing.m),
                                    contentAlignment = Alignment.Center
                                ) {
                                    when {
                                        state.appendLoading -> {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(AppSizes.iconLarge),
                                                strokeWidth = AppSizes.borderThin
                                            )
                                        }
                                        state.appendError != null -> {
                                            Column(
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(AppSpacing.s)
                                            ) {
                                                Text(
                                                    text = stringResource(state.appendError.userMessageRes()),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.error,
                                                    textAlign = TextAlign.Center
                                                )
                                                FilledTonalButton(
                                                    onClick = { onAction(NotesAction.LoadMore) },
                                                    shape = AppShapes.pillButton
                                                ) {
                                                    Text(stringResource(R.string.retry_page_load))
                                                }
                                            }
                                        }
                                        state.nextCursor != null -> {
                                            FilledTonalButton(
                                                onClick = { onAction(NotesAction.LoadMore) },
                                                shape = AppShapes.pillButton
                                            ) {
                                                Text(stringResource(R.string.load_more))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun EmptySearchNotesContent(
    query: String,
    onClearSearchClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AppSpacing.emptyScreenHorizontal, vertical = AppSpacing.m),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(AppSizes.errorIconCircleSize)
        )
        Spacer(modifier = Modifier.height(AppSpacing.screenPadding))
        Text(
            text = stringResource(R.string.empty_search_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(AppSpacing.m))
        Text(
            text = stringResource(R.string.empty_search_subtitle, query),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(AppSpacing.screenPadding))
        FilledTonalButton(
            onClick = onClearSearchClick,
            shape = AppShapes.pillButton,
            modifier = Modifier.height(AppSizes.touchTargetMin)
        ) {
            Text(
                text = stringResource(R.string.clear_search),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun EmptyNotesContent(
    isFavoritesTab: Boolean = false,
    onCreateNoteClick: () -> Unit = {},
    onRecordVoiceClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val isCompactHeight = maxHeight < AppSizes.compactHeightThreshold
        val illustrationScale = if (isCompactHeight) {
            AppTokens.scaleCompactIllustration
        } else {
            AppTokens.scaleNormalIllustration
        }
        val illustrationContainerSize = if (isCompactHeight) {
            AppSizes.illustrationBoxCompact
        } else {
            AppSizes.illustrationBox
        }
        val sectionGap = if (isCompactHeight) AppSpacing.m else AppSpacing.sectionSpacing
        val textGap = if (isCompactHeight) AppSpacing.xs else AppSpacing.xl

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AppSpacing.emptyScreenHorizontal, vertical = AppSpacing.m),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier.size(illustrationContainerSize),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(AppSizes.illustrationBox)
                        .scale(illustrationScale),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(
                                width = AppSizes.illustrationBgWidth,
                                height = AppSizes.illustrationBgHeight
                            )
                            .clip(shape = AppShapes.illustrationBg)
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                    )

                    Surface(
                        modifier = Modifier.size(
                            width = AppSizes.notebookWidth,
                            height = AppSizes.notebookHeight
                        ),
                        shape = AppShapes.notebook,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shadowElevation = AppSizes.elevationSmall
                    ) {
                        Row {
                            Box(
                                modifier = Modifier
                                    .padding(start = AppSpacing.m)
                                    .width(AppSizes.notebookSpineWidth)
                                    .fillMaxHeight()
                                    .alpha(AppTokens.alphaSpine)
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(
                                        top = AppSpacing.notebookTopPadding,
                                        start = AppSpacing.xxl,
                                        end = AppSpacing.xl
                                    ),
                                verticalArrangement = Arrangement.spacedBy(AppSpacing.s)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .padding(bottom = AppSpacing.xs)
                                        .fillMaxWidth(AppTokens.fractionLineMedium)
                                        .height(AppSizes.notebookLineThick)
                                        .clip(AppShapes.lineMedium)
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(AppTokens.fractionLineWide)
                                        .height(AppSizes.notebookLineThin)
                                        .clip(AppShapes.lineSmall)
                                        .alpha(AppTokens.alphaNotebookLine)
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(AppTokens.fractionLineShort)
                                        .height(AppSizes.notebookLineThin)
                                        .clip(AppShapes.lineSmall)
                                        .alpha(AppTokens.alphaNotebookLine)
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .offset(
                                x = AppSizes.audioBadgeOffsetX,
                                y = AppSizes.audioBadgeOffsetY
                            )
                            .size(AppSizes.audioBadgeSize)
                            .clip(AppShapes.audioBadge)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isFavoritesTab) Icons.Default.Star else Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(AppSizes.iconMedium)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(sectionGap))

            Text(
                text = if (isFavoritesTab) stringResource(R.string.no_favorites_title)
                else stringResource(R.string.no_notes_title),
                style = if (isCompactHeight) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(textGap))

            Text(
                text = if (isFavoritesTab) stringResource(R.string.no_favorites_subtitle)
                else stringResource(R.string.no_notes_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            if (!isFavoritesTab) {
                Spacer(modifier = Modifier.height(sectionGap))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.xl),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onCreateNoteClick,
                        modifier = Modifier.height(AppSizes.touchTargetMin),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        shape = AppShapes.pillButton
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(AppSizes.iconSmall)
                        )
                        Spacer(modifier = Modifier.width(AppSpacing.m))
                        Text(
                            text = stringResource(R.string.create_note),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    FilledTonalIconButton(
                        onClick = onRecordVoiceClick,
                        modifier = Modifier.size(AppSizes.touchTargetMin),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.MicNone,
                            contentDescription = stringResource(R.string.cd_record_voice)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun NoteCard(
    note: Note,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val locale = LocalConfiguration.current.locales[0]

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick, role = Role.Button)
            .semantics(mergeDescendants = true) {},
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        shape = AppShapes.card
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = AppSpacing.xl, horizontal = AppSpacing.screenPadding),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.m)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.s)
                ) {
                    if (note.isFavorite) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(AppSizes.iconSmall)
                        )
                    }
                    Text(
                        text = if (note.title.isNotBlank()) note.title else stringResource(R.string.no_name),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(AppSpacing.m))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.xs)
                ) {
                    val shareMeta = note.shareMeta
                    if (shareMeta != null) {
                        val isPending = shareMeta.syncStatus != SyncStatus.SYNCED
                        Surface(
                            shape = AppShapes.dateBadge,
                            color = if (isPending) {
                                MaterialTheme.colorScheme.tertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.primaryContainer
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(
                                    horizontal = AppSpacing.s,
                                    vertical = AppSpacing.xs
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(AppSpacing.xs)
                            ) {
                                Icon(
                                    imageVector = if (isPending) Icons.Default.CloudOff else Icons.Default.CloudDone,
                                    contentDescription = null,
                                    tint = if (isPending) {
                                        MaterialTheme.colorScheme.onTertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                                    modifier = Modifier.size(AppSizes.iconSmall)
                                )
                                Text(
                                    text = if (isPending) {
                                        stringResource(R.string.sync_status_pending)
                                    } else {
                                        stringResource(R.string.sync_status_synced)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isPending) {
                                        MaterialTheme.colorScheme.onTertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    }
                                )
                            }
                        }
                    }

                    Surface(
                        shape = AppShapes.dateBadge,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Text(
                            text = SimpleDateFormat("MMM d", locale).format(Date(note.timestamp)),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(
                                horizontal = AppSpacing.m,
                                vertical = AppSpacing.xs
                            )
                        )
                    }
                }
            }

            Text(
                text = note.content,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Preview(showBackground = true, name = "1. Content State")
@Composable
private fun NotesListScreenContentPreview() {
    BrainPadTheme(colorPalette = AppColorPalette.DEFAULT) {
        NotesListScreen(
            state = NotesUiState(
                result = NotesResult.Content(
                    notes = listOf(
                        Note(id = "1", title = "Design sync", content = "Simplify onboarding to three steps.", isFavorite = true),
                        Note(
                            id = "2",
                            title = "Weekend reset",
                            content = "Pick up coffee beans, repot the monstera.",
                            shareMeta = SharedNoteMeta(
                                noteOwnerId = "2",
                                deepLinkUrl = "brainpad://note/2",
                                expiresAt = System.currentTimeMillis() + 600000L,
                                lastSyncedAt = System.currentTimeMillis(),
                                syncStatus = SyncStatus.PENDING
                            )
                        )
                    )
                )
            ),
            onAction = {}
        )
    }
}

@Preview(showBackground = true, name = "2. Empty State")
@Composable
private fun NotesListScreenEmptyPreview() {
    BrainPadTheme(colorPalette = AppColorPalette.DEFAULT) {
        NotesListScreen(
            state = NotesUiState(result = NotesResult.Empty),
            onAction = {}
        )
    }
}

@Preview(showBackground = true, name = "3. Empty Search State")
@Composable
private fun NotesListScreenEmptySearchPreview() {
    BrainPadTheme(colorPalette = AppColorPalette.DEFAULT) {
        NotesListScreen(
            state = NotesUiState(
                query = "Kotlin Flow",
                result = NotesResult.EmptySearch(query = "Kotlin Flow")
            ),
            onAction = {}
        )
    }
}

@Preview(showBackground = true, name = "4. Error State")
@Composable
private fun NotesListScreenErrorPreview() {
    BrainPadTheme(colorPalette = AppColorPalette.DEFAULT) {
        NotesListScreen(
            state = NotesUiState(result = NotesResult.Error(notFoundId = "999")),
            onAction = {}
        )
    }
}

@Preview(showBackground = true, name = "5. Loading State")
@Composable
private fun NotesListScreenLoadingPreview() {
    BrainPadTheme(colorPalette = AppColorPalette.DEFAULT) {
        NotesListScreen(
            state = NotesUiState(result = NotesResult.Loading),
            onAction = {}
        )
    }
}