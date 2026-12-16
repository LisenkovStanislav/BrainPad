package com.brainpad.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import com.brainpad.app.R
import com.brainpad.app.data.network.NetworkError
import com.brainpad.app.model.Note
import com.brainpad.app.model.SyncStatus
import com.brainpad.app.ui.theme.AppShapes
import com.brainpad.app.ui.theme.AppSizes
import com.brainpad.app.ui.theme.AppSpacing
import java.text.SimpleDateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteDetailScreen(
    noteId: String,
    note: Note?,
    isLoading: Boolean = false,
    isRefreshing: Boolean = false,
    isCacheStale: Boolean = false,
    networkError: NetworkError? = null,
    onBackClick: () -> Unit,
    onRetryClick: () -> Unit = onBackClick,
    onRefreshClick: () -> Unit = {},
    onEditClick: (String) -> Unit,
    onShareClick: (String) -> Unit,
    onToggleFavoriteClick: (String) -> Unit = {}
) {
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets.statusBars.only(WindowInsetsSides.Top),
                title = {
                    Text(
                        text = stringResource(R.string.detail_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                actions = {
                    if (note != null) {
                        if (note.shareMeta != null) {
                            IconButton(
                                onClick = onRefreshClick,
                                enabled = !isRefreshing
                            ) {
                                if (isRefreshing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(AppSizes.iconSmall),
                                        strokeWidth = AppSizes.borderThin
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = stringResource(R.string.cd_refresh)
                                    )
                                }
                            }
                        }
                        IconButton(onClick = { onToggleFavoriteClick(note.id) }) {
                            Icon(
                                imageVector = if (note.isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                                contentDescription = stringResource(R.string.cd_toggle_favorite),
                                tint = if (note.isFavorite) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface
                            )
                        }
                        IconButton(onClick = { onEditClick(note.id) }) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = stringResource(R.string.cd_edit_note)
                            )
                        }
                        IconButton(onClick = { onShareClick(note.id) }) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = stringResource(R.string.cd_share)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        when {
            isLoading -> {
                LoadingNotesView(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                )
            }
            note == null -> {
                NoteNotFoundContent(
                    noteId = noteId,
                    networkError = networkError,
                    onBackToAllNotesClick = if (networkError != null && networkError !is NetworkError.NotFound) {
                        onRetryClick
                    } else {
                        onBackClick
                    },
                    onReauthorizeClick = onRetryClick,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                )
            }
            else -> {
                val locale = LocalConfiguration.current.locales[0]
                val shareMeta = note.shareMeta

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(AppSpacing.screenPadding)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(AppSpacing.screenPadding)
                ) {
                    AnimatedVisibility(
                        visible = shareMeta != null && (isCacheStale || shareMeta.syncStatus != SyncStatus.SYNCED)
                    ) {
                        val lastSynced = shareMeta?.lastSyncedAt
                        val bannerText = if (shareMeta?.syncStatus == SyncStatus.PENDING) {
                            stringResource(R.string.msg_note_export_queued_offline)
                        } else if (lastSynced != null) {
                            val formattedTime = SimpleDateFormat("HH:mm:ss", locale).format(Date(lastSynced))
                            stringResource(R.string.stale_cache_banner, formattedTime)
                        } else {
                            stringResource(R.string.stale_cache_never_synced)
                        }

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = AppShapes.dateBadge,
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = AppSpacing.xl, vertical = AppSpacing.s),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.m)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.History,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.size(AppSizes.iconSmall)
                                    )
                                    Text(
                                        text = bannerText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                                TextButton(onClick = onRefreshClick) {
                                    Text(
                                        text = stringResource(R.string.refresh_action),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (note.title.isNotBlank()) note.title else stringResource(R.string.no_name),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f, fill = false)
                        )

                        Spacer(modifier = Modifier.width(AppSpacing.m))

                        Surface(
                            shape = AppShapes.dateBadge,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(
                                text = SimpleDateFormat("MMM d", locale).format(Date(note.timestamp)),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(
                                    horizontal = AppSpacing.m,
                                    vertical = AppSpacing.xs
                                )
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Text(
                        text = note.content,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    if (!note.aiSummary.isNullOrBlank()) {
                        Surface(
                            shape = AppShapes.card,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(AppSpacing.screenPadding),
                                verticalArrangement = Arrangement.spacedBy(AppSpacing.s)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.s)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(AppSizes.iconSmall)
                                    )
                                    Text(
                                        text = stringResource(R.string.ai_summary_section_title),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                                Text(
                                    text = note.aiSummary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }

                    if (shareMeta != null) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(
                            text = stringResource(R.string.share_meta_section_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Surface(
                            shape = AppShapes.card,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(AppShapes.card)
                                .clickable(
                                    role = Role.Button,
                                    onClick = { onShareClick(note.id) }
                                )
                        ) {
                            Row(
                                modifier = Modifier.padding(AppSpacing.xl),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(AppSpacing.m)
                            ) {
                                val isPending = shareMeta.syncStatus != SyncStatus.SYNCED
                                Icon(
                                    imageVector = if (isPending) Icons.Default.CloudOff else Icons.Default.CloudDone,
                                    contentDescription = null,
                                    tint = if (isPending) {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    modifier = Modifier.size(AppSizes.iconMedium)
                                )
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(AppSpacing.xs)
                                ) {
                                    Text(
                                        text = shareMeta.deepLinkUrl,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    val expiresFormatted = SimpleDateFormat("MMM d, yyyy HH:mm", locale)
                                        .format(Date(shareMeta.expiresAt))
                                    Text(
                                        text = stringResource(R.string.share_meta_expires_at, expiresFormatted),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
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