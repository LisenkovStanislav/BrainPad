package com.brainpad.app.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.brainpad.app.data.NotesRepository
import com.brainpad.app.model.AppColorPalette
import com.brainpad.app.model.AppThemeMode
import com.brainpad.app.model.Note
import com.brainpad.app.model.NotesAction
import com.brainpad.app.model.NotesResult
import com.brainpad.app.model.NotesUiState
import com.brainpad.app.model.SearchParams
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class NotesView(
    private val savedStateHandle: SavedStateHandle
) : ViewModel() {

    companion object {
        private const val KEY_ACTIVE_NOTE_ID = "active_note_id"
        private const val KEY_ERROR_NOTE_ID = "error_note_id"
        private const val KEY_SORT_ASC = "sort_asc"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_COLOR_PALETTE = "color_palette"
        private const val KEY_SEARCH_QUERY = "search_query"
    }

    private val repository = NotesRepository()

    val query: StateFlow<String> = savedStateHandle.getStateFlow(KEY_SEARCH_QUERY, "")
    private val isAscendingSort: StateFlow<Boolean> = savedStateHandle.getStateFlow(KEY_SORT_ASC, false)
    private val errorNoteId: StateFlow<String?> = savedStateHandle.getStateFlow(KEY_ERROR_NOTE_ID, null)
    private val themeModeName: StateFlow<String> = savedStateHandle.getStateFlow(KEY_THEME_MODE, AppThemeMode.SYSTEM.name)
    private val colorPaletteName: StateFlow<String> = savedStateHandle.getStateFlow(KEY_COLOR_PALETTE, AppColorPalette.DYNAMIC.name)

    private val refreshTrigger = MutableStateFlow(0)
    private val userMessage = MutableStateFlow<String?>(null)
    private val activeNote = MutableStateFlow<Note?>(null)

    private val normalizedQuery: Flow<String> = query
        .map { it.trim() }
        .debounce(300.milliseconds)
        .distinctUntilChanged()

    private val searchResultFlow: Flow<NotesResult> = combine(
        normalizedQuery,
        isAscendingSort,
        refreshTrigger,
        errorNoteId
    ) { q, isAsc, _, errId ->
        Pair(SearchParams(query = q, isAscending = isAsc), errId)
    }.flatMapLatest { (params, errId) ->
        flow {
            if (errId != null) {
                emit(NotesResult.Error(notFoundId = errId))
                return@flow
            }
            emit(NotesResult.Loading)
            val loadResult = repository.searchNotes(
                query = params.query,
                isAscending = params.isAscending
            )
            if (loadResult.favoritesFailed) {
                userMessage.value = "Favorites sync warning"
            }
            val stateResult = when {
                loadResult.totalNotesCount == 0 -> NotesResult.Empty
                loadResult.matchedNotes.isEmpty() -> NotesResult.EmptySearch(params.query)
                else -> NotesResult.Content(loadResult.matchedNotes)
            }
            emit(stateResult)
        }.catch { error ->
            if (error is IOException) {
                emit(NotesResult.Error(notFoundId = params.query.ifBlank { "IO" }))
            } else {
                throw error
            }
        }
    }

    val uiState: StateFlow<NotesUiState> = combine(
        query,
        searchResultFlow,
        activeNote,
        isAscendingSort,
        userMessage
    ) { rawQuery, result, active, isAsc, msg ->
        NotesUiState(
            query = rawQuery,
            result = result,
            activeNote = active,
            isAscendingSort = isAsc,
            userMessage = msg
        )
    }.combine(
        combine(themeModeName, colorPaletteName) { themeStr, paletteStr ->
            val theme = runCatching { AppThemeMode.valueOf(themeStr) }.getOrDefault(AppThemeMode.SYSTEM)
            val palette = runCatching { AppColorPalette.valueOf(paletteStr) }.getOrDefault(AppColorPalette.DYNAMIC)
            Pair(theme, palette)
        }
    ) { baseState, (theme, palette) ->
        baseState.copy(
            themeMode = theme,
            colorPalette = palette
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = NotesUiState(result = NotesResult.Loading)
    )

    init {
        val restoredNoteId = savedStateHandle.get<String>(KEY_ACTIVE_NOTE_ID)
        if (restoredNoteId != null) {
            viewModelScope.launch {
                activeNote.value = repository.getNoteById(restoredNoteId)
            }
        }
    }

    fun onAction(action: NotesAction) {
        when (action) {
            is NotesAction.OpenNote -> openNote(action.noteId)
            is NotesAction.SaveNote -> saveNote(action.noteId, action.title, action.content)
            is NotesAction.CloseNote -> closeNote()
            is NotesAction.ToggleSort -> toggleSort()
            is NotesAction.ClearError -> clearNotFoundError()
            is NotesAction.MessageShown -> clearUserMessage()
            is NotesAction.ToggleFavorite -> toggleFavorite(action.noteId)
            is NotesAction.ChangeThemeMode -> changeThemeMode(action.mode)
            is NotesAction.ChangeColorPalette -> changeColorPalette(action.palette)
            is NotesAction.SearchQueryChanged -> onSearchQueryChanged(action.query)
            is NotesAction.RetrySearch -> triggerRefresh()
        }
    }

    private fun onSearchQueryChanged(newQuery: String) {
        savedStateHandle[KEY_SEARCH_QUERY] = newQuery
    }

    private fun triggerRefresh() {
        savedStateHandle[KEY_ERROR_NOTE_ID] = null
        refreshTrigger.update { it + 1 }
    }

    fun openNote(id: String) {
        viewModelScope.launch {
            val note = repository.getNoteById(id)
            if (note != null) {
                savedStateHandle[KEY_ERROR_NOTE_ID] = null
                savedStateHandle[KEY_ACTIVE_NOTE_ID] = note.id
                activeNote.value = note
            } else {
                showNotFoundError(id)
            }
        }
    }

    fun saveNote(id: String, title: String, content: String) {
        viewModelScope.launch {
            val updated = repository.saveNote(id, title, content)
            activeNote.value = updated
            userMessage.value = "Note saved"
            triggerRefresh()
        }
    }

    fun closeNote() {
        savedStateHandle[KEY_ACTIVE_NOTE_ID] = null
        activeNote.value = null
    }

    fun showNotFoundError(id: String) {
        savedStateHandle[KEY_ACTIVE_NOTE_ID] = null
        savedStateHandle[KEY_ERROR_NOTE_ID] = id
        activeNote.value = null
    }

    fun clearNotFoundError() {
        savedStateHandle[KEY_ERROR_NOTE_ID] = null
        if (query.value.equals("error", ignoreCase = true)) {
            savedStateHandle[KEY_SEARCH_QUERY] = ""
        }
        triggerRefresh()
    }

    private fun toggleSort() {
        val newSortAsc = !isAscendingSort.value
        savedStateHandle[KEY_SORT_ASC] = newSortAsc
        userMessage.value = if (newSortAsc) "Sorted: oldest first" else "Sorted: newest first"
    }

    private fun clearUserMessage() {
        userMessage.value = null
    }

    fun getNoteById(id: String): Note? {
        return repository.getNoteByIdSync(id)
    }

    private fun toggleFavorite(id: String) {
        viewModelScope.launch {
            val isNowFav = repository.toggleFavorite(id)
            val updated = repository.getNoteById(id)
            if (activeNote.value?.id == id) {
                activeNote.value = updated
            }
            userMessage.value = if (isNowFav) "Added to favorites" else "Removed from favorites"
            triggerRefresh()
        }
    }

    private fun changeThemeMode(mode: AppThemeMode) {
        savedStateHandle[KEY_THEME_MODE] = mode.name
    }

    private fun changeColorPalette(palette: AppColorPalette) {
        savedStateHandle[KEY_COLOR_PALETTE] = palette.name
    }
}