package com.brainpad.app.model

import java.util.UUID

data class Note(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val content: String,
    val timestamp: Long = System.currentTimeMillis(),
    val isFavorite: Boolean = false
)

data class NotePage(
    val items: List<Note>,
    val nextCursor: String? = null
)