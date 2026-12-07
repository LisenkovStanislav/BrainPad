package com.brainpad.app

import com.brainpad.app.data.NetworkNoteRepository
import com.brainpad.app.data.network.LoadResult
import com.brainpad.app.data.network.MemoryTokenProvider
import com.brainpad.app.data.network.NetworkError
import com.brainpad.app.data.network.NoteApiService
import com.brainpad.app.data.network.RemoteNoteDataSource
import com.brainpad.app.data.network.createHttpClient
import com.brainpad.app.model.SearchParams
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.Url
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Clock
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
        tokens: MemoryTokenProvider = MemoryTokenProvider("test-token")
    ): NetworkNoteRepository {
        val api = NoteApiService(httpClient)
        val remote = RemoteNoteDataSource(api, clock)
        return NetworkNoteRepository(
            remote = remote,
            tokenProvider = tokens,
            useRemoteSearch = true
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
}