package com.brainpad.app.data

import android.content.Context
import com.brainpad.app.data.local.BrainPadDatabase
import com.brainpad.app.data.local.InMemoryNoteLocalDataSource
import com.brainpad.app.data.local.InMemorySettingsStorage
import com.brainpad.app.data.local.NoteLocalDataSource
import com.brainpad.app.data.local.PreferencesSettingsStorage
import com.brainpad.app.data.local.RoomNoteLocalDataSource
import com.brainpad.app.data.local.SettingsStorage
import com.brainpad.app.data.local.StoredSettings
import com.brainpad.app.data.local.brainPadDataStore
import com.brainpad.app.data.network.ApiFailure
import com.brainpad.app.data.network.CreateNoteDto
import com.brainpad.app.data.network.InvalidPayloadException
import com.brainpad.app.data.network.LoadResult
import com.brainpad.app.data.network.LocalMockServer
import com.brainpad.app.data.network.MemoryTokenProvider
import com.brainpad.app.data.network.NetworkError
import com.brainpad.app.data.network.NoteApiService
import com.brainpad.app.data.network.RemoteNoteDataSource
import com.brainpad.app.data.network.createHttpClient
import com.brainpad.app.data.network.toDomain
import com.brainpad.app.model.AppColorPalette
import com.brainpad.app.model.AppThemeMode
import com.brainpad.app.model.Note
import com.brainpad.app.model.NotePage
import com.brainpad.app.model.ReminderStatus
import com.brainpad.app.model.SearchParams
import com.brainpad.app.model.SharedNoteMeta
import com.brainpad.app.model.SyncStatus
import io.ktor.client.call.NoTransformationFoundException
import io.ktor.http.Url
import io.ktor.serialization.ContentConvertException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.time.Clock

interface NoteRepository {
    val settingsFlow: Flow<StoredSettings>
    fun observeNotes(params: SearchParams): Flow<List<Note>>
    fun observeNoteById(id: String): Flow<Note?>

    suspend fun ensureInitialNotesSeeded()
    suspend fun refreshSharedNotes(): LoadResult<Unit>
    suspend fun refreshSingleNoteFromServer(id: String): LoadResult<Note>
    suspend fun syncPendingSharedNotes(): LoadResult<Unit>
    suspend fun isCacheStale(): Boolean
    suspend fun isNoteCacheStale(noteId: String): Boolean
    suspend fun hasCachedNotes(): Boolean

    suspend fun search(
        params: SearchParams,
        cursor: String? = null
    ): LoadResult<NotePage>

    suspend fun getNoteById(id: String, forceRemote: Boolean = false): LoadResult<Note>
    suspend fun saveNote(id: String, title: String, content: String): LoadResult<Note>
    suspend fun toggleFavorite(id: String): LoadResult<Note>
    suspend fun exportNoteToServer(id: String): LoadResult<Note>

    suspend fun updateThemeMode(mode: AppThemeMode)
    suspend fun updateColorPalette(palette: AppColorPalette)
    suspend fun updateSortOrder(isAscending: Boolean)

    fun refreshAuthToken()
    fun setNetworkAvailable(available: Boolean)
}

class NetworkNoteRepository(
    private val remote: RemoteNoteDataSource,
    private val tokenProvider: MemoryTokenProvider = MemoryTokenProvider(),
    private val local: NoteLocalDataSource = InMemoryNoteLocalDataSource(),
    private val settings: SettingsStorage = InMemorySettingsStorage(),
    private val clock: Clock = Clock.systemUTC(),
    private val cacheTtlMillis: Long = DEFAULT_CACHE_TTL_MILLIS,
    private val useLocalStorageForNotes: Boolean = false
) : NoteRepository {

    private val syncMutex = Mutex()

    override val settingsFlow: Flow<StoredSettings> = settings.settingsFlow

    override fun observeNotes(params: SearchParams): Flow<List<Note>> =
        local.observeNotes(params)

    override fun observeNoteById(id: String): Flow<Note?> =
        local.observeNoteById(id)

    override suspend fun ensureInitialNotesSeeded() {
        if (useLocalStorageForNotes) {
            local.ensureSeeded(seedInitialLocalNotes(clock.millis()))
        }
    }

    override suspend fun hasCachedNotes(): Boolean = local.countNotes() > 0

    override suspend fun isCacheStale(): Boolean {
        val lastSync = settings.getSettingsSnapshot().lastSyncTimestamp ?: return true
        val elapsed = clock.millis() - lastSync
        return elapsed >= cacheTtlMillis
    }

    override suspend fun isNoteCacheStale(noteId: String): Boolean {
        val note = local.getNoteById(noteId) ?: return false
        val meta = note.shareMeta ?: return false
        if (meta.syncStatus != SyncStatus.SYNCED) return true
        val elapsed = clock.millis() - meta.lastSyncedAt
        return elapsed >= cacheTtlMillis
    }

    override suspend fun syncPendingSharedNotes(): LoadResult<Unit> = syncMutex.withLock {
        val pendingList = local.getPendingSharedNotes()
        if (pendingList.isEmpty()) {
            return LoadResult.Success(Unit)
        }
        var lastFailure: LoadResult.Failure? = null
        for (note in pendingList) {
            try {
                val exportedDto = remote.create(
                    CreateNoteDto(
                        id = note.id,
                        title = note.title.ifBlank { "Untitled" },
                        content = note.content,
                        expiresInDays = 7
                    )
                )
                val now = clock.millis()
                val sevenDaysMillis = 7L * 24L * 60L * 60L * 1000L
                val updatedMeta = SharedNoteMeta(
                    noteOwnerId = note.id,
                    deepLinkUrl = "brainpad://note/${note.id}",
                    expiresAt = exportedDto.expiresAt ?: (now + sevenDaysMillis),
                    lastSyncedAt = now,
                    syncStatus = SyncStatus.SYNCED
                )
                local.saveNoteWithShareMeta(note.copy(shareMeta = updatedMeta), updatedMeta)
                settings.saveLastSyncTimestamp(now)
            } catch (error: Exception) {
                val failure = mapExceptionToFailure(error)
                local.updateShareSyncStatus(note.id, SyncStatus.PENDING, clock.millis())
                lastFailure = failure
            }
        }
        return lastFailure ?: LoadResult.Success(Unit)
    }

    override suspend fun refreshSingleNoteFromServer(id: String): LoadResult<Note> {
        val localNote = local.getNoteById(id)
        val localMeta = localNote?.shareMeta

        if (localNote != null && localMeta != null && localMeta.syncStatus == SyncStatus.PENDING) {
            return exportNoteToServer(id)
        }

        return try {
            val remoteDto = remote.getById(id)
            val remoteDomain = remoteDto.toDomain()
            val now = clock.millis()
            val sevenDaysMillis = 7L * 24L * 60L * 60L * 1000L

            if (localNote != null && localNote.timestamp > remoteDomain.timestamp) {
                return exportNoteToServer(id)
            }

            val updatedMeta = SharedNoteMeta(
                noteOwnerId = id,
                deepLinkUrl = "brainpad://note/$id",
                expiresAt = remoteDto.expiresAt ?: localMeta?.expiresAt ?: (now + sevenDaysMillis),
                lastSyncedAt = now,
                syncStatus = SyncStatus.SYNCED
            )

            val merged = if (localNote != null) {
                localNote.copy(
                    title = remoteDomain.title,
                    content = remoteDomain.content,
                    timestamp = remoteDomain.timestamp,
                    shareMeta = updatedMeta
                ).also {
                    local.saveNoteWithShareMeta(it, updatedMeta)
                }
            } else {
                remoteDomain.copy(shareMeta = updatedMeta)
            }
            settings.saveLastSyncTimestamp(now)
            LoadResult.Success(merged)
        } catch (error: Exception) {
            val failure = mapExceptionToFailure(error)
            if (failure.error is NetworkError.NotFound && localNote != null && localMeta != null) {
                return exportNoteToServer(id)
            }
            failure
        }
    }

    override suspend fun refreshSharedNotes(): LoadResult<Unit> {
        val pendingRes = syncPendingSharedNotes()
        if (pendingRes is LoadResult.Failure) {
            return pendingRes
        }

        val sharedNotes = local.getSharedNotes()
        var lastFailure: LoadResult.Failure? = null

        for (localNote in sharedNotes) {
            val meta = localNote.shareMeta ?: continue
            if (meta.syncStatus == SyncStatus.PENDING) continue

            when (val res = refreshSingleNoteFromServer(localNote.id)) {
                is LoadResult.Success -> Unit
                is LoadResult.Failure -> {
                    if (res.error !is NetworkError.NotFound) {
                        lastFailure = res
                    }
                }
            }
        }

        return if (lastFailure != null) {
            lastFailure
        } else {
            settings.saveLastSyncTimestamp(clock.millis())
            LoadResult.Success(Unit)
        }
    }

    override suspend fun search(
        params: SearchParams,
        cursor: String?
    ): LoadResult<NotePage> = try {
        val domainPage = remote.searchWithRetry(params, cursor).toDomain()
        domainPage.items.forEach { note ->
            local.saveNoteWithShareMeta(note, note.shareMeta)
        }
        LoadResult.Success(domainPage)
    } catch (error: Exception) {
        mapExceptionToFailure(error)
    }

    override suspend fun getNoteById(id: String, forceRemote: Boolean): LoadResult<Note> {
        val cached = local.getNoteById(id)
        if (!forceRemote && cached != null) {
            return LoadResult.Success(cached)
        }
        return refreshSingleNoteFromServer(id)
    }

    override suspend fun saveNote(
        id: String,
        title: String,
        content: String
    ): LoadResult<Note> {
        val safeTitle = title.ifBlank { "Untitled" }
        val existing = local.getNoteById(id)
        val now = clock.millis()
        val existingMeta = existing?.shareMeta

        if (existingMeta == null) {
            val localOnly = Note(
                id = id,
                title = safeTitle,
                content = content,
                timestamp = now,
                isFavorite = existing?.isFavorite ?: false,
                aiSummary = existing?.aiSummary,
                reminderAt = existing?.reminderAt,
                reminderStatus = existing?.reminderStatus ?: ReminderStatus.NONE,
                shareMeta = null
            )
            local.saveNoteWithShareMeta(localOnly, null)
            return LoadResult.Success(localOnly)
        }

        val pendingMeta = existingMeta.copy(syncStatus = SyncStatus.PENDING)
        val pendingNote = Note(
            id = id,
            title = safeTitle,
            content = content,
            timestamp = now,
            isFavorite = existing.isFavorite,
            aiSummary = existing.aiSummary,
            reminderAt = existing.reminderAt,
            reminderStatus = existing.reminderStatus,
            shareMeta = pendingMeta
        )
        local.saveNoteWithShareMeta(pendingNote, pendingMeta)

        return try {
            val exportedDto = remote.create(
                CreateNoteDto(
                    id = pendingNote.id,
                    title = pendingNote.title,
                    content = pendingNote.content,
                    expiresInDays = 7
                )
            )
            val sevenDaysMillis = 7L * 24L * 60L * 60L * 1000L
            val syncedMeta = pendingMeta.copy(
                expiresAt = exportedDto.expiresAt ?: (now + sevenDaysMillis),
                lastSyncedAt = now,
                syncStatus = SyncStatus.SYNCED
            )
            val syncedNote = pendingNote.copy(shareMeta = syncedMeta)
            local.saveNoteWithShareMeta(syncedNote, syncedMeta)
            settings.saveLastSyncTimestamp(now)
            LoadResult.Success(syncedNote)
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            LoadResult.Success(pendingNote)
        }
    }

    override suspend fun toggleFavorite(id: String): LoadResult<Note> {
        val current = local.getNoteById(id) ?: when (val loaded = getNoteById(id)) {
            is LoadResult.Success -> loaded.value
            is LoadResult.Failure -> return loaded
        }
        val toggled = current.copy(isFavorite = !current.isFavorite)
        local.saveNoteWithShareMeta(toggled, toggled.shareMeta)
        return LoadResult.Success(toggled)
    }

    override suspend fun exportNoteToServer(id: String): LoadResult<Note> {
        val note = local.getNoteById(id) ?: when (val loaded = getNoteById(id)) {
            is LoadResult.Success -> loaded.value
            is LoadResult.Failure -> return loaded
        }

        val now = clock.millis()
        val sevenDaysMillis = 7L * 24L * 60L * 60L * 1000L
        val deepLink = "brainpad://note/${note.id}"

        return try {
            val exportedDto = remote.create(
                CreateNoteDto(
                    id = note.id,
                    title = note.title.ifBlank { "Untitled" },
                    content = note.content,
                    expiresInDays = 7
                )
            )
            val syncedMeta = SharedNoteMeta(
                noteOwnerId = note.id,
                deepLinkUrl = deepLink,
                expiresAt = exportedDto.expiresAt ?: (now + sevenDaysMillis),
                lastSyncedAt = now,
                syncStatus = SyncStatus.SYNCED
            )
            val updatedNote = note.copy(shareMeta = syncedMeta)
            local.saveNoteWithShareMeta(updatedNote, syncedMeta)
            settings.saveLastSyncTimestamp(now)
            LoadResult.Success(updatedNote)
        } catch (error: Exception) {
            val failure = mapExceptionToFailure(error)
            val pendingMeta = SharedNoteMeta(
                noteOwnerId = note.id,
                deepLinkUrl = deepLink,
                expiresAt = now + sevenDaysMillis,
                lastSyncedAt = now,
                syncStatus = SyncStatus.PENDING
            )
            local.saveNoteWithShareMeta(note.copy(shareMeta = pendingMeta), pendingMeta)
            failure
        }
    }

    override suspend fun updateThemeMode(mode: AppThemeMode) {
        settings.saveThemeMode(mode)
    }

    override suspend fun updateColorPalette(palette: AppColorPalette) {
        settings.saveColorPalette(palette)
    }

    override suspend fun updateSortOrder(isAscending: Boolean) {
        settings.saveSortOrder(isAscending)
    }

    override fun refreshAuthToken() {
        tokenProvider.update("brainpad-refreshed-token-${clock.millis()}")
    }

    override fun setNetworkAvailable(available: Boolean) {
        localServer.isNetworkAvailable = available
    }

    private suspend fun mapExceptionToFailure(error: Exception): LoadResult.Failure {
        currentCoroutineContext().ensureActive()
        val failure = when (error) {
            is CancellationException -> throw error
            is ApiFailure -> error.error
            is IOException -> NetworkError.Unavailable
            is SerializationException,
            is ContentConvertException,
            is NoTransformationFoundException,
            is InvalidPayloadException -> NetworkError.InvalidData
            else -> throw error
        }
        return LoadResult.Failure(failure)
    }

    companion object {
        const val DEFAULT_CACHE_TTL_MILLIS = 60_000L
        private val localServer by lazy { LocalMockServer() }

        fun createDefault(context: Context? = null): NetworkNoteRepository {
            val tokens = MemoryTokenProvider("brainpad-secret-token")
            val client = createHttpClient(
                baseUrl = Url(localServer.baseUrl),
                tokens = tokens,
                enableLogging = true
            )
            val api = NoteApiService(client)
            val remote = RemoteNoteDataSource(api)

            val localSource: NoteLocalDataSource
            val settingsStorage: SettingsStorage

            if (context != null) {
                val db = BrainPadDatabase.getInstance(context)
                localSource = RoomNoteLocalDataSource(db.noteDao())
                settingsStorage = PreferencesSettingsStorage(context.applicationContext.brainPadDataStore)
            } else {
                localSource = InMemoryNoteLocalDataSource(seedInitialLocalNotes(System.currentTimeMillis()))
                settingsStorage = InMemorySettingsStorage()
            }

            return NetworkNoteRepository(
                remote = remote,
                tokenProvider = tokens,
                local = localSource,
                settings = settingsStorage,
                useLocalStorageForNotes = true
            )
        }

        fun seedInitialLocalNotes(nowMillis: Long): List<Note> {
            val sevenDaysMillis = 7L * 24L * 60L * 60L * 1000L
            val sharedNoteId = "775e9a55-5566-4e2f-9a44-556677889900"
            return listOf(
                Note(
                    id = "949a5444-46bc-4464-894e-289b57dff8da",
                    title = "Note 1: Room & DataStore",
                    content = "Lecture 9: Local SQLite storage via Room as Single Source of Truth (SSOT) and Preferences DataStore.",
                    timestamp = 1710500000000L,
                    isFavorite = true,
                    aiSummary = "Room Entities, DAO with Flow, @Relation, @Transaction and Migration(1, 2)."
                ),
                Note(
                    id = "672f8d2b-3651-4e7a-b8c2-34dfb9aad232",
                    title = "Note 2: Coroutines & Flow",
                    content = "Lecture 7: debounce, distinctUntilChanged, combine, flatMapLatest and structured concurrency.",
                    timestamp = 1710450000000L,
                    isFavorite = false
                ),
                Note(
                    id = "331a9c11-1122-4a8b-9c00-112233445566",
                    title = "Note 3: Navigation 3",
                    content = "Lecture 6: Adaptive List-Detail layout, NavKey, NavDisplay and SceneStrategy.",
                    timestamp = 1710400000000L,
                    isFavorite = true
                ),
                Note(
                    id = "442b8d22-2233-4b9c-8d11-223344556677",
                    title = "Note 4: State-driven UI",
                    content = "Lecture 5: Unidirectional Data Flow (UDF), UiState, ViewModel and SavedStateHandle.",
                    timestamp = 1710350000000L,
                    isFavorite = false
                ),
                Note(
                    id = "553c7e33-3344-4c0d-7e22-334455667788",
                    title = "Note 5: Jetpack Compose",
                    content = "Lecture 4: Material 3 design system, Recomposition, WindowInsets and Accessibility.",
                    timestamp = 1710300000000L,
                    isFavorite = false
                ),
                Note(
                    id = "664d8f44-4455-4d1e-8f33-445566778899",
                    title = "Note 6: Intents & Deep Links",
                    content = "Lecture 3: Activity lifecycle, Bundle, savedInstanceState, implicit and explicit Intents.",
                    timestamp = 1710250000000L,
                    isFavorite = true
                ),
                Note(
                    id = sharedNoteId,
                    title = "Note 7: Cloud Shared Note (Page 2)",
                    content = "BrainPad TZ: Exported to server via link for 7 days in compliance with FZ-152.",
                    timestamp = 1710200000000L,
                    isFavorite = true,
                    shareMeta = SharedNoteMeta(
                        noteOwnerId = sharedNoteId,
                        deepLinkUrl = "brainpad://note/$sharedNoteId",
                        expiresAt = nowMillis + sevenDaysMillis,
                        lastSyncedAt = nowMillis,
                        syncStatus = SyncStatus.SYNCED
                    )
                ),
                Note(
                    id = "886f0b66-6677-4f3a-0b55-667788990011",
                    title = "Note 8: AI Text Structuring (Page 2)",
                    content = "BrainPad TZ: Selecting a fragment of text and structuring it automatically with AI.",
                    timestamp = 1710150000000L,
                    isFavorite = false,
                    aiSummary = "Automatic structuring of selected text into bullet points."
                ),
                Note(
                    id = "997a1c77-7788-4a4b-1c66-778899001122",
                    title = "Note 9: Network Security & TLS (Page 2)",
                    content = "Lecture 8: HTTPS certificate verification, TrustManager, and Network Security Configuration.",
                    timestamp = 1710100000000L,
                    isFavorite = false
                ),
                Note(
                    id = "008b2d88-8899-4b5c-2d77-889900112233",
                    title = "Note 10: MockWebServer Testing (Page 2)",
                    content = "Lecture 8: Testing HTTP methods, headers, DTO mappers, timeouts, and retry backoff.",
                    timestamp = 1710050000000L,
                    isFavorite = true
                )
            )
        }
    }
}