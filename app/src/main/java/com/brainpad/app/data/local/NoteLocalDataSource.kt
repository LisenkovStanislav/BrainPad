package com.brainpad.app.data.local

import com.brainpad.app.di.IoDispatcher
import com.brainpad.core.model.Note
import com.brainpad.core.model.ReminderStatus
import com.brainpad.core.model.SearchParams
import com.brainpad.core.model.SharedNoteMeta
import com.brainpad.core.model.SyncStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

interface NoteLocalDataSource {
    fun observeNotes(params: SearchParams): Flow<List<Note>>
    fun observeNoteById(id: String): Flow<Note?>
    suspend fun getNoteById(id: String): Note?
    suspend fun countNotes(): Int
    suspend fun getSharedNotes(): List<Note>
    suspend fun getPendingSharedNotes(): List<Note>
    suspend fun getScheduledReminderNotes(): List<Note>
    suspend fun updateReminderState(noteId: String, reminderAt: Long?, status: ReminderStatus)
    suspend fun saveNoteWithShareMeta(note: Note, shareMeta: SharedNoteMeta? = note.shareMeta)
    suspend fun updateShareSyncStatus(noteId: String, status: SyncStatus, syncedAt: Long)
    suspend fun removeShareMeta(noteId: String)
    suspend fun ensureSeeded(notes: List<Note>)
    suspend fun deleteNoteById(id: String)
}

@Singleton
class RoomNoteLocalDataSource @Inject constructor(
    private val dao: NoteDao,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher
) : NoteLocalDataSource {

    override fun observeNotes(params: SearchParams): Flow<List<Note>> =
        dao.observeNotesWithShareMeta(
            query = params.query.trim(),
            isAscending = params.isAscending
        )
            .map { list -> list.map { it.toDomain() } }
            .flowOn(ioDispatcher)

    override fun observeNoteById(id: String): Flow<Note?> =
        dao.observeNoteById(id)
            .map { entity -> entity?.toDomain() }
            .flowOn(ioDispatcher)

    override suspend fun getNoteById(id: String): Note? = withContext(ioDispatcher) {
        dao.getNoteWithShareMetaById(id)?.toDomain()
    }

    override suspend fun countNotes(): Int = withContext(ioDispatcher) {
        dao.countNotes()
    }

    override suspend fun getSharedNotes(): List<Note> = withContext(ioDispatcher) {
        dao.getSharedNoteIds().mapNotNull { id ->
            dao.getNoteWithShareMetaById(id)?.toDomain()
        }
    }

    override suspend fun getPendingSharedNotes(): List<Note> = withContext(ioDispatcher) {
        dao.getPendingSharedNoteIds().mapNotNull { id ->
            dao.getNoteWithShareMetaById(id)?.toDomain()
        }
    }

    override suspend fun getScheduledReminderNotes(): List<Note> = withContext(ioDispatcher) {
        dao.getScheduledReminderNotes().mapNotNull { entity ->
            dao.getNoteWithShareMetaById(entity.id)?.toDomain()
        }
    }

    override suspend fun updateReminderState(
        noteId: String,
        reminderAt: Long?,
        status: ReminderStatus
    ) = withContext(ioDispatcher) {
        dao.updateReminderState(noteId, reminderAt, status)
    }

    override suspend fun saveNoteWithShareMeta(
        note: Note,
        shareMeta: SharedNoteMeta?
    ) = withContext(ioDispatcher) {
        val noteEntity = note.copy(shareMeta = shareMeta).toEntity()
        if (shareMeta != null) {
            dao.saveNoteWithShareMetaTransaction(
                note = noteEntity,
                shareMeta = shareMeta.toEntity()
            )
        } else {
            dao.upsertNote(noteEntity)
        }
    }

    override suspend fun updateShareSyncStatus(
        noteId: String,
        status: SyncStatus,
        syncedAt: Long
    ) = withContext(ioDispatcher) {
        dao.updateShareSyncStatus(noteId, status, syncedAt)
    }

    override suspend fun removeShareMeta(noteId: String) = withContext(ioDispatcher) {
        dao.deleteShareMeta(noteId)
    }

    override suspend fun ensureSeeded(notes: List<Note>) = withContext(ioDispatcher) {
        if (dao.countNotes() == 0 && notes.isNotEmpty()) {
            val entities = notes.map { it.toEntity() }
            val metas = notes.mapNotNull { it.shareMeta?.toEntity() }
            dao.seedInitialNotesTransaction(entities, metas)
        }
    }

    override suspend fun deleteNoteById(id: String) = withContext(ioDispatcher) {
        dao.deleteNoteById(id)
    }
}

class InMemoryNoteLocalDataSource(
    initialNotes: List<Note> = emptyList()
) : NoteLocalDataSource {

    private val mutex = Mutex()
    private val notesFlow = MutableStateFlow(
        initialNotes.associateByTo(LinkedHashMap()) { it.id }
    )

    override fun observeNotes(params: SearchParams): Flow<List<Note>> =
        notesFlow.map { map ->
            val q = params.query.trim()
            val filtered = if (q.isBlank()) {
                map.values.toList()
            } else {
                map.values.filter {
                    it.title.contains(q, ignoreCase = true) ||
                            it.content.contains(q, ignoreCase = true)
                }
            }
            if (params.isAscending) {
                filtered.sortedBy { it.timestamp }
            } else {
                filtered.sortedByDescending { it.timestamp }
            }
        }

    override fun observeNoteById(id: String): Flow<Note?> =
        notesFlow.map { it[id] }

    override suspend fun getNoteById(id: String): Note? = mutex.withLock {
        notesFlow.value[id]
    }

    override suspend fun countNotes(): Int = mutex.withLock {
        notesFlow.value.size
    }

    override suspend fun getSharedNotes(): List<Note> = mutex.withLock {
        notesFlow.value.values.filter { it.shareMeta != null }
    }

    override suspend fun getPendingSharedNotes(): List<Note> = mutex.withLock {
        notesFlow.value.values.filter { note ->
            val meta = note.shareMeta
            meta != null && meta.syncStatus != SyncStatus.SYNCED
        }
    }

    override suspend fun getScheduledReminderNotes(): List<Note> = mutex.withLock {
        notesFlow.value.values.filter {
            it.reminderStatus == ReminderStatus.SCHEDULED && it.reminderAt != null
        }
    }

    override suspend fun updateReminderState(
        noteId: String,
        reminderAt: Long?,
        status: ReminderStatus
    ) = mutex.withLock {
        notesFlow.update { current ->
            val existing = current[noteId] ?: return@update current
            LinkedHashMap(current).apply {
                put(noteId, existing.copy(reminderAt = reminderAt, reminderStatus = status))
            }
        }
    }

    override suspend fun saveNoteWithShareMeta(
        note: Note,
        shareMeta: SharedNoteMeta?
    ) = mutex.withLock {
        val updated = note.copy(shareMeta = shareMeta)
        notesFlow.update { current ->
            LinkedHashMap(current).apply { put(updated.id, updated) }
        }
    }

    override suspend fun updateShareSyncStatus(
        noteId: String,
        status: SyncStatus,
        syncedAt: Long
    ) = mutex.withLock {
        notesFlow.update { current ->
            val existing = current[noteId] ?: return@update current
            val meta = existing.shareMeta?.copy(syncStatus = status, lastSyncedAt = syncedAt)
            LinkedHashMap(current).apply { put(noteId, existing.copy(shareMeta = meta)) }
        }
    }

    override suspend fun removeShareMeta(noteId: String) = mutex.withLock {
        notesFlow.update { current ->
            val existing = current[noteId] ?: return@update current
            LinkedHashMap(current).apply { put(noteId, existing.copy(shareMeta = null)) }
        }
    }

    override suspend fun ensureSeeded(notes: List<Note>) = mutex.withLock {
        if (notesFlow.value.isEmpty() && notes.isNotEmpty()) {
            notesFlow.value = notes.associateByTo(LinkedHashMap()) { it.id }
        }
    }

    override suspend fun deleteNoteById(id: String) = mutex.withLock {
        notesFlow.update { current ->
            LinkedHashMap(current).apply { remove(id) }
        }
    }
}