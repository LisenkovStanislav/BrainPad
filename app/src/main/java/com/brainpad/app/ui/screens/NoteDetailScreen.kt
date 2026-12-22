package com.brainpad.app.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import com.brainpad.app.R
import com.brainpad.app.background.ReminderNotificationHelper
import com.brainpad.core.model.NetworkError
import com.brainpad.core.model.Note
import com.brainpad.core.model.ReminderStatus
import com.brainpad.core.model.SyncStatus
import com.brainpad.app.ui.theme.AppShapes
import com.brainpad.app.ui.theme.AppSizes
import com.brainpad.app.ui.theme.AppSpacing
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import com.brainpad.app.audio.VoicePlayerCard
import com.brainpad.app.audio.extractVoiceFileName
import androidx.compose.material.icons.filled.Delete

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
    onToggleFavoriteClick: (String) -> Unit = {},
    onScheduleReminderClick: (noteId: String, triggerAtMillis: Long) -> Unit = { _, _ -> },
    onCancelReminderClick: (noteId: String) -> Unit = {},
    onDeleteClick: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = {}
    )

    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    var showTimePicker by rememberSaveable { mutableStateOf(false) }
    var selectedDateUtcMillis by rememberSaveable { mutableStateOf<Long?>(null) }

    val openReminderPicker = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !ReminderNotificationHelper.canPostNotifications(context)
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        showDatePicker = true
    }

    var showDeleteDialog by rememberSaveable { mutableStateOf(false) }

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
                        IconButton(onClick = { showDeleteDialog = true }) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = stringResource(R.string.cd_delete_note),
                                tint = MaterialTheme.colorScheme.error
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
                            val formattedTime = SimpleDateFormat("HH:mm", locale).format(Date(lastSynced))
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

                    val voiceFileName = remember(note.content) { extractVoiceFileName(note.content) }
                    if (voiceFileName != null) {
                        VoicePlayerCard(fileName = voiceFileName)
                    }

                    val aiSummary = note.aiSummary
                    if (!aiSummary.isNullOrBlank()) {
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
                                    text = aiSummary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Text(
                        text = stringResource(R.string.reminder_section_title),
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
                                onClick = openReminderPicker
                            )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(AppSpacing.xl),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val formattedReminderDateTime = note.reminderAt?.let {
                                SimpleDateFormat("dd MMM yyyy, HH:mm", locale).format(Date(it))
                            }.orEmpty()

                            val statusText = when {
                                note.reminderAt != null && note.reminderStatus == ReminderStatus.SCHEDULED ->
                                    stringResource(R.string.reminder_status_scheduled, formattedReminderDateTime)
                                note.reminderAt != null && note.reminderStatus == ReminderStatus.COMPLETED ->
                                    stringResource(R.string.reminder_status_completed, formattedReminderDateTime)
                                else -> stringResource(R.string.reminder_select_date_time)
                            }

                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(AppSpacing.m)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Alarm,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(AppSizes.iconMedium)
                                )
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            if (note.reminderAt != null && note.reminderStatus == ReminderStatus.SCHEDULED) {
                                IconButton(onClick = { onCancelReminderClick(note.id) }) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = stringResource(R.string.reminder_cancel_action),
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            } else {
                                TextButton(onClick = openReminderPicker) {
                                    Text(
                                        text = stringResource(R.string.reminder_choose_button),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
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

                if (showDatePicker) {
                    val initialDateMillis = note.reminderAt ?: System.currentTimeMillis()
                    val datePickerState = rememberDatePickerState(
                        initialSelectedDateMillis = initialDateMillis
                    )

                    DatePickerDialog(
                        onDismissRequest = { showDatePicker = false },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    selectedDateUtcMillis = datePickerState.selectedDateMillis ?: System.currentTimeMillis()
                                    showDatePicker = false
                                    showTimePicker = true
                                }
                            ) {
                                Text(stringResource(R.string.reminder_next_action))
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showDatePicker = false }) {
                                Text(stringResource(R.string.reminder_cancel_action))
                            }
                        }
                    ) {
                        DatePicker(state = datePickerState)
                    }
                }

                if (showTimePicker) {
                    val initialCal = Calendar.getInstance().apply {
                        timeInMillis = note.reminderAt ?: (System.currentTimeMillis() + 60_000L)
                    }
                    val timePickerState = rememberTimePickerState(
                        initialHour = initialCal.get(Calendar.HOUR_OF_DAY),
                        initialMinute = initialCal.get(Calendar.MINUTE),
                        is24Hour = true
                    )

                    AlertDialog(
                        onDismissRequest = { showTimePicker = false },
                        title = { Text(stringResource(R.string.reminder_pick_time_title)) },
                        text = {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                TimePicker(state = timePickerState)
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                                        timeInMillis = selectedDateUtcMillis ?: System.currentTimeMillis()
                                    }
                                    val targetLocalCal = Calendar.getInstance().apply {
                                        set(Calendar.YEAR, utcCal.get(Calendar.YEAR))
                                        set(Calendar.MONTH, utcCal.get(Calendar.MONTH))
                                        set(Calendar.DAY_OF_MONTH, utcCal.get(Calendar.DAY_OF_MONTH))
                                        set(Calendar.HOUR_OF_DAY, timePickerState.hour)
                                        set(Calendar.MINUTE, timePickerState.minute)
                                        set(Calendar.SECOND, 0)
                                        set(Calendar.MILLISECOND, 0)
                                    }
                                    showTimePicker = false
                                    onScheduleReminderClick(note.id, targetLocalCal.timeInMillis)
                                }
                            ) {
                                Text(stringResource(R.string.reminder_confirm_action))
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showTimePicker = false }) {
                                Text(stringResource(R.string.reminder_cancel_action))
                            }
                        }
                    )
                }

                if (showDeleteDialog) {
                    AlertDialog(
                        onDismissRequest = { showDeleteDialog = false },
                        title = { Text(stringResource(R.string.delete_note_title)) },
                        text = { Text(stringResource(R.string.delete_note_message)) },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    showDeleteDialog = false
                                    onDeleteClick(note.id)
                                }
                            ) {
                                Text(
                                    text = stringResource(R.string.delete_note_confirm),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showDeleteDialog = false }) {
                                Text(stringResource(R.string.reminder_cancel_action))
                            }
                        }
                    )
                }
            }
        }
    }
}