package com.brainpad.app.data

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
import com.brainpad.app.model.Note
import com.brainpad.app.model.NotePage
import com.brainpad.app.model.SearchParams
import io.ktor.client.call.NoTransformationFoundException
import io.ktor.http.Url
import io.ktor.serialization.ContentConvertException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

interface NoteRepository {
    suspend fun search(
        params: SearchParams,
        cursor: String? = null
    ): LoadResult<NotePage>

    suspend fun getNoteById(id: String, forceRemote: Boolean = false): LoadResult<Note>
    fun getNoteByIdSync(id: String): Note?
    suspend fun saveNote(id: String, title: String, content: String): LoadResult<Note>
    suspend fun toggleFavorite(id: String): LoadResult<Note>
    suspend fun exportNoteToServer(id: String): LoadResult<Note>
    fun refreshAuthToken()
    fun setNetworkAvailable(available: Boolean)
}

class NetworkNoteRepository(
    private val remote: RemoteNoteDataSource,
    private val tokenProvider: MemoryTokenProvider = MemoryTokenProvider(),
    private val useLocalStorageForNotes: Boolean = false
) : NoteRepository {

    private val cacheMutex = Mutex()
    private val localNotes = ConcurrentHashMap<String, Note>()

    init {
        if (useLocalStorageForNotes) {
            seedInitialLocalNotes().forEach { note ->
                localNotes[note.id] = note
            }
        }
    }

    override suspend fun search(
        params: SearchParams,
        cursor: String?
    ): LoadResult<NotePage> {
        if (useLocalStorageForNotes) {
            return searchLocally(params, cursor)
        }
        return try {
            val domainPage = remote.searchWithRetry(params, cursor).toDomain()
            cacheMutex.withLock {
                domainPage.items.forEach { note ->
                    localNotes[note.id] = note
                }
            }
            LoadResult.Success(domainPage)
        } catch (error: Exception) {
            mapExceptionToFailure(error)
        }
    }

    private suspend fun searchLocally(
        params: SearchParams,
        cursor: String?
    ): LoadResult<NotePage> = cacheMutex.withLock {
        val q = params.query.trim()
        val allNotes = localNotes.values.toList()
        val filtered = if (q.isBlank()) {
            allNotes
        } else {
            allNotes.filter {
                it.title.contains(q, ignoreCase = true) ||
                        it.content.contains(q, ignoreCase = true)
            }
        }
        val sorted = if (params.isAscending) {
            filtered.sortedBy { it.timestamp }
        } else {
            filtered.sortedByDescending { it.timestamp }
        }

        val pageSize = 6
        val page = when (cursor) {
            null -> {
                val firstItems = sorted.take(pageSize)
                val next = if (sorted.size > pageSize) "page-2" else null
                NotePage(items = firstItems, nextCursor = next)
            }
            "page-2" -> {
                val nextItems = sorted.drop(pageSize)
                NotePage(items = nextItems, nextCursor = null)
            }
            else -> NotePage(items = emptyList(), nextCursor = null)
        }
        LoadResult.Success(page)
    }

    override suspend fun getNoteById(id: String, forceRemote: Boolean): LoadResult<Note> {
        val local = cacheMutex.withLock { localNotes[id] }
        if (!forceRemote && local != null) {
            return LoadResult.Success(local)
        }
        return try {
            val cloudNote = remote.getById(id).toDomain()
            val merged = if (local != null) {
                cloudNote.copy(isFavorite = local.isFavorite)
            } else {
                cloudNote
            }
            LoadResult.Success(merged)
        } catch (error: Exception) {
            mapExceptionToFailure(error)
        }
    }

    override fun getNoteByIdSync(id: String): Note? = localNotes[id]

    override suspend fun saveNote(
        id: String,
        title: String,
        content: String
    ): LoadResult<Note> {
        val safeTitle = title.ifBlank { "Untitled" }
        val localSaved = cacheMutex.withLock {
            val existing = localNotes[id]
            Note(
                id = id,
                title = safeTitle,
                content = content,
                timestamp = System.currentTimeMillis(),
                isFavorite = existing?.isFavorite ?: false
            ).also { localNotes[id] = it }
        }
        return LoadResult.Success(localSaved)
    }

    override suspend fun toggleFavorite(id: String): LoadResult<Note> {
        val current = cacheMutex.withLock { localNotes[id] } ?: when (val loaded = getNoteById(id)) {
            is LoadResult.Success -> loaded.value
            is LoadResult.Failure -> return loaded
        }
        val toggled = current.copy(isFavorite = !current.isFavorite)
        cacheMutex.withLock {
            localNotes[id] = toggled
        }
        return LoadResult.Success(toggled)
    }

    override suspend fun exportNoteToServer(id: String): LoadResult<Note> = try {
        val note = cacheMutex.withLock { localNotes[id] } ?: when (val loaded = getNoteById(id)) {
            is LoadResult.Success -> loaded.value
            is LoadResult.Failure -> return loaded
        }

        val exportedDto = remote.create(
            CreateNoteDto(
                id = note.id,
                title = note.title.ifBlank { "Untitled" },
                content = note.content,
                expiresInDays = 7
            )
        )
        LoadResult.Success(exportedDto.toDomain())
    } catch (error: Exception) {
        mapExceptionToFailure(error)
    }

    override fun refreshAuthToken() {
        tokenProvider.update("brainpad-refreshed-token-${System.currentTimeMillis()}")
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
        private val localServer by lazy { LocalMockServer() }

        fun createDefault(): NetworkNoteRepository {
            val tokens = MemoryTokenProvider("brainpad-secret-token")
            val client = createHttpClient(
                baseUrl = Url(localServer.baseUrl),
                tokens = tokens,
                enableLogging = true
            )
            val api = NoteApiService(client)
            val remote = RemoteNoteDataSource(api)
            return NetworkNoteRepository(
                remote = remote,
                tokenProvider = tokens,
                useLocalStorageForNotes = true
            )
        }

        private fun seedInitialLocalNotes(): List<Note> = listOf(
            Note(
                id = "949a5444-46bc-4464-894e-289b57dff8da",
                title = "Note 1: Android & HTTP",
                content = "Lecture 8: Ktor Client, kotlinx.serialization, DTO & Mappers, HTTP statuses and pagination.",
                timestamp = 1710500000000L,
                isFavorite = true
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
                id = "775e9a55-5566-4e2f-9a44-556677889900",
                title = "Note 7: Cloud Shared Note (Page 2)",
                content = "BrainPad TZ: Exported to server via link for 7 days in compliance with FZ-152.",
                timestamp = 1710200000000L,
                isFavorite = true
            ),
            Note(
                id = "886f0b66-6677-4f3a-0b55-667788990011",
                title = "Note 8: AI Text Structuring (Page 2)",
                content = "BrainPad TZ: Selecting a fragment of text and structuring it automatically with AI.",
                timestamp = 1710150000000L,
                isFavorite = false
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