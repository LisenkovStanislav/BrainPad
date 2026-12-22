package com.brainpad.app.audio

import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.brainpad.app.R
import com.brainpad.app.ui.theme.AppShapes
import com.brainpad.app.ui.theme.AppSizes
import com.brainpad.app.ui.theme.AppSpacing
import kotlinx.coroutines.delay
import java.io.File

private val VOICE_FILE_REGEX = Regex("""files/audio/(voice_\d+\.m4a)""")

fun extractVoiceFileName(content: String): String? {
    return VOICE_FILE_REGEX.find(content)?.groupValues?.getOrNull(1)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoicePlayerCard(
    fileName: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val audioFile = remember(context, fileName) {
        File(File(context.filesDir, "audio"), fileName)
    }

    if (!audioFile.exists()) return

    var mediaPlayer by remember(audioFile) { mutableStateOf<MediaPlayer?>(null) }
    var isPlaying by remember(audioFile) { mutableStateOf(false) }
    var currentMillis by remember(audioFile) { mutableIntStateOf(0) }
    var totalMillis by remember(audioFile) { mutableIntStateOf(0) }
    var isScrubbing by remember(audioFile) { mutableStateOf(false) }
    var scrubFraction by remember(audioFile) { mutableFloatStateOf(0f) }

    DisposableEffect(audioFile) {
        val player = runCatching {
            MediaPlayer().apply {
                setDataSource(audioFile.absolutePath)
                prepare()
                setOnCompletionListener {
                    isPlaying = false
                    currentMillis = 0
                    runCatching { seekTo(0) }
                }
            }
        }.getOrNull()

        mediaPlayer = player
        totalMillis = player?.duration?.coerceAtLeast(1) ?: 0

        onDispose {
            runCatching {
                if (player?.isPlaying == true) {
                    player.stop()
                }
                player?.release()
            }
            mediaPlayer = null
        }
    }

    LaunchedEffect(isPlaying, isScrubbing, mediaPlayer) {
        while (isPlaying && !isScrubbing) {
            currentMillis = runCatching { mediaPlayer?.currentPosition ?: 0 }.getOrDefault(0)
            delay(100L)
        }
    }

    val sliderValue = if (isScrubbing) {
        scrubFraction
    } else if (totalMillis > 0) {
        (currentMillis.toFloat() / totalMillis.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    val displayedMillis = if (isScrubbing) {
        (scrubFraction * totalMillis).toInt()
    } else {
        currentMillis
    }

    Surface(
        shape = AppShapes.card,
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.xl),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.m)
        ) {
            FilledIconButton(
                onClick = {
                    val player = mediaPlayer ?: return@FilledIconButton
                    runCatching {
                        if (player.isPlaying) {
                            player.pause()
                            isPlaying = false
                        } else {
                            player.start()
                            isPlaying = true
                        }
                    }
                },
                modifier = Modifier.size(AppSizes.touchTargetMin)
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) {
                        stringResource(R.string.cd_pause_audio)
                    } else {
                        stringResource(R.string.cd_play_audio)
                    }
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(AppSpacing.xs)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(AppSpacing.xs)
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(AppSizes.iconSmall)
                        )
                        Text(
                            text = stringResource(R.string.voice_player_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    Text(
                        text = "${formatDurationMillis(displayedMillis)} / ${formatDurationMillis(totalMillis)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }

                Slider(
                    value = sliderValue,
                    onValueChange = { fraction ->
                        isScrubbing = true
                        scrubFraction = fraction.coerceIn(0f, 1f)
                    },
                    onValueChangeFinished = {
                        val targetMs = (scrubFraction * totalMillis).toInt().coerceIn(0, totalMillis)
                        runCatching { mediaPlayer?.seekTo(targetMs) }
                        currentMillis = targetMs
                        isScrubbing = false
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(AppSizes.audioSliderHeight),
                    thumb = {
                        Box(
                            modifier = Modifier
                                .size(AppSizes.audioSliderThumbSize)
                                .clip(AppShapes.pillButton)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                    },
                    track = { sliderState ->
                        val activeFraction = sliderState.value.coerceIn(0f, 1f)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(AppSizes.audioSliderTrackHeight)
                                .clip(AppShapes.pillButton)
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(activeFraction)
                                    .fillMaxHeight()
                                    .clip(AppShapes.pillButton)
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                        }
                    }
                )
            }
        }
    }
}

private fun formatDurationMillis(millis: Int): String {
    val totalSec = (millis / 1000).coerceAtLeast(0)
    val min = totalSec / 60
    val sec = totalSec % 60
    return String.format("%02d:%02d", min, sec)
}