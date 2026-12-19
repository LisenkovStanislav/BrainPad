package com.brainpad.app.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.brainpad.app.R
import com.brainpad.app.background.NoteReminderScheduler
import com.brainpad.app.data.NoteRepository
import com.brainpad.app.data.network.userMessageRes
import com.brainpad.app.domain.ObserveNotesUseCase
import com.brainpad.app.domain.SaveNoteUseCase
import com.brainpad.app.domain.ScheduleNoteReminderUseCase
import com.brainpad.app.model.NotesAction
import com.brainpad.app.model.NotesResult
import com.brainpad.app.model.NotesUiState
import com.brainpad.core.model.AppColorPalette
import com.brainpad.core.model.AppThemeMode
import com.brainpad.core.model.LoadResult
import com.brainpad.core.model.NetworkError
import com.brainpad.core.model.ReminderStatus
import com.brainpad.core.model.SearchParams
import com.brainpad.core.model.SyncStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import com.brainpad.app.domain.DeleteNoteUseCase

@HiltViewModel
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class NotesView @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val repository: NoteRepository,
    private val observeNotesUseCase: ObserveNotesUseCase,
    private val saveNoteUseCase: SaveNoteUseCase,
    private val scheduleNoteReminderUseCase: ScheduleNoteReminderUseCase,
    private val reminderScheduler: NoteReminderScheduler,
    private val deleteNoteUseCase: DeleteNoteUseCase
) : ViewModel() {

    companion object {
        private const val KEY_ACTIVE_NOTE_ID = "active_note_id"
        private const val KEY_ERROR_NOTE_ID = "error_note_id"
        private const val KEY_SORT_ASC = "sort_asc"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_COLOR_PALETTE = "color_palette"
        private const val KEY_SEARCH_QUERY = "search_query"
        private const val PAGE_SIZE = 6
    }

    private val timeSource: TimeSource = TimeSource.Monotonic

    val query: StateFlow<String> = savedStateHandle.getStateFlow(KEY_SEARCH_QUERY, "")
    private val isAscendingSort = MutableStateFlow(savedStateHandle.get<Boolean>(KEY_SORT_ASC) ?: false)
    private val visiblePageCount = MutableStateFlow(1)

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

    private var observeJob: Job? = null
    private var refreshJob: Job? = null
    private var openNoteJob: Job? = null
    private var retryNotBefore: TimeMark? = null

    init {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                repository.ensureInitialNotesSeeded()
            }
            observeSettingsFromDataStore()
            observeRoomNotes()
        }

        val restoredNoteId = savedStateHandle.get<String>(KEY_ACTIVE_NOTE_ID)
        if (restoredNoteId != null) {
            openNote(restoredNoteId)
        }
    }

    private fun observeSettingsFromDataStore() {
        viewModelScope.launch {
            repository.settingsFlow.collectLatest { stored ->
                isAscendingSort.value = stored.isAscendingSort
                savedStateHandle[KEY_SORT_ASC] = stored.isAscendingSort
                savedStateHandle[KEY_THEME_MODE] = stored.themeMode.name
                savedStateHandle[KEY_COLOR_PALETTE] = stored.colorPalette.name
                _uiState.update {
                    it.copy(
                        themeMode = stored.themeMode,
                        colorPalette = stored.colorPalette,
                        isAscendingSort = stored.isAscendingSort,
                        lastSyncTimestamp = stored.lastSyncTimestamp
                    )
                }
            }
        }
    }

    private fun observeRoomNotes() {
        if (observeJob?.isActive == true) return
        observeJob = viewModelScope.launch {
            val debouncedQuery = query
                .map { it.trim() }
                .debounce(300.milliseconds)
                .distinctUntilChanged()

            combine(
                debouncedQuery,
                isAscendingSort
            ) { text, isAsc ->
                visiblePageCount.value = 1
                SearchParams(query = text, isAscending = isAsc)
            }.flatMapLatest { params ->
                combine(
                    observeNotesUseCase(params.query, params.isAscending),
                    visiblePageCount
                ) { allMatchingNotes, pages ->
                    Triple(params, allMatchingNotes, pages)
                }
            }.collectLatest { (params, allMatchingNotes, pages) ->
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
                    return@collectLatest
                }

                val limit = pages * PAGE_SIZE
                val visibleItems = allMatchingNotes.take(limit)
                val nextCursor = if (allMatchingNotes.size > limit) "page-${pages + 1}" else null

                val screenResult = when {
                    visibleItems.isNotEmpty() -> NotesResult.Content(visibleItems)
                    params.query.isNotBlank() -> NotesResult.EmptySearch(params.query)
                    else -> NotesResult.Empty
                }

                val activeId = _uiState.value.activeNote?.id
                val updatedActive = if (activeId != null) {
                    allMatchingNotes.find { it.id == activeId } ?: _uiState.value.activeNote
                } else {
                    null
                }

                _uiState.update {
                    it.copy(
                        result = screenResult,
                        activeNote = updatedActive,
                        nextCursor = nextCursor,
                        appendLoading = false
                    )
                }
            }
        }
    }

    fun refreshActiveNote(noteId: String? = _uiState.value.activeNote?.id, isManual: Boolean = true) {
        val targetId = noteId ?: savedStateHandle.get<String>(KEY_ACTIVE_NOTE_ID) ?: return
        if (refreshJob?.isActive == true) return
        if (retryNotBefore?.hasNotPassedNow() == true) {
            if (isManual) {
                _uiState.update {
                    it.copy(userMessageRes = NetworkError.RateLimited(null).userMessageRes())
                }
            }
            return
        }

        refreshJob = viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true) }
            val res = withContext(Dispatchers.IO) {
                repository.refreshSingleNoteFromServer(targetId)
            }
            when (res) {
                is LoadResult.Success -> {
                    retryNotBefore = null
                    _uiState.update {
                        it.copy(
                            activeNote = res.value,
                            isRefreshing = false,
                            isCacheStale = false,
                            lastSyncTimestamp = res.value.shareMeta?.lastSyncedAt ?: it.lastSyncTimestamp,
                            userMessageRes = if (isManual) R.string.msg_sync_completed else it.userMessageRes
                        )
                    }
                }
                is LoadResult.Failure -> {
                    postponeRetry(res.error)
                    _uiState.update {
                        it.copy(
                            isRefreshing = false,
                            isCacheStale = true,
                            userMessageRes = if (isManual) res.error.userMessageRes() else it.userMessageRes
                        )
                    }
                }
            }
        }
    }

    fun onLoadMore() {
        val current = _uiState.value
        if (current.nextCursor == null || current.appendLoading) return
        visiblePageCount.update { it + 1 }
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
            is NotesAction.ScheduleReminder -> scheduleReminder(action.noteId, action.triggerAtMillis)
            is NotesAction.CancelReminder -> cancelReminder(action.noteId)
            is NotesAction.ChangeThemeMode -> changeThemeMode(action.mode)
            is NotesAction.ChangeColorPalette -> changeColorPalette(action.palette)
            is NotesAction.SearchQueryChanged -> onSearchQueryChanged(action.query)
            is NotesAction.LoadMore -> onLoadMore()
            is NotesAction.RefreshSharedNotes -> refreshActiveNote(isManual = true)
            is NotesAction.RetrySearch -> clearNotFoundError()
            is NotesAction.ReauthorizeAndRetry -> onReauthorizeAndRetry()
            is NotesAction.DeleteNote -> deleteNote(action.noteId)
        }
    }

    private fun deleteNote(id: String) {
        openNoteJob?.cancel()
        refreshJob?.cancel()
        savedStateHandle[KEY_ACTIVE_NOTE_ID] = null
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                deleteNoteUseCase(id)
            }
            _uiState.update {
                it.copy(
                    activeNote = if (it.activeNote?.id == id) null else it.activeNote,
                    isDetailLoading = false,
                    isRefreshing = false,
                    isCacheStale = false,
                    detailError = null,
                    userMessageRes = R.string.note_deleted_message
                )
            }
        }
    }

    private fun scheduleReminder(noteId: String, triggerAtMillis: Long) {
        if (triggerAtMillis <= System.currentTimeMillis()) {
            _uiState.update { it.copy(userMessageRes = R.string.msg_reminder_time_in_past) }
            return
        }

        viewModelScope.launch {
            val current = _uiState.value.activeNote?.takeIf { it.id == noteId }
                ?: withContext(Dispatchers.IO) {
                    (repository.getNoteById(noteId) as? LoadResult.Success)?.value
                }
                ?: return@launch

            val usedExact = withContext(Dispatchers.IO) {
                scheduleNoteReminderUseCase(
                    noteId = noteId,
                    currentNote = current,
                    triggerAtMillis = triggerAtMillis
                )
            }
            _uiState.update { state ->
                val updatedNote = state.activeNote?.takeIf { it.id == noteId }?.copy(
                    reminderAt = triggerAtMillis,
                    reminderStatus = ReminderStatus.SCHEDULED
                ) ?: state.activeNote
                state.copy(
                    activeNote = updatedNote,
                    userMessageRes = if (usedExact) {
                        R.string.msg_reminder_scheduled_exact
                    } else {
                        R.string.msg_reminder_scheduled_inexact
                    }
                )
            }
        }
    }

    private fun cancelReminder(noteId: String) {
        viewModelScope.launch {
            val current = _uiState.value.activeNote
            withContext(Dispatchers.IO) {
                reminderScheduler.cancelReminder(
                    noteId = noteId,
                    noteTitle = current?.title.orEmpty(),
                    noteContent = current?.content.orEmpty()
                )
            }
            _uiState.update { state ->
                val updatedNote = state.activeNote?.takeIf { it.id == noteId }?.copy(
                    reminderAt = null,
                    reminderStatus = ReminderStatus.NONE
                ) ?: state.activeNote
                state.copy(
                    activeNote = updatedNote,
                    userMessageRes = R.string.msg_reminder_cancelled
                )
            }
        }
    }

    fun setOnlineStatus(isOnline: Boolean) {
        repository.setNetworkAvailable(isOnline)
        if (isOnline) {
            viewModelScope.launch(Dispatchers.IO) {
                repository.syncPendingSharedNotes()
            }
        }
    }

    private fun onSearchQueryChanged(newQuery: String) {
        savedStateHandle[KEY_SEARCH_QUERY] = newQuery
        _uiState.update { it.copy(query = newQuery) }
    }

    private fun onReauthorizeAndRetry() {
        repository.refreshAuthToken()
        savedStateHandle[KEY_ERROR_NOTE_ID] = null
        _uiState.update { it.copy(userMessageRes = R.string.msg_token_refreshed) }
        refreshActiveNote(isManual = true)
    }

    fun openNote(id: String, forceRemote: Boolean = false) {
        val alreadyActive = _uiState.value.activeNote?.takeIf { it.id == id }
        if (!forceRemote && alreadyActive != null) {
            return
        }
        openNoteJob?.cancel()

        if (!forceRemote) {
            val inList = (_uiState.value.result as? NotesResult.Content)?.notes?.find { it.id == id }
            if (inList != null) {
                savedStateHandle[KEY_ERROR_NOTE_ID] = null
                savedStateHandle[KEY_ACTIVE_NOTE_ID] = inList.id
                viewModelScope.launch {
                    val stale = withContext(Dispatchers.IO) {
                        repository.isNoteCacheStale(inList.id)
                    }
                    _uiState.update {
                        it.copy(
                            activeNote = inList,
                            isDetailLoading = false,
                            detailError = null,
                            isCacheStale = stale,
                            lastSyncTimestamp = inList.shareMeta?.lastSyncedAt ?: it.lastSyncTimestamp
                        )
                    }
                    if (inList.shareMeta != null) {
                        refreshActiveNote(noteId = inList.id, isManual = false)
                    }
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
            val res = withContext(Dispatchers.IO) {
                repository.getNoteById(id, forceRemote = forceRemote)
            }
            when (res) {
                is LoadResult.Success -> {
                    savedStateHandle[KEY_ERROR_NOTE_ID] = null
                    savedStateHandle[KEY_ACTIVE_NOTE_ID] = res.value.id
                    val stale = withContext(Dispatchers.IO) {
                        repository.isNoteCacheStale(res.value.id)
                    }
                    _uiState.update {
                        it.copy(
                            activeNote = res.value,
                            isDetailLoading = false,
                            detailError = null,
                            isCacheStale = stale,
                            lastSyncTimestamp = res.value.shareMeta?.lastSyncedAt ?: it.lastSyncTimestamp
                        )
                    }
                    if (!forceRemote && res.value.shareMeta != null) {
                        refreshActiveNote(noteId = res.value.id, isManual = false)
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
            val res = withContext(Dispatchers.IO) {
                saveNoteUseCase(id, title, content)
            }
            when (res) {
                is LoadResult.Success -> {
                    val savedNote = res.value
                    val isPending = savedNote.shareMeta?.syncStatus == SyncStatus.PENDING
                    _uiState.update {
                        it.copy(
                            activeNote = savedNote,
                            isDetailLoading = false,
                            detailError = null,
                            isCacheStale = isPending,
                            lastSyncTimestamp = savedNote.shareMeta?.lastSyncedAt ?: it.lastSyncTimestamp,
                            userMessageRes = if (isPending) {
                                R.string.msg_note_export_queued_offline
                            } else {
                                R.string.note_saved_message
                            }
                        )
                    }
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
        refreshJob?.cancel()
        savedStateHandle[KEY_ACTIVE_NOTE_ID] = null
        _uiState.update {
            it.copy(
                activeNote = null,
                isDetailLoading = false,
                isRefreshing = false,
                isCacheStale = false,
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
        savedStateHandle[KEY_ERROR_NOTE_ID] = null
    }

    private fun toggleSort() {
        val newSortAsc = !isAscendingSort.value
        isAscendingSort.value = newSortAsc
        savedStateHandle[KEY_SORT_ASC] = newSortAsc
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateSortOrder(newSortAsc)
        }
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

    fun exportNoteForSharing(noteId: String, onExportSuccess: (String) -> Unit) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                repository.exportNoteToServer(noteId)
            }
            when (res) {
                is LoadResult.Success -> {
                    _uiState.update {
                        it.copy(
                            activeNote = if (it.activeNote?.id == noteId) res.value else it.activeNote,
                            isCacheStale = false,
                            lastSyncTimestamp = res.value.shareMeta?.lastSyncedAt ?: it.lastSyncTimestamp,
                            userMessageRes = R.string.msg_note_exported
                        )
                    }
                    onExportSuccess(res.value.id)
                }
                is LoadResult.Failure -> {
                    val updatedLocal = withContext(Dispatchers.IO) {
                        (repository.getNoteById(noteId) as? LoadResult.Success)?.value
                    }
                    _uiState.update {
                        it.copy(
                            activeNote = if (it.activeNote?.id == noteId && updatedLocal != null) updatedLocal else it.activeNote,
                            isCacheStale = true,
                            userMessageRes = R.string.msg_note_export_queued_offline
                        )
                    }
                }
            }
        }
    }

    private fun toggleFavorite(id: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                repository.toggleFavorite(id)
            }
            when (res) {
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
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateThemeMode(mode)
        }
    }

    private fun changeColorPalette(palette: AppColorPalette) {
        savedStateHandle[KEY_COLOR_PALETTE] = palette.name
        _uiState.update { it.copy(colorPalette = palette) }
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateColorPalette(palette)
        }
    }
}