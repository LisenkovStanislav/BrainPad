package com.brainpad.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.brainpad.app.R
import com.brainpad.app.audio.RecordedVoiceClip
import com.brainpad.app.audio.VoiceRecorderManager
import com.brainpad.app.audio.VoiceRecordingResult
import com.brainpad.app.ui.theme.AppShapes
import com.brainpad.app.ui.theme.AppSizes
import com.brainpad.app.ui.theme.AppSpacing
import kotlinx.coroutines.delay

@Composable
fun VoiceRecorderDialog(
    onDismiss: () -> Unit,
    onPermissionLost: () -> Unit,
    onHardwareError: () -> Unit,
    onRecordingSaved: (RecordedVoiceClip) -> Unit
) {
    val context = LocalContext.current
    val recorderManager = remember(context) { VoiceRecorderManager(context) }

    var isRecording by remember { mutableStateOf(false) }
    var isPaused by remember { mutableStateOf(false) }
    var elapsedSeconds by remember { mutableIntStateOf(0) }

    DisposableEffect(recorderManager) {
        when (recorderManager.startRecording()) {
            is VoiceRecordingResult.Started -> {
                isRecording = true
                isPaused = false
            }
            VoiceRecordingResult.PermissionMissing -> {
                onPermissionLost()
            }
            VoiceRecordingResult.HardwareUnavailable,
            VoiceRecordingResult.RecordingError -> {
                onHardwareError()
            }
        }
        onDispose {
            recorderManager.stopAndDiscard()
        }
    }

    LaunchedEffect(isRecording, isPaused) {
        while (isRecording && !isPaused) {
            elapsedSeconds = recorderManager.currentDurationSeconds()
            delay(250L)
        }
    }

    val minutes = elapsedSeconds / 60
    val seconds = elapsedSeconds % 60
    val formattedTimer = String.format("%02d:%02d", minutes, seconds)

    AlertDialog(
        onDismissRequest = {
            recorderManager.stopAndDiscard()
            onDismiss()
        },
        title = {
            Text(
                text = stringResource(R.string.voice_recorder_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(AppSpacing.screenPadding)
            ) {
                Box(
                    modifier = Modifier
                        .size(AppSizes.errorIconCircleSize)
                        .clip(AppShapes.pillButton)
                        .background(
                            if (isPaused) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.errorContainer
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = null,
                        tint = if (isPaused) MaterialTheme.colorScheme.onSecondaryContainer
                        else MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(AppSizes.iconLarge)
                    )
                }

                Text(
                    text = formattedTimer,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Text(
                    text = if (isPaused) {
                        stringResource(R.string.voice_recorder_paused)
                    } else {
                        stringResource(R.string.voice_recorder_listening)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.xl),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalIconButton(
                        onClick = {
                            if (isRecording) {
                                isPaused = recorderManager.togglePause()
                            }
                        },
                        modifier = Modifier.size(AppSizes.touchTargetMin)
                    ) {
                        Icon(
                            imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = if (isPaused) {
                                stringResource(R.string.cd_resume_recording)
                            } else {
                                stringResource(R.string.cd_pause_recording)
                            }
                        )
                    }

                    Button(
                        onClick = {
                            val savedClip = recorderManager.stopAndSave()
                            isRecording = false
                            if (savedClip != null) {
                                onRecordingSaved(savedClip)
                            } else {
                                onHardwareError()
                            }
                        },
                        shape = AppShapes.pillButton,
                        modifier = Modifier.height(AppSizes.touchTargetMin)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = null,
                            modifier = Modifier.size(AppSizes.iconSmall)
                        )
                        Spacer(modifier = Modifier.width(AppSpacing.s))
                        Text(
                            text = stringResource(R.string.voice_recorder_stop_save),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = {
                    recorderManager.stopAndDiscard()
                    onDismiss()
                }
            ) {
                Text(stringResource(R.string.reminder_cancel_action))
            }
        }
    )
}