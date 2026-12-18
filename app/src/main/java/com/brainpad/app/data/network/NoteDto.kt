package com.brainpad.app.data.network

import com.brainpad.core.model.Note
import com.brainpad.core.model.NotePage
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class NoteDto(
    val id: String,
    @SerialName("note_title") val title: String,
    val content: String,
    val timestamp: Long = 0L,
    @SerialName("is_favorite") val isFavorite: Boolean = false,
    @SerialName("expires_at") val expiresAt: Long? = null
)

@Serializable
data class NotePageDto(
    val items: List<NoteDto>,
    @SerialName("next_cursor") val nextCursor: String? = null
)

@Serializable
data class CreateNoteDto(
    val id: String,
    @SerialName("note_title") val title: String,
    val content: String,
    @SerialName("expires_in_days") val expiresInDays: Int = 7
)

@Serializable
data class UpdateNoteDto(
    @SerialName("note_title") val title: String,
    val content: String,
    @SerialName("is_favorite") val isFavorite: Boolean,
    val version: Long = 1L
)

@Serializable
data class ApiErrorDto(
    val code: String? = null
)

class InvalidPayloadException : Exception()

fun NoteDto.toDomain(): Note {
    if (id.isBlank() || title.isBlank()) {
        throw InvalidPayloadException()
    }
    return Note(
        id = id,
        title = title,
        content = content,
        timestamp = if (timestamp > 0L) timestamp else System.currentTimeMillis(),
        isFavorite = isFavorite
    )
}

fun NotePageDto.toDomain(): NotePage = NotePage(
    items = items.map { it.toDomain() },
    nextCursor = nextCursor
)