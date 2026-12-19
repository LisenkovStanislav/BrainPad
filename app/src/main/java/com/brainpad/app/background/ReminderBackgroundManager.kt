package com.brainpad.app.background

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.brainpad.app.MainActivity
import com.brainpad.app.R
import com.brainpad.app.data.NoteRepository
import com.brainpad.app.data.local.NoteDao
import com.brainpad.core.model.LoadResult
import com.brainpad.core.model.NetworkError
import com.brainpad.core.model.ReminderStatus
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ReminderEntryPoint {
    fun noteDao(): NoteDao
    fun noteRepository(): NoteRepository
}

object ReminderNotificationHelper {
    const val REMINDERS_CHANNEL_ID = "brainpad_reminders_channel"
    const val ACTION_SHOW_REMINDER = "com.brainpad.app.ACTION_SHOW_REMINDER"
    const val ACTION_CANCEL_REMINDER_WORK = "com.brainpad.app.ACTION_CANCEL_REMINDER_WORK"
    const val EXTRA_NOTE_ID = "extra_note_id"
    const val EXTRA_NOTE_TITLE = "extra_note_title"
    const val EXTRA_NOTE_CONTENT = "extra_note_content"
    const val KEY_NOTE_ID = "key_note_id"

    fun ensureChannelCreated(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                REMINDERS_CHANNEL_ID,
                context.getString(R.string.reminder_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.reminder_channel_description)
            }
            context.getSystemService(NotificationManager::class.java)
                ?.createNotificationChannel(channel)
        }
    }

    fun canPostNotifications(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
    }

    fun showReminderNotification(
        context: Context,
        noteId: String,
        noteTitle: String,
        noteContent: String
    ) {
        ensureChannelCreated(context)
        if (!canPostNotifications(context)) return

        val openIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("brainpad://note/$noteId"),
            context,
            MainActivity::class.java
        ).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val contentPendingIntent = PendingIntent.getActivity(
            context,
            noteId.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val safeTitle = noteTitle.ifBlank { context.getString(R.string.no_name) }
        val safeContent = noteContent.ifBlank { context.getString(R.string.reminder_notification_default_text) }

        val notification = NotificationCompat.Builder(context, REMINDERS_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(safeTitle)
            .setContentText(safeContent)
            .setStyle(NotificationCompat.BigTextStyle().bigText(safeContent))
            .setContentIntent(contentPendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        NotificationManagerCompat.from(context).notify(notificationIdFor(noteId), notification)
    }

    fun dismissNotification(context: Context, noteId: String) {
        NotificationManagerCompat.from(context).cancel(notificationIdFor(noteId))
    }

    fun notificationIdFor(noteId: String): Int = (noteId.hashCode() and 0x7FFFFFFF).coerceAtLeast(2000)
}

@Singleton
class NoteReminderScheduler @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val alarmManager: AlarmManager? =
        context.getSystemService(AlarmManager::class.java)
    private val workManager: WorkManager =
        WorkManager.getInstance(context.applicationContext)

    companion object {
        fun uniqueWorkName(noteId: String): String = "note_reminder_chain_$noteId"
    }

    private fun noteDao(): NoteDao {
        return EntryPointAccessors.fromApplication(
            context.applicationContext,
            ReminderEntryPoint::class.java
        ).noteDao()
    }

    suspend fun scheduleReminder(
        noteId: String,
        noteTitle: String,
        noteContent: String,
        triggerAtMillis: Long
    ): Boolean {
        noteDao().updateReminderState(noteId, triggerAtMillis, ReminderStatus.SCHEDULED)

        val pendingIntent = buildAlarmPendingIntent(noteId, noteTitle, noteContent)
        val manager = alarmManager ?: return false

        val usedExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !manager.canScheduleExactAlarms()) {
            manager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent
            )
            false
        } else {
            manager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent
            )
            true
        }
        return usedExact
    }

    suspend fun cancelReminder(noteId: String, noteTitle: String = "", noteContent: String = "") {
        val pendingIntent = buildAlarmPendingIntent(noteId, noteTitle, noteContent)
        alarmManager?.cancel(pendingIntent)
        workManager.cancelUniqueWork(uniqueWorkName(noteId))
        ReminderNotificationHelper.dismissNotification(context, noteId)
        noteDao().updateReminderState(noteId, null, ReminderStatus.NONE)
    }

    fun enqueueReminderWorkChain(noteId: String) {
        val input = workDataOf(ReminderNotificationHelper.KEY_NOTE_ID to noteId)

        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .build()

        val prepareWork = OneTimeWorkRequestBuilder<ReminderPrepareWorker>()
            .setInputData(input)
            .setConstraints(constraints)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                WorkRequest.MIN_BACKOFF_MILLIS,
                TimeUnit.MILLISECONDS
            )
            .addTag(uniqueWorkName(noteId))
            .build()

        val finalizeWork = OneTimeWorkRequestBuilder<ReminderFinalizeSyncWorker>()
            .setInputData(input)
            .setConstraints(constraints)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                WorkRequest.MIN_BACKOFF_MILLIS,
                TimeUnit.MILLISECONDS
            )
            .addTag(uniqueWorkName(noteId))
            .build()

        workManager
            .beginUniqueWork(
                uniqueWorkName(noteId),
                ExistingWorkPolicy.KEEP,
                prepareWork
            )
            .then(finalizeWork)
            .enqueue()
    }

    suspend fun restoreScheduledRemindersAfterBoot() {
        val scheduledNotes = noteDao().getScheduledReminderNotes()
        val now = System.currentTimeMillis()
        for (note in scheduledNotes) {
            val triggerAt = note.reminderAt ?: continue
            if (triggerAt <= now) {
                ReminderNotificationHelper.showReminderNotification(
                    context = context,
                    noteId = note.id,
                    noteTitle = note.title,
                    noteContent = note.content
                )
                enqueueReminderWorkChain(note.id)
            } else {
                scheduleReminder(note.id, note.title, note.content, triggerAt)
            }
        }
    }

    private fun buildAlarmPendingIntent(
        noteId: String,
        noteTitle: String,
        noteContent: String
    ): PendingIntent {
        val intent = Intent(context, NoteReminderReceiver::class.java).apply {
            action = ReminderNotificationHelper.ACTION_SHOW_REMINDER
            putExtra(ReminderNotificationHelper.EXTRA_NOTE_ID, noteId)
            putExtra(ReminderNotificationHelper.EXTRA_NOTE_TITLE, noteTitle)
            putExtra(ReminderNotificationHelper.EXTRA_NOTE_CONTENT, noteContent)
        }
        return PendingIntent.getBroadcast(
            context,
            noteId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

class ReminderPrepareWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val noteId = inputData.getString(ReminderNotificationHelper.KEY_NOTE_ID)
        if (noteId.isNullOrBlank()) {
            return Result.failure()
        }

        val entryPoint = EntryPointAccessors.fromApplication(
            applicationContext,
            ReminderEntryPoint::class.java
        )
        val dao = entryPoint.noteDao()
        return try {
            currentCoroutineContext().ensureActive()
            val loaded = dao.getNoteWithShareMetaById(noteId) ?: return Result.failure()
            dao.updateReminderState(noteId, loaded.note.reminderAt, ReminderStatus.COMPLETED)
            Result.success(workDataOf(ReminderNotificationHelper.KEY_NOTE_ID to noteId))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ioError: IOException) {
            currentCoroutineContext().ensureActive()
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }
}

class ReminderFinalizeSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val noteId = inputData.getString(ReminderNotificationHelper.KEY_NOTE_ID)
        if (noteId.isNullOrBlank()) {
            return Result.failure()
        }

        val entryPoint = EntryPointAccessors.fromApplication(
            applicationContext,
            ReminderEntryPoint::class.java
        )
        val dao = entryPoint.noteDao()
        val repository = entryPoint.noteRepository()

        return try {
            currentCoroutineContext().ensureActive()
            val loaded = dao.getNoteWithShareMetaById(noteId) ?: return Result.failure()

            if (loaded.shareMeta != null) {
                when (val syncRes = repository.refreshSingleNoteFromServer(noteId)) {
                    is LoadResult.Success -> Unit
                    is LoadResult.Failure -> {
                        if (syncRes.error is NetworkError.Unavailable || syncRes.error is NetworkError.RateLimited) {
                            if (runAttemptCount < 2) {
                                return Result.retry()
                            }
                        }
                    }
                }
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ioError: IOException) {
            currentCoroutineContext().ensureActive()
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }
}