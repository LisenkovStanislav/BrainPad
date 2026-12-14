package com.brainpad.app.data.local

import com.brainpad.app.model.Note
import com.brainpad.app.model.ReminderStatus
import com.brainpad.app.model.SearchParams
import com.brainpad.app.model.SharedNoteMeta
import com.brainpad.app.model.SyncStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

interface NoteLocalDataSource {
    fun observeNotes(params: SearchParams): Flow<List<Note>>
    fun observeNoteById(id: String): Flow<Note?>
    suspend fun getNoteById(id: String): Note?
    fun getNoteByIdCached(id: String): Note?
    suspend fun countNotes(): Int
    suspend fun getSharedNotes(): List<Note>
    suspend fun getPendingSharedNotes(): List<Note>
    suspend fun getScheduledReminderNotes(): List<Note>
    suspend fun updateReminderState(noteId: String, reminderAt: Long?, status: ReminderStatus)
    suspend fun saveNoteWithShareMeta(note: Note, shareMeta: SharedNoteMeta? = note.shareMeta)
    suspend fun updateShareSyncStatus(noteId: String, status: SyncStatus, syncedAt: Long)
    suspend fun removeShareMeta(noteId: String)
    suspend fun ensureSeeded(notes: List<Note>)
}

class RoomNoteLocalDataSource(
    private val dao: NoteDao
) : NoteLocalDataSource {

    private val memoryMirror = ConcurrentHashMap<String, Note>()

    override fun observeNotes(params: SearchParams): Flow<List<Note>> =
        dao.observeNotesWithShareMeta(
            query = params.query.trim(),
            isAscending = params.isAscending
        ).map { list ->
            list.map { item ->
                item.toDomain().also { domain ->
                    memoryMirror[domain.id] = domain
                }
            }
        }

    override fun observeNoteById(id: String): Flow<Note?> =
        dao.observeNoteById(id).map { entity ->
            entity?.toDomain()?.also { domain ->
                memoryMirror[domain.id] = domain
            }
        }

    override suspend fun getNoteById(id: String): Note? =
        dao.getNoteWithShareMetaById(id)?.toDomain()?.also { domain ->
            memoryMirror[domain.id] = domain
        }

    override fun getNoteByIdCached(id: String): Note? = memoryMirror[id]

    override suspend fun countNotes(): Int = dao.countNotes()

    override suspend fun getSharedNotes(): List<Note> =
        dao.getAllSharedNotes().map { it.toDomain() }

    override suspend fun getPendingSharedNotes(): List<Note> =
        dao.getPendingSharedNotes().map { it.toDomain() }

    override suspend fun getScheduledReminderNotes(): List<Note> =
        dao.getScheduledReminderNotes().mapNotNull { getNoteById(it.id) }

    override suspend fun updateReminderState(
        noteId: String,
        reminderAt: Long?,
        status: ReminderStatus
    ) {
        dao.updateReminderState(noteId, reminderAt, status)
        memoryMirror[noteId]?.let { existing ->
            memoryMirror[noteId] = existing.copy(
                reminderAt = reminderAt,
                reminderStatus = status
            )
        }
    }

    override suspend fun saveNoteWithShareMeta(
        note: Note,
        shareMeta: SharedNoteMeta?
    ) {
        val updated = note.copy(shareMeta = shareMeta)
        dao.saveNoteWithShareMetaTransaction(
            note = updated.toEntity(),
            shareMeta = shareMeta?.toEntity()
        )
        memoryMirror[updated.id] = updated
    }

    override suspend fun updateShareSyncStatus(
        noteId: String,
        status: SyncStatus,
        syncedAt: Long
    ) {
        dao.updateShareSyncStatus(noteId, status, syncedAt)
        memoryMirror[noteId]?.let { existing ->
            val updatedMeta = existing.shareMeta?.copy(
                syncStatus = status,
                lastSyncedAt = syncedAt
            )
            memoryMirror[noteId] = existing.copy(shareMeta = updatedMeta)
        }
    }

    override suspend fun removeShareMeta(noteId: String) {
        dao.deleteShareMeta(noteId)
        memoryMirror[noteId]?.let { existing ->
            memoryMirror[noteId] = existing.copy(shareMeta = null)
        }
    }

    override suspend fun ensureSeeded(notes: List<Note>) {
        if (dao.countNotes() == 0 && notes.isNotEmpty()) {
            val entities = notes.map { it.toEntity() }
            val metas = notes.mapNotNull { it.shareMeta?.toEntity() }
            dao.seedInitialNotesTransaction(entities, metas)
            notes.forEach { memoryMirror[it.id] = it }
        }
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

    override fun getNoteByIdCached(id: String): Note? = notesFlow.value[id]

    override suspend fun countNotes(): Int = mutex.withLock {
        notesFlow.value.size
    }

    override suspend fun getSharedNotes(): List<Note> = mutex.withLock {
        notesFlow.value.values.filter { it.shareMeta != null }
    }

    override suspend fun getPendingSharedNotes(): List<Note> = mutex.withLock {
        notesFlow.value.values.filter {
            it.shareMeta != null && it.shareMeta.syncStatus != SyncStatus.SYNCED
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
}