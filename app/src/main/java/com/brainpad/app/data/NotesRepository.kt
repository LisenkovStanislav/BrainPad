package com.brainpad.app.data

import com.brainpad.app.model.Note
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds

data class SearchLoadResult(
    val matchedNotes: List<Note>,
    val totalNotesCount: Int,
    val favoritesFailed: Boolean = false
)

class NotesRepository(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val cpuDispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    private val mutex = Mutex()

    private val notesStorage = mutableListOf(
        Note(
            id = "949a5444-46bc-4464-894e-289b57dff8da",
            title = "Note 1",
            content = "Lecture 1\nIntroduction to Android\nAndroid is an operating system " +
                    "developed by Google, designed primarily for smartphones and tablets " +
                    "(touchscreen-based mobile devices originally; later for other devices, " +
                    "such as TVs), based on a modified version of the Linux kernel and other " +
                    "open-source software.",
            timestamp = 1710000000000L,
            isFavorite = true
        ),
        Note(
            id = "672f8d2b-3651-4e7a-b8c2-34dfb9aad232",
            title = "Note 2",
            content = "Coroutines and Flow allow asynchronous non-blocking programming in Kotlin.",
            timestamp = 1710086400000L,
            isFavorite = false
        )
    )

    private val favoriteIdsStorage = mutableSetOf(
        "949a5444-46bc-4464-894e-289b57dff8da"
    )

    suspend fun searchNotes(query: String, isAscending: Boolean): SearchLoadResult = supervisorScope {
        val rawNotesDeferred = async(ioDispatcher) {
            loadNotesFromStorage(query)
        }
        val favoriteIdsDeferred = async(ioDispatcher) {
            loadFavoriteIdsFromStorage()
        }

        val rawNotes = rawNotesDeferred.await()
        var favoritesFailed = false
        val favoriteIds = try {
            favoriteIdsDeferred.await()
        } catch (e: IOException) {
            favoritesFailed = true
            emptySet()
        }

        withContext(cpuDispatcher) {
            val mergedNotes = mutableListOf<Note>()
            for (note in rawNotes) {
                ensureActive()
                val isFav = if (favoritesFailed) note.isFavorite else favoriteIds.contains(note.id)
                mergedNotes.add(note.copy(isFavorite = isFav))
            }

            val filtered = if (query.isBlank()) {
                mergedNotes
            } else {
                mergedNotes.filter { note ->
                    ensureActive()
                    note.title.contains(query, ignoreCase = true) ||
                            note.content.contains(query, ignoreCase = true)
                }
            }

            val sorted = if (isAscending) {
                filtered.sortedBy { it.timestamp }
            } else {
                filtered.sortedByDescending { it.timestamp }
            }

            SearchLoadResult(
                matchedNotes = sorted,
                totalNotesCount = mergedNotes.size,
                favoritesFailed = favoritesFailed
            )
        }
    }

    private suspend fun loadNotesFromStorage(query: String): List<Note> {
        delay(250.milliseconds)
        if (query.equals("error", ignoreCase = true)) {
            throw IOException("Storage read error")
        }
        return mutex.withLock {
            notesStorage.toList()
        }
    }

    private suspend fun loadFavoriteIdsFromStorage(): Set<String> {
        delay(200.milliseconds)
        return mutex.withLock {
            favoriteIdsStorage.toSet()
        }
    }

    suspend fun getNoteById(id: String): Note? = mutex.withLock {
        val note = notesStorage.find { it.id == id } ?: return@withLock null
        note.copy(isFavorite = favoriteIdsStorage.contains(note.id))
    }

    fun getNoteByIdSync(id: String): Note? {
        val note = notesStorage.find { it.id == id } ?: return null
        return note.copy(isFavorite = favoriteIdsStorage.contains(note.id))
    }

    suspend fun saveNote(id: String, title: String, content: String): Note = withContext(ioDispatcher) {
        mutex.withLock {
            val index = notesStorage.indexOfFirst { it.id == id }
            if (index != -1) {
                val isFav = favoriteIdsStorage.contains(id)
                notesStorage[index].copy(
                    title = title,
                    content = content,
                    timestamp = System.currentTimeMillis(),
                    isFavorite = isFav
                ).also { notesStorage[index] = it }
            } else {
                Note(
                    id = id,
                    title = title,
                    content = content,
                    timestamp = System.currentTimeMillis(),
                    isFavorite = false
                ).also { notesStorage.add(0, it) }
            }
        }
    }

    suspend fun toggleFavorite(id: String): Boolean = withContext(ioDispatcher) {
        mutex.withLock {
            val isNowFavorite = if (favoriteIdsStorage.contains(id)) {
                favoriteIdsStorage.remove(id)
                false
            } else {
                favoriteIdsStorage.add(id)
                true
            }
            val index = notesStorage.indexOfFirst { it.id == id }
            if (index != -1) {
                notesStorage[index] = notesStorage[index].copy(isFavorite = isNowFavorite)
            }
            isNowFavorite
        }
    }
}