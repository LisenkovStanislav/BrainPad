package com.brainpad.app.domain

import com.brainpad.app.background.NoteReminderScheduler
import com.brainpad.app.data.NoteRepository
import com.brainpad.core.model.Note
import javax.inject.Inject

class ScheduleNoteReminderUseCase @Inject constructor(
    private val repository: NoteRepository,
    private val reminderScheduler: NoteReminderScheduler
) {
    suspend operator fun invoke(
        noteId: String,
        currentNote: Note,
        triggerAtMillis: Long
    ): Boolean {
        if (repository.getLocalNoteById(noteId) == null) {
            repository.saveNote(currentNote.id, currentNote.title, currentNote.content)
        }
        return reminderScheduler.scheduleReminder(
            noteId = noteId,
            noteTitle = currentNote.title,
            noteContent = currentNote.content,
            triggerAtMillis = triggerAtMillis
        )
    }
}