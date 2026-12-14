package com.brainpad.app.model

import androidx.annotation.StringRes
import com.brainpad.app.data.network.NetworkError

enum class AppThemeMode {
    SYSTEM, LIGHT, DARK
}

enum class AppColorPalette {
    DYNAMIC, DEFAULT, MONOCHROME
}

data class SearchParams(
    val query: String,
    val isAscending: Boolean
)

data class NotesUiState(
    val query: String = "",
    val result: NotesResult = NotesResult.Loading,
    val activeNote: Note? = null,
    val isDetailLoading: Boolean = false,
    val detailError: NetworkError? = null,
    val isAscendingSort: Boolean = false,
    val nextCursor: String? = null,
    val appendLoading: Boolean = false,
    val appendError: NetworkError? = null,
    val isRefreshing: Boolean = false,
    val isCacheStale: Boolean = false,
    val lastSyncTimestamp: Long? = null,
    @StringRes val userMessageRes: Int? = null,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val colorPalette: AppColorPalette = AppColorPalette.DYNAMIC
)

sealed interface NotesResult {
    data object Loading : NotesResult
    data object Empty : NotesResult
    data class EmptySearch(val query: String) : NotesResult
    data class Content(val notes: List<Note>) : NotesResult
    data class Error(
        val notFoundId: String,
        val networkError: NetworkError? = null
    ) : NotesResult
}

sealed interface NotesAction {
    data class OpenNote(val noteId: String) : NotesAction
    data class SaveNote(val noteId: String, val title: String, val content: String) : NotesAction
    data class ToggleFavorite(val noteId: String) : NotesAction
    data class ScheduleReminder(val noteId: String, val triggerAtMillis: Long) : NotesAction
    data class CancelReminder(val noteId: String) : NotesAction
    data class ChangeThemeMode(val mode: AppThemeMode) : NotesAction
    data class ChangeColorPalette(val palette: AppColorPalette) : NotesAction
    data class SearchQueryChanged(val query: String) : NotesAction
    data object LoadMore : NotesAction
    data object RefreshSharedNotes : NotesAction
    data object RetrySearch : NotesAction
    data object ReauthorizeAndRetry : NotesAction
    data object CloseNote : NotesAction
    data object ToggleSort : NotesAction
    data object ClearError : NotesAction
    data object MessageShown : NotesAction
}