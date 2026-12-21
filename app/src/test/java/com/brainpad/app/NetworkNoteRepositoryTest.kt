package com.brainpad.app

import com.brainpad.app.data.NetworkNoteRepository
import com.brainpad.app.data.local.InMemoryNoteLocalDataSource
import com.brainpad.app.data.local.InMemorySettingsStorage
import com.brainpad.app.data.network.LocalMockServer
import com.brainpad.app.data.network.MemoryTokenProvider
import com.brainpad.app.data.network.NoteApiService
import com.brainpad.app.data.network.RemoteNoteDataSource
import com.brainpad.app.data.network.createHttpClient
import com.brainpad.core.model.LoadResult
import com.brainpad.core.model.NetworkError
import com.brainpad.core.model.Note
import com.brainpad.core.model.SearchParams
import com.brainpad.core.model.SharedNoteMeta
import com.brainpad.core.model.StoredSettings
import com.brainpad.core.model.SyncStatus
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.Url
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkNoteRepositoryTest {

    private lateinit var server: MockWebServer
    private lateinit var client: HttpClient
    private lateinit var repository: NetworkNoteRepository
    private val extraClients = mutableListOf<HttpClient>()
    private val clock: Clock = Clock.systemUTC()
    private val defaultParams = SearchParams(query = "Android", isAscending = false)

    private val firstPageJson = """
        {
            "items": [
                {
                    "id": "note-1",
                    "note_title": "Android Network",
                    "content": "Ktor and MockWebServer",
                    "timestamp": 1710000000000,
                    "is_favorite": true
                }
            ],
            "next_cursor": "page-2"
        }
    """.trimIndent()

    private val secondPageJson = """
        {
            "items": [
                {
                    "id": "note-2",
                    "note_title": "Pagination Page 2",
                    "content": "Next cursor loaded",
                    "timestamp": 1710000050000,
                    "is_favorite": false
                }
            ],
            "next_cursor": null
        }
    """.trimIndent()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val tokens = MemoryTokenProvider("test-token")
        client = createHttpClient(
            baseUrl = Url(server.url("/api/").toString()),
            tokens = tokens,
            enableLogging = false
        )
        repository = repositoryFor(client, tokens)
    }

    @After
    fun tearDown() {
        extraClients.forEach { it.close() }
        extraClients.clear()
        client.close()
        server.close()
    }

    private fun repositoryFor(
        httpClient: HttpClient,
        tokens: MemoryTokenProvider = MemoryTokenProvider("test-token"),
        local: InMemoryNoteLocalDataSource = InMemoryNoteLocalDataSource(),
        settings: InMemorySettingsStorage = InMemorySettingsStorage(),
        testClock: Clock = clock
    ): NetworkNoteRepository {
        val api = NoteApiService(httpClient)
        val remote = RemoteNoteDataSource(api, testClock)
        return NetworkNoteRepository(
            remote = remote,
            tokenProvider = tokens,
            local = local,
            settings = settings,
            clock = testClock,
            localServer = LocalMockServer()
        )
    }

    private fun jsonResponse(
        body: String,
        code: Int = 200,
        extraHeaderName: String? = null,
        extraHeaderValue: String? = null
    ): MockResponse {
        val headers = if (extraHeaderName != null && extraHeaderValue != null) {
            headersOf("Content-Type", "application/json", extraHeaderName, extraHeaderValue)
        } else {
            headersOf("Content-Type", "application/json")
        }
        return MockResponse.Builder()
            .code(code)
            .headers(headers)
            .body(body)
            .build()
    }

    @Test
    fun mapsPageAndChecksRequest() = runTest {
        server.enqueue(jsonResponse(firstPageJson))

        val result = repository.search(defaultParams) as LoadResult.Success
        assertEquals("Android Network", result.value.items.single().title)
        assertEquals("page-2", result.value.nextCursor)

        val request = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
        assertEquals("GET", request.method)
        assertEquals("/api/notes", request.url.encodedPath)
        assertEquals("Android", request.url.queryParameter("q"))
        assertEquals("newest", request.url.queryParameter("sort"))
        assertEquals("Bearer test-token", request.headers["Authorization"])
        assertTrue(!request.headers["X-Timestamp"].isNullOrBlank())
    }

    @Test
    fun mapsHttpErrors() = runTest {
        val cases = listOf(
            Triple(401, """{"code":"UNAUTHORIZED"}""", NetworkError.Unauthorized),
            Triple(404, """{"code":"NOT_FOUND"}""", NetworkError.NotFound),
            Triple(409, """{"code":"VERSION_CONFLICT"}""", NetworkError.Conflict(reloadAllowed = true)),
            Triple(500, """{"code":"SERVER_ERROR"}""", NetworkError.Unavailable)
        )
        for ((code, body, expected) in cases) {
            server.enqueue(jsonResponse(body, code))
            assertEquals(LoadResult.Failure(expected), repository.search(defaultParams))
        }

        server.enqueue(
            jsonResponse(
                body = """{"code":"RATE_LIMITED"}""",
                code = 429,
                extraHeaderName = "Retry-After",
                extraHeaderValue = "5"
            )
        )
        assertEquals(
            LoadResult.Failure(NetworkError.RateLimited(5.seconds)),
            repository.search(defaultParams)
        )
    }

    @Test
    fun handlesInvalidJsonAndInvalidPayload() = runTest {
        server.enqueue(jsonResponse("{broken_json"))
        assertEquals(
            LoadResult.Failure(NetworkError.InvalidData),
            repository.search(defaultParams)
        )

        val emptyTitleJson = """{"items":[{"id":"1","note_title":"   ","content":"text"}]}"""
        server.enqueue(jsonResponse(emptyTitleJson))
        assertEquals(
            LoadResult.Failure(NetworkError.InvalidData),
            repository.search(defaultParams)
        )
    }

    @Test
    fun handlesTimeout() = runTest {
        val fastClient = client.config {
            install(HttpTimeout) {
                socketTimeoutMillis = 100
            }
        }.also { extraClients += it }

        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .headers(headersOf("Content-Type", "application/json"))
                .body(firstPageJson)
                .bodyDelay(500, TimeUnit.MILLISECONDS)
                .build()
        )
        val result = repositoryFor(fastClient).search(defaultParams)
        assertEquals(LoadResult.Failure(NetworkError.Unavailable), result)
    }

    @Test
    fun cancelsHttpCall() = runTest {
        val observedRequest = AtomicReference<Job>()
        val observePlugin = createClientPlugin("ObserveRequest") {
            onRequest { request, _ ->
                observedRequest.set(request.executionContext)
            }
        }
        val observedClient = client.config {
            install(observePlugin)
        }.also { extraClients += it }

        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .headers(headersOf("Content-Type", "application/json"))
                .body(firstPageJson)
                .bodyDelay(500, TimeUnit.MILLISECONDS)
                .build()
        )

        var result: LoadResult<*>? = null
        val job = launch(Dispatchers.IO) {
            result = repositoryFor(observedClient).search(defaultParams)
        }
        withContext(Dispatchers.IO) {
            requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        }
        job.cancelAndJoin()

        assertTrue(job.isCancelled)
        assertTrue(observedRequest.get()?.isCancelled == true)
        assertNull(result)
    }

    @Test
    fun retriesSelectedGetOn503() = runTest {
        server.enqueue(MockResponse.Builder().code(503).build())
        server.enqueue(jsonResponse(firstPageJson))

        val result = repository.search(defaultParams)
        assertTrue(result is LoadResult.Success)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun loadsNextPageWithCursor() = runTest {
        server.enqueue(jsonResponse(firstPageJson))
        server.enqueue(jsonResponse(secondPageJson))

        val first = repository.search(defaultParams) as LoadResult.Success
        val second = repository.search(defaultParams, first.value.nextCursor) as LoadResult.Success

        assertEquals("Pagination Page 2", second.value.items.single().title)
        server.takeRequest(1, TimeUnit.SECONDS)
        val secondRequest = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
        assertEquals("page-2", secondRequest.url.queryParameter("cursor"))
    }

    @Test
    fun worksOfflineWithPrepopulatedLocalDatabase() = runTest {
        val localSource = InMemoryNoteLocalDataSource(
            initialNotes = listOf(
                Note(id = "local-1", title = "Room Database", content = "Offline first SSOT", timestamp = 100L),
                Note(id = "local-2", title = "DataStore", content = "Preferences storage", timestamp = 200L)
            )
        )
        val repo = repositoryFor(client, local = localSource)

        val allNotes = repo.observeNotes(SearchParams(query = "", isAscending = false)).first()
        assertEquals(listOf("local-2", "local-1"), allNotes.map { it.id })

        val filtered = repo.observeNotes(SearchParams(query = "Room", isAscending = false)).first()
        assertEquals("local-1", filtered.single().id)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun preservesLocalDataWhenServerReturnsErrorOnRefresh() = runTest {
        val sharedNote = Note(
            id = "shared-1",
            title = "Cached Title",
            content = "Cached Content",
            timestamp = 500L,
            shareMeta = SharedNoteMeta(
                noteOwnerId = "shared-1",
                deepLinkUrl = "brainpad://note/shared-1",
                expiresAt = 999999L,
                lastSyncedAt = 100L,
                syncStatus = SyncStatus.SYNCED
            )
        )
        val localSource = InMemoryNoteLocalDataSource(listOf(sharedNote))
        val repo = repositoryFor(client, local = localSource)

        server.enqueue(jsonResponse("""{"code":"SERVER_ERROR"}""", code = 500))
        val refreshRes = repo.refreshSharedNotes()
        assertEquals(LoadResult.Failure(NetworkError.Unavailable), refreshRes)

        val currentNotes = repo.observeNotes(SearchParams(query = "", isAscending = false)).first()
        assertEquals("Cached Title", currentNotes.single().title)
    }

    @Test
    fun updatesLocalFlowAfterServerSyncOfSharedNote() = runTest {
        val sharedNote = Note(
            id = "shared-1",
            title = "Old Local Title",
            content = "Old Content",
            timestamp = 500L,
            isFavorite = true,
            shareMeta = SharedNoteMeta(
                noteOwnerId = "shared-1",
                deepLinkUrl = "brainpad://note/shared-1",
                expiresAt = 999999L,
                lastSyncedAt = 100L,
                syncStatus = SyncStatus.SYNCED
            )
        )
        val localSource = InMemoryNoteLocalDataSource(listOf(sharedNote))
        val repo = repositoryFor(client, local = localSource)

        val updatedServerNoteJson = """
            {
                "id": "shared-1",
                "note_title": "Updated From Server",
                "content": "Fresh cloud content",
                "timestamp": 1710999999000,
                "is_favorite": false,
                "expires_at": 1711600000000
            }
        """.trimIndent()
        server.enqueue(jsonResponse(updatedServerNoteJson))

        val refreshRes = repo.refreshSharedNotes()
        assertTrue(refreshRes is LoadResult.Success)

        val updated = repo.observeNotes(SearchParams(query = "", isAscending = false)).first().single()
        assertEquals("Updated From Server", updated.title)
        assertTrue(updated.isFavorite)
        assertEquals(SyncStatus.SYNCED, updated.shareMeta?.syncStatus)
    }

    @Test
    fun detectsStaleCacheByTtl() = runTest {
        val baseTime = 1_710_000_000_000L
        val fixedClock = Clock.fixed(Instant.ofEpochMilli(baseTime + 120_000L), ZoneOffset.UTC)
        val settings = InMemorySettingsStorage(
            StoredSettings(lastSyncTimestamp = baseTime)
        )
        val repo = repositoryFor(client, settings = settings, testClock = fixedClock)
        assertTrue(repo.isCacheStale())

        settings.saveLastSyncTimestamp(baseTime + 100_000L)
        assertFalse(repo.isCacheStale())
    }

    @Test
    fun queuesPendingShareOfflineAndSyncsWithoutDuplication() = runTest {
        val note = Note(id = "note-offline", title = "Offline Share", content = "To be shared")
        val localSource = InMemoryNoteLocalDataSource(listOf(note))
        val repo = repositoryFor(client, local = localSource)

        server.enqueue(jsonResponse("""{"code":"SERVER_ERROR"}""", code = 500))
        val exportFailed = repo.exportNoteToServer("note-offline")
        assertTrue(exportFailed is LoadResult.Failure)

        val pendingNote = repo.observeNoteById("note-offline").first()
        assertNotNull(pendingNote?.shareMeta)
        assertEquals(SyncStatus.PENDING, pendingNote?.shareMeta?.syncStatus)

        val createdJson = """
            {
                "id": "note-offline",
                "note_title": "Offline Share",
                "content": "To be shared",
                "timestamp": 1710500000000,
                "expires_at": 1711100000000
            }
        """.trimIndent()
        server.enqueue(jsonResponse(createdJson, code = 201))

        val syncRes = repo.syncPendingSharedNotes()
        assertTrue(syncRes is LoadResult.Success)

        val syncedNote = repo.observeNoteById("note-offline").first()
        assertEquals(SyncStatus.SYNCED, syncedNote?.shareMeta?.syncStatus)
        assertTrue(repo.observeNotes(SearchParams("", false)).first().size == 1)
    }
}