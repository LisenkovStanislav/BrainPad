package com.brainpad.app.model

import java.util.UUID

enum class SyncStatus {
    SYNCED,
    PENDING,
    FAILED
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
    val shareMeta: SharedNoteMeta? = null
)

data class NotePage(
    val items: List<Note>,
    val nextCursor: String? = null
)