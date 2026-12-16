package com.brainpad.app.model

import java.util.UUID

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