package com.brainpad.app.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import androidx.core.content.ContextCompat
import java.io.File
import java.io.IOException

sealed interface VoiceRecordingResult {
    data class Started(val fileName: String) : VoiceRecordingResult
    data object PermissionMissing : VoiceRecordingResult
    data object HardwareUnavailable : VoiceRecordingResult
    data object RecordingError : VoiceRecordingResult
}

data class RecordedVoiceClip(
    val filePath: String,
    val fileName: String,
    val durationSeconds: Int
)

class VoiceRecorderManager(private val context: Context) {

    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var isPaused: Boolean = false
    private var accumulatedMillis: Long = 0L
    private var segmentStartMillis: Long = 0L

    fun hasMicrophoneHardware(): Boolean {
        return context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
    }

    fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun startRecording(): VoiceRecordingResult {
        if (!hasMicrophoneHardware()) {
            return VoiceRecordingResult.HardwareUnavailable
        }
        if (!hasRecordAudioPermission()) {
            return VoiceRecordingResult.PermissionMissing
        }

        stopAndDiscard()

        val audioDir = File(context.filesDir, "audio").apply { mkdirs() }
        val file = File(audioDir, "voice_${System.currentTimeMillis()}.m4a")
        val mediaRecorder = createMediaRecorder()

        return try {
            mediaRecorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44_100)
                setAudioEncodingBitRate(128_000)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recorder = mediaRecorder
            outputFile = file
            isPaused = false
            accumulatedMillis = 0L
            segmentStartMillis = System.currentTimeMillis()
            VoiceRecordingResult.Started(file.name)
        } catch (_: SecurityException) {
            cleanupFailedStart(mediaRecorder, file)
            VoiceRecordingResult.PermissionMissing
        } catch (_: IOException) {
            cleanupFailedStart(mediaRecorder, file)
            VoiceRecordingResult.RecordingError
        } catch (_: IllegalStateException) {
            cleanupFailedStart(mediaRecorder, file)
            VoiceRecordingResult.RecordingError
        } catch (_: RuntimeException) {
            cleanupFailedStart(mediaRecorder, file)
            VoiceRecordingResult.RecordingError
        }
    }

    fun togglePause(): Boolean {
        val current = recorder ?: return false
        return try {
            if (!isPaused) {
                current.pause()
                accumulatedMillis += (System.currentTimeMillis() - segmentStartMillis).coerceAtLeast(0L)
                isPaused = true
            } else {
                current.resume()
                segmentStartMillis = System.currentTimeMillis()
                isPaused = false
            }
            isPaused
        } catch (_: IllegalStateException) {
            isPaused
        }
    }

    fun currentDurationSeconds(): Int {
        val total = if (recorder == null) {
            accumulatedMillis
        } else if (isPaused) {
            accumulatedMillis
        } else {
            accumulatedMillis + (System.currentTimeMillis() - segmentStartMillis).coerceAtLeast(0L)
        }
        return (total / 1000L).toInt()
    }

    fun stopAndSave(): RecordedVoiceClip? {
        val current = recorder ?: return null
        val file = outputFile
        val durationSec = currentDurationSeconds().coerceAtLeast(1)

        val stoppedOk = try {
            current.stop()
            true
        } catch (_: RuntimeException) {
            false
        } finally {
            runCatching { current.release() }
            recorder = null
            isPaused = false
        }

        outputFile = null
        if (!stoppedOk || file == null || !file.exists() || file.length() == 0L) {
            file?.delete()
            return null
        }

        return RecordedVoiceClip(
            filePath = file.absolutePath,
            fileName = file.name,
            durationSeconds = durationSec
        )
    }

    fun stopAndDiscard() {
        val current = recorder
        val file = outputFile
        recorder = null
        outputFile = null
        isPaused = false
        accumulatedMillis = 0L

        if (current != null) {
            runCatching { current.stop() }
            runCatching { current.release() }
        }
        file?.delete()
    }

    @Suppress("DEPRECATION")
    private fun createMediaRecorder(): MediaRecorder {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            MediaRecorder()
        }
    }

    private fun cleanupFailedStart(mediaRecorder: MediaRecorder, file: File) {
        runCatching { mediaRecorder.release() }
        file.delete()
        recorder = null
        outputFile = null
    }
}