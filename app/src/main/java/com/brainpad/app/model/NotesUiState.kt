package com.brainpad.app.model

enum class AppThemeMode {
    SYSTEM, LIGHT, DARK
}

enum class AppColorPalette {
    DYNAMIC, DEFAULT, MONOCHROME
}

data class NotesUiState(
    val result: NotesResult = NotesResult.Loading,
    val activeNote: Note? = null,
    val isAscendingSort: Boolean = false,
    val userMessage: String? = null,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val colorPalette: AppColorPalette = AppColorPalette.DYNAMIC
)

sealed interface NotesResult {
    data object Loading : NotesResult
    data object Empty : NotesResult
    data class Content(val notes: List<Note>) : NotesResult
    data class Error(val notFoundId: String) : NotesResult
}

sealed interface NotesAction {
    data class OpenNote(val noteId: String) : NotesAction
    data class SaveNote(val noteId: String, val title: String, val content: String) : NotesAction
    data class ToggleFavorite(val noteId: String) : NotesAction
    data class ChangeThemeMode(val mode: AppThemeMode) : NotesAction
    data class ChangeColorPalette(val palette: AppColorPalette) : NotesAction
    data object CloseNote : NotesAction
    data object ToggleSort : NotesAction
    data object ClearError : NotesAction
    data object MessageShown : NotesAction
}