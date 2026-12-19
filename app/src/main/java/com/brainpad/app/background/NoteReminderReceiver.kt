package com.brainpad.app.background

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class NoteReminderReceiver : BroadcastReceiver() {

    @Inject
    lateinit var scheduler: NoteReminderScheduler

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return

        when (action) {
            ReminderNotificationHelper.ACTION_SHOW_REMINDER -> {
                val noteId = intent.getStringExtra(ReminderNotificationHelper.EXTRA_NOTE_ID) ?: return
                val noteTitle = intent.getStringExtra(ReminderNotificationHelper.EXTRA_NOTE_TITLE).orEmpty()
                val noteContent = intent.getStringExtra(ReminderNotificationHelper.EXTRA_NOTE_CONTENT).orEmpty()
                ReminderNotificationHelper.showReminderNotification(
                    context = context.applicationContext,
                    noteId = noteId,
                    noteTitle = noteTitle,
                    noteContent = noteContent
                )
                scheduler.enqueueReminderWorkChain(noteId)
            }

            ReminderNotificationHelper.ACTION_CANCEL_REMINDER_WORK -> {
                val noteId = intent.getStringExtra(ReminderNotificationHelper.EXTRA_NOTE_ID) ?: return
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        scheduler.cancelReminder(noteId)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> {
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        scheduler.restoreScheduledRemindersAfterBoot()
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }
}