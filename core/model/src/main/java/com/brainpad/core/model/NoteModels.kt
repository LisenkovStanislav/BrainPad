package com.brainpad.core.model

import java.util.UUID
import kotlin.time.Duration

enum class AppThemeMode {
    SYSTEM, LIGHT, DARK
}

enum class AppColorPalette {
    DYNAMIC, DEFAULT, MONOCHROME
}

enum class SyncStatus {
    SYNCED,
    PENDING,
    FAILED
}

enum class ReminderStatus {
    NONE,
    SCHEDULED,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class SearchParams(
    val query: String,
    val isAscending: Boolean
)

data class SharedNoteMeta(
    val noteOwnerId: String,
    val deepLinkUrl: String,
    val expiresAt: Long,
    val lastSyncedAt: Long,
    val syncStatus: SyncStatus = SyncStatus.SYNCED
)

data class Note(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val content: String,
    val timestamp: Long = System.currentTimeMillis(),
    val isFavorite: Boolean = false,
    val aiSummary: String? = null,
    val reminderAt: Long? = null,
    val reminderStatus: ReminderStatus = ReminderStatus.NONE,
    val reminderProgress: Int = 0,
    val shareMeta: SharedNoteMeta? = null
)

data class NotePage(
    val items: List<Note>,
    val nextCursor: String? = null
)

data class StoredSettings(
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val colorPalette: AppColorPalette = AppColorPalette.DYNAMIC,
    val isAscendingSort: Boolean = false,
    val lastSyncTimestamp: Long? = null
)

sealed interface NetworkError {
    data object Unauthorized : NetworkError
    data object NotFound : NetworkError
    data class Conflict(val reloadAllowed: Boolean) : NetworkError
    data class RateLimited(val retryAfter: Duration?) : NetworkError
    data object Unavailable : NetworkError
    data object InvalidData : NetworkError
}

sealed interface LoadResult<out T> {
    data class Success<T>(val value: T) : LoadResult<T>
    data class Failure(val error: NetworkError) : LoadResult<Nothing>
}