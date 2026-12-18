package com.brainpad.app.domain

import com.brainpad.app.data.NoteRepository
import com.brainpad.core.model.Note
import com.brainpad.core.model.SearchParams
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

class ObserveNotesUseCase @Inject constructor(
    private val repository: NoteRepository
) {
    operator fun invoke(query: String, isAscendingSort: Boolean): Flow<List<Note>> {
        val params = SearchParams(query = query.trim(), isAscending = isAscendingSort)
        return repository.observeNotes(params)
    }
}