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
import com.brainpad.app.data.network.UpdateNoteDto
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
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

interface NoteRepository {
    suspend fun search(
        params: SearchParams,
        cursor: String? = null
    ): LoadResult<NotePage>

    suspend fun getNoteById(id: String): LoadResult<Note>
    fun getNoteByIdSync(id: String): Note?
    suspend fun saveNote(id: String, title: String, content: String): LoadResult<Note>
    suspend fun toggleFavorite(id: String): LoadResult<Note>
    suspend fun exportNoteToServer(id: String): LoadResult<Note>
    fun refreshAuthToken()
    fun setNetworkAvailable(available: Boolean)
}

class NetworkNoteRepository(
    private val remote: RemoteNoteDataSource,
    private val tokenProvider: MemoryTokenProvider = MemoryTokenProvider()
) : NoteRepository {

    private val cacheMutex = Mutex()
    private val localNotes = LinkedHashMap<String, Note>()

    override suspend fun search(
        params: SearchParams,
        cursor: String?
    ): LoadResult<NotePage> = try {
        val pageDto = withTimeoutOrNull(8.seconds) {
            remote.searchWithRetry(params, cursor)
        } ?: return LoadResult.Failure(NetworkError.Unavailable)

        val domainPage = pageDto.toDomain()
        cacheMutex.withLock {
            domainPage.items.forEach { note ->
                localNotes[note.id] = note
            }
        }
        LoadResult.Success(domainPage)
    } catch (error: Exception) {
        mapExceptionToFailure(error)
    }

    override suspend fun getNoteById(id: String): LoadResult<Note> {
        val local = cacheMutex.withLock { localNotes[id] }
        if (local != null) {
            return LoadResult.Success(local)
        }
        return try {
            val dto = withTimeoutOrNull(8.seconds) {
                remote.getById(id)
            } ?: return LoadResult.Failure(NetworkError.Unavailable)

            val note = dto.toDomain()
            cacheMutex.withLock {
                localNotes[note.id] = note
            }
            LoadResult.Success(note)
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
        runCatching {
            remote.update(
                id = id,
                body = UpdateNoteDto(
                    title = localSaved.title,
                    content = localSaved.content,
                    isFavorite = localSaved.isFavorite
                )
            )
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
        runCatching {
            remote.update(
                id = id,
                body = UpdateNoteDto(
                    title = toggled.title,
                    content = toggled.content,
                    isFavorite = toggled.isFavorite
                )
            )
        }
        return LoadResult.Success(toggled)
    }

    override suspend fun exportNoteToServer(id: String): LoadResult<Note> = try {
        val note = cacheMutex.withLock { localNotes[id] }
            ?: return LoadResult.Failure(NetworkError.NotFound)

        val exportedDto = withTimeoutOrNull(8.seconds) {
            remote.create(
                CreateNoteDto(
                    id = note.id,
                    title = note.title.ifBlank { "Untitled" },
                    content = note.content,
                    expiresInDays = 7
                )
            )
        } ?: return LoadResult.Failure(NetworkError.Unavailable)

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
            return NetworkNoteRepository(remote, tokens)
        }
    }
}