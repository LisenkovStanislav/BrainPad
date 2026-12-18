package com.brainpad.app.domain

import com.brainpad.app.data.NoteRepository
import com.brainpad.core.model.LoadResult
import com.brainpad.core.model.Note
import javax.inject.Inject

class SaveNoteUseCase @Inject constructor(
    private val repository: NoteRepository
) {
    suspend operator fun invoke(id: String, title: String, content: String): LoadResult<Note> {
        val safeTitle = title.ifBlank { "Untitled" }
        return repository.saveNote(id, safeTitle, content)
    }
}