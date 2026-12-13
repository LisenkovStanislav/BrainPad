package com.brainpad.app.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.brainpad.app.R
import com.brainpad.app.data.NetworkNoteRepository
import com.brainpad.app.data.NoteRepository
import com.brainpad.app.data.network.LoadResult
import com.brainpad.app.data.network.NetworkError
import com.brainpad.app.data.network.userMessageRes
import com.brainpad.app.model.AppColorPalette
import com.brainpad.app.model.AppThemeMode
import com.brainpad.app.model.Note
import com.brainpad.app.model.NotesAction
import com.brainpad.app.model.NotesResult
import com.brainpad.app.model.NotesUiState
import com.brainpad.app.model.SearchParams
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

@OptIn(FlowPreview::class)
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

    private val repository: NoteRepository = NetworkNoteRepository.createDefault()
    private val timeSource: TimeSource = TimeSource.Monotonic

    val query: StateFlow<String> = savedStateHandle.getStateFlow(KEY_SEARCH_QUERY, "")
    private val isAscendingSort: StateFlow<Boolean> = savedStateHandle.getStateFlow(KEY_SORT_ASC, false)
    private val retryTrigger = MutableStateFlow(0)

    private val _uiState = MutableStateFlow(
        NotesUiState(
            query = savedStateHandle.get<String>(KEY_SEARCH_QUERY).orEmpty(),
            isAscendingSort = savedStateHandle.get<Boolean>(KEY_SORT_ASC) ?: false,
            themeMode = savedStateHandle.get<String>(KEY_THEME_MODE)
                ?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
                ?: AppThemeMode.SYSTEM,
            colorPalette = savedStateHandle.get<String>(KEY_COLOR_PALETTE)
                ?.let { runCatching { AppColorPalette.valueOf(it) }.getOrNull() }
                ?: AppColorPalette.DYNAMIC,
            result = NotesResult.Loading
        )
    )
    val uiState: StateFlow<NotesUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null
    private var appendJob: Job? = null
    private var openNoteJob: Job? = null
    private var retryNotBefore: TimeMark? = null

    init {
        startObservingSearch()
        val restoredNoteId = savedStateHandle.get<String>(KEY_ACTIVE_NOTE_ID)
        if (restoredNoteId != null) {
            openNote(restoredNoteId)
        }
    }

    private fun startObservingSearch() {
        if (searchJob?.isActive == true) return
        searchJob = viewModelScope.launch {
            combine(
                query.map { it.trim() }.debounce(300.milliseconds).distinctUntilChanged(),
                isAscendingSort,
                retryTrigger
            ) { text, isAsc, _ ->
                SearchParams(query = text, isAscending = isAsc)
            }.collectLatest { params ->
                loadFirstPage(params)
            }
        }
    }

    private suspend fun loadFirstPage(params: SearchParams) {
        appendJob?.cancelAndJoin()
        val deepLinkErrorId = savedStateHandle.get<String>(KEY_ERROR_NOTE_ID)
        if (deepLinkErrorId != null) {
            _uiState.update {
                it.copy(
                    result = NotesResult.Error(
                        notFoundId = deepLinkErrorId,
                        networkError = NetworkError.NotFound
                    )
                )
            }
            return
        }

        retryNotBefore = null
        _uiState.update {
            it.copy(
                result = NotesResult.Loading,
                nextCursor = null,
                appendLoading = false,
                appendError = null
            )
        }

        when (val res = repository.search(params, cursor = null)) {
            is LoadResult.Success -> {
                val items = res.value.items
                val next = res.value.nextCursor
                val screenResult = when {
                    items.isEmpty() && params.query.isBlank() -> NotesResult.Empty
                    items.isEmpty() -> NotesResult.EmptySearch(params.query)
                    else -> NotesResult.Content(items)
                }
                _uiState.update {
                    it.copy(
                        result = screenResult,
                        nextCursor = next,
                        appendError = null
                    )
                }
            }
            is LoadResult.Failure -> {
                postponeRetry(res.error)
                _uiState.update {
                    it.copy(
                        result = NotesResult.Error(
                            notFoundId = params.query.ifBlank { "API" },
                            networkError = res.error
                        )
                    )
                }
            }
        }
    }

    fun onLoadMore() {
        if (retryNotBefore?.hasNotPassedNow() == true) return
        val current = _uiState.value
        val cursor = current.nextCursor ?: return
        if (current.result is NotesResult.Loading || appendJob?.isActive == true) return
        val currentParams = SearchParams(query.value.trim(), isAscendingSort.value)

        appendJob = viewModelScope.launch {
            _uiState.update { it.copy(appendLoading = true, appendError = null) }
            try {
                appendPage(currentParams, cursor)
            } finally {
                _uiState.update { it.copy(appendLoading = false) }
            }
        }
    }

    private suspend fun appendPage(params: SearchParams, cursor: String) {
        when (val res = repository.search(params, cursor)) {
            is LoadResult.Success -> {
                _uiState.update { current ->
                    val existingItems = (current.result as? NotesResult.Content)?.notes.orEmpty()
                    if (res.value.nextCursor == cursor) {
                        current.copy(appendError = NetworkError.InvalidData)
                    } else {
                        val merged = (existingItems + res.value.items).distinctBy { it.id }
                        current.copy(
                            result = NotesResult.Content(merged),
                            nextCursor = res.value.nextCursor,
                            appendError = null
                        )
                    }
                }
            }
            is LoadResult.Failure -> {
                postponeRetry(res.error)
                _uiState.update { it.copy(appendError = res.error) }
            }
        }
    }

    private fun postponeRetry(error: NetworkError) {
        retryNotBefore = (error as? NetworkError.RateLimited)?.let {
            timeSource.markNow() + (it.retryAfter ?: 3.seconds)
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
            is NotesAction.LoadMore -> onLoadMore()
            is NotesAction.RetrySearch -> onRetry()
            is NotesAction.ReauthorizeAndRetry -> onReauthorizeAndRetry()
        }
    }

    fun setOnlineStatus(isOnline: Boolean) {
        repository.setNetworkAvailable(isOnline)
    }

    private fun onSearchQueryChanged(newQuery: String) {
        savedStateHandle[KEY_SEARCH_QUERY] = newQuery
        _uiState.update { it.copy(query = newQuery) }
    }

    private fun onRetry() {
        if (_uiState.value.result is NotesResult.Loading) return
        if (retryNotBefore?.hasNotPassedNow() == true) {
            _uiState.update {
                it.copy(userMessageRes = NetworkError.RateLimited(null).userMessageRes())
            }
            return
        }
        savedStateHandle[KEY_ERROR_NOTE_ID] = null
        val currentQuery = query.value
        if (currentQuery.lowercase() in setOf("401", "404", "409", "429", "500", "error", "timeout", "badjson")) {
            onSearchQueryChanged("")
        }
        retryTrigger.update { it + 1 }
    }

    private fun onReauthorizeAndRetry() {
        repository.refreshAuthToken()
        savedStateHandle[KEY_ERROR_NOTE_ID] = null
        if (query.value.equals("401", ignoreCase = true)) {
            onSearchQueryChanged("")
        }
        _uiState.update { it.copy(userMessageRes = R.string.msg_token_refreshed) }
        retryTrigger.update { it + 1 }
    }

    fun openNote(id: String, forceRemote: Boolean = false) {
        if (!forceRemote && openNoteJob?.isActive == true && savedStateHandle.get<String>(KEY_ACTIVE_NOTE_ID) == id) {
            return
        }
        openNoteJob?.cancel()

        if (!forceRemote) {
            val cached = _uiState.value.activeNote?.takeIf { it.id == id }
                ?: (_uiState.value.result as? NotesResult.Content)?.notes?.find { it.id == id }
                ?: repository.getNoteByIdSync(id)

            if (cached != null) {
                savedStateHandle[KEY_ERROR_NOTE_ID] = null
                savedStateHandle[KEY_ACTIVE_NOTE_ID] = cached.id
                _uiState.update {
                    it.copy(
                        activeNote = cached,
                        isDetailLoading = false,
                        detailError = null
                    )
                }
                return
            }
        }

        savedStateHandle[KEY_ACTIVE_NOTE_ID] = id
        openNoteJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeNote = null,
                    isDetailLoading = true,
                    detailError = null
                )
            }
            when (val res = repository.getNoteById(id, forceRemote = forceRemote)) {
                is LoadResult.Success -> {
                    savedStateHandle[KEY_ERROR_NOTE_ID] = null
                    savedStateHandle[KEY_ACTIVE_NOTE_ID] = res.value.id
                    _uiState.update {
                        it.copy(
                            activeNote = res.value,
                            isDetailLoading = false,
                            detailError = null
                        )
                    }
                }
                is LoadResult.Failure -> {
                    savedStateHandle[KEY_ACTIVE_NOTE_ID] = null
                    _uiState.update {
                        it.copy(
                            activeNote = null,
                            isDetailLoading = false,
                            detailError = res.error
                        )
                    }
                }
            }
        }
    }

    fun saveNote(id: String, title: String, content: String) {
        viewModelScope.launch {
            when (val res = repository.saveNote(id, title, content)) {
                is LoadResult.Success -> {
                    _uiState.update {
                        it.copy(
                            activeNote = res.value,
                            isDetailLoading = false,
                            detailError = null,
                            userMessageRes = R.string.note_saved_message
                        )
                    }
                    retryTrigger.update { it + 1 }
                }
                is LoadResult.Failure -> {
                    _uiState.update {
                        it.copy(userMessageRes = res.error.userMessageRes())
                    }
                }
            }
        }
    }

    fun closeNote() {
        openNoteJob?.cancel()
        savedStateHandle[KEY_ACTIVE_NOTE_ID] = null
        _uiState.update {
            it.copy(
                activeNote = null,
                isDetailLoading = false,
                detailError = null
            )
        }
    }

    fun showNotFoundError(id: String) {
        savedStateHandle[KEY_ACTIVE_NOTE_ID] = null
        savedStateHandle[KEY_ERROR_NOTE_ID] = id
        _uiState.update {
            it.copy(
                activeNote = null,
                isDetailLoading = false,
                result = NotesResult.Error(notFoundId = id, networkError = NetworkError.NotFound)
            )
        }
    }

    fun clearNotFoundError() {
        onRetry()
    }

    private fun toggleSort() {
        val newSortAsc = !isAscendingSort.value
        savedStateHandle[KEY_SORT_ASC] = newSortAsc
        _uiState.update {
            it.copy(
                isAscendingSort = newSortAsc,
                userMessageRes = if (newSortAsc) R.string.msg_sorted_oldest else R.string.msg_sorted_newest
            )
        }
    }

    private fun clearUserMessage() {
        _uiState.update { it.copy(userMessageRes = null) }
    }

    fun getNoteById(id: String): Note? {
        return _uiState.value.activeNote?.takeIf { it.id == id }
            ?: repository.getNoteByIdSync(id)
    }

    fun exportNoteForSharing(noteId: String, onExportSuccess: (String) -> Unit) {
        viewModelScope.launch {
            when (val res = repository.exportNoteToServer(noteId)) {
                is LoadResult.Success -> {
                    _uiState.update {
                        it.copy(userMessageRes = R.string.msg_note_exported)
                    }
                    onExportSuccess(res.value.id)
                }
                is LoadResult.Failure -> {
                    _uiState.update {
                        it.copy(userMessageRes = res.error.userMessageRes())
                    }
                }
            }
        }
    }

    private fun toggleFavorite(id: String) {
        viewModelScope.launch {
            when (val res = repository.toggleFavorite(id)) {
                is LoadResult.Success -> {
                    val updated = res.value
                    _uiState.update { current ->
                        current.copy(
                            activeNote = if (current.activeNote?.id == id) updated else current.activeNote,
                            userMessageRes = if (updated.isFavorite) {
                                R.string.msg_added_to_favorites
                            } else {
                                R.string.msg_removed_from_favorites
                            }
                        )
                    }
                    retryTrigger.update { it + 1 }
                }
                is LoadResult.Failure -> {
                    _uiState.update { it.copy(userMessageRes = res.error.userMessageRes()) }
                }
            }
        }
    }

    private fun changeThemeMode(mode: AppThemeMode) {
        savedStateHandle[KEY_THEME_MODE] = mode.name
        _uiState.update { it.copy(themeMode = mode) }
    }

    private fun changeColorPalette(palette: AppColorPalette) {
        savedStateHandle[KEY_COLOR_PALETTE] = palette.name
        _uiState.update { it.copy(colorPalette = palette) }
    }
}