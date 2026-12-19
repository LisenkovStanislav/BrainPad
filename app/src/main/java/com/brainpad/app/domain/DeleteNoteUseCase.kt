package com.brainpad.app.domain

import android.content.Context
import com.brainpad.app.audio.extractVoiceFileName
import com.brainpad.app.background.NoteReminderScheduler
import com.brainpad.app.data.NoteRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject

class DeleteNoteUseCase @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: NoteRepository,
    private val reminderScheduler: NoteReminderScheduler
) {
    suspend operator fun invoke(noteId: String) {
        val existing = repository.getLocalNoteById(noteId)
        if (existing != null) {
            reminderScheduler.cancelReminder(noteId, existing.title, existing.content)
            val voiceFile = extractVoiceFileName(existing.content)
            if (voiceFile != null) {
                runCatching {
                    File(File(context.filesDir, "audio"), voiceFile).delete()
                }
            }
        }
        repository.deleteNote(noteId)
    }
}