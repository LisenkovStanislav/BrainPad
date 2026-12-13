package com.brainpad.app.data.network

import kotlinx.serialization.encodeToString
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class LocalMockServer {
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var isRunning = false
    @Volatile
    var isNetworkAvailable: Boolean = true

    private val notes = CopyOnWriteArrayList(
        listOf(
            NoteDto(
                id = "949a5444-46bc-4464-894e-289b57dff8da",
                title = "Note 1: Android & HTTP",
                content = "Lecture 8: Ktor Client, kotlinx.serialization, DTO & Mappers, HTTP statuses and pagination.",
                timestamp = 1710500000000L,
                isFavorite = true
            ),
            NoteDto(
                id = "672f8d2b-3651-4e7a-b8c2-34dfb9aad232",
                title = "Note 2: Coroutines & Flow",
                content = "Lecture 7: debounce, distinctUntilChanged, combine, flatMapLatest and structured concurrency.",
                timestamp = 1710450000000L,
                isFavorite = false
            ),
            NoteDto(
                id = "331a9c11-1122-4a8b-9c00-112233445566",
                title = "Note 3: Navigation 3",
                content = "Lecture 6: Adaptive List-Detail layout, NavKey, NavDisplay and SceneStrategy.",
                timestamp = 1710400000000L,
                isFavorite = true
            ),
            NoteDto(
                id = "442b8d22-2233-4b9c-8d11-223344556677",
                title = "Note 4: State-driven UI",
                content = "Lecture 5: Unidirectional Data Flow (UDF), UiState, ViewModel and SavedStateHandle.",
                timestamp = 1710350000000L,
                isFavorite = false
            ),
            NoteDto(
                id = "553c7e33-3344-4c0d-7e22-334455667788",
                title = "Note 5: Jetpack Compose",
                content = "Lecture 4: Material 3 design system, Recomposition, WindowInsets and Accessibility.",
                timestamp = 1710300000000L,
                isFavorite = false
            ),
            NoteDto(
                id = "664d8f44-4455-4d1e-8f33-445566778899",
                title = "Note 6: Intents & Deep Links",
                content = "Lecture 3: Activity lifecycle, Bundle, savedInstanceState, implicit and explicit Intents.",
                timestamp = 1710250000000L,
                isFavorite = true
            ),
            NoteDto(
                id = "775e9a55-5566-4e2f-9a44-556677889900",
                title = "Note 7: Cloud Shared Note (Page 2)",
                content = "BrainPad TZ: Exported to server via link for 7 days in compliance with FZ-152.",
                timestamp = 1710200000000L,
                isFavorite = true
            ),
            NoteDto(
                id = "886f0b66-6677-4f3a-0b55-667788990011",
                title = "Note 8: AI Text Structuring (Page 2)",
                content = "BrainPad TZ: Selecting a fragment of text and structuring it automatically with AI.",
                timestamp = 1710150000000L,
                isFavorite = false
            ),
            NoteDto(
                id = "997a1c77-7788-4a4b-1c66-778899001122",
                title = "Note 9: Network Security & TLS (Page 2)",
                content = "Lecture 8: HTTPS certificate verification, TrustManager, and Network Security Configuration.",
                timestamp = 1710100000000L,
                isFavorite = false
            ),
            NoteDto(
                id = "008b2d88-8899-4b5c-2d77-889900112233",
                title = "Note 10: MockWebServer Testing (Page 2)",
                content = "Lecture 8: Testing HTTP methods, headers, DTO mappers, timeouts, and retry backoff.",
                timestamp = 1710050000000L,
                isFavorite = true
            ),
            NoteDto(
                id = "cloud-777",
                title = "Shared Note from Server (#cloud-777)",
                content = "Эта заметка не хранилась локально на телефоне! Она была загружена по сети с сервера через Ktor Client (GET /api/notes/cloud-777) при переходе по ссылке Deep Link.",
                timestamp = 1710600000000L,
                isFavorite = false
            )
        )
    )

    private val sharedCloudNotes = ConcurrentHashMap<String, NoteDto>().apply {
        val sevenDaysMillis = 7L * 24L * 60L * 60L * 1000L
        val now = System.currentTimeMillis()
        put(
            "cloud-777",
            NoteDto(
                id = "cloud-777",
                title = "Shared Note via Deep Link",
                content = "This note was downloaded from the cloud server via brainpad://note/cloud-777. It is not saved locally until you explicitly save it.",
                timestamp = now,
                isFavorite = false,
                expiresAt = now + sevenDaysMillis
            )
        )
    }

    val baseUrl: String
        get() {
            ensureStarted()
            val port = serverSocket?.localPort ?: 8080
            return "http://127.0.0.1:$port/api/"
        }

    @Synchronized
    fun ensureStarted() {
        if (isRunning && serverSocket != null && !serverSocket!!.isClosed) return
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        serverSocket = socket
        isRunning = true
        thread(isDaemon = true, name = "BrainPad-LocalMockServer") {
            while (isRunning && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    thread(isDaemon = true) { handleClient(client) }
                } catch (_: Exception) {
                    break
                }
            }
        }
    }

    private fun readAsciiLine(input: InputStream): String? {
        val buffer = java.io.ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (buffer.size() == 0) null else buffer.toString(Charsets.UTF_8.name())
            }
            if (b == '\n'.code) {
                break
            }
            if (b != '\r'.code) {
                buffer.write(b)
            }
        }
        return buffer.toString(Charsets.UTF_8.name())
    }

    private fun handleClient(client: Socket) {
        client.use { socket ->
            val input = socket.getInputStream()
            val requestLine = readAsciiLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0]
            val fullPath = parts[1]

            var contentLength = 0
            var authHeader: String? = null
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                } else if (line.startsWith("Authorization:", ignoreCase = true)) {
                    authHeader = line.substringAfter(":").trim()
                }
            }

            val bodyBytes = ByteArray(contentLength)
            var readTotal = 0
            while (readTotal < contentLength) {
                val r = input.read(bodyBytes, readTotal, contentLength - readTotal)
                if (r == -1) break
                readTotal += r
            }
            val requestBody = String(bodyBytes, 0, readTotal, Charsets.UTF_8)

            val path = fullPath.substringBefore("?")
            val queryString = fullPath.substringAfter("?", "")
            val queryParams = parseQuery(queryString)
            val q = queryParams["q"].orEmpty().trim()
            val sort = queryParams["sort"].orEmpty()
            val cursor = queryParams["cursor"]

            if (!isNetworkAvailable) {
                return
            }

            if (authHeader.isNullOrBlank()) {
                writeResponse(socket, 401, "Unauthorized", """{"code":"UNAUTHORIZED"}""")
                return
            }

            if (method == "GET" && path == "/api/notes") {
                val filtered = if (q.isBlank()) {
                    notes.toList()
                } else {
                    notes.filter {
                        it.title.contains(q, ignoreCase = true) ||
                                it.content.contains(q, ignoreCase = true)
                    }
                }
                val sorted = if (sort == "oldest") {
                    filtered.sortedBy { it.timestamp }
                } else {
                    filtered.sortedByDescending { it.timestamp }
                }

                val pageSize = 6
                val pageDto = if (cursor == null) {
                    val firstItems = sorted.take(pageSize)
                    val next = if (sorted.size > pageSize) "page-2" else null
                    NotePageDto(items = firstItems, nextCursor = next)
                } else if (cursor == "page-2") {
                    val nextItems = sorted.drop(pageSize)
                    NotePageDto(items = nextItems, nextCursor = null)
                } else {
                    NotePageDto(items = emptyList(), nextCursor = null)
                }

                writeResponse(socket, 200, "OK", apiJson.encodeToString(pageDto))
            } else if (method == "GET" && path.startsWith("/api/notes/")) {
                val id = path.removePrefix("/api/notes/")
                val note = sharedCloudNotes[id] ?: notes.find { it.id == id }
                if (note != null) {
                    val now = System.currentTimeMillis()
                    if (note.expiresAt != null && now > note.expiresAt) {
                        writeResponse(socket, 404, "Not Found", """{"code":"LINK_EXPIRED"}""")
                    } else {
                        writeResponse(socket, 200, "OK", apiJson.encodeToString(note))
                    }
                } else {
                    writeResponse(socket, 404, "Not Found", """{"code":"NOT_FOUND"}""")
                }
            } else if (method == "POST" && path == "/api/notes") {
                val createDto = runCatching { apiJson.decodeFromString<CreateNoteDto>(requestBody) }.getOrNull()
                if (createDto == null || createDto.title.isBlank()) {
                    writeResponse(socket, 400, "Bad Request", """{"code":"INVALID_DATA"}""")
                } else {
                    val sevenDaysMillis = createDto.expiresInDays * 24L * 60L * 60L * 1000L
                    val now = System.currentTimeMillis()
                    val exported = NoteDto(
                        id = createDto.id,
                        title = createDto.title,
                        content = createDto.content,
                        timestamp = now,
                        isFavorite = false,
                        expiresAt = now + sevenDaysMillis
                    )
                    sharedCloudNotes[exported.id] = exported
                    writeResponse(socket, 201, "Created", apiJson.encodeToString(exported))
                }
            } else if (method == "PUT" && path.startsWith("/api/notes/")) {
                val id = path.removePrefix("/api/notes/")
                val updateDto = runCatching { apiJson.decodeFromString<UpdateNoteDto>(requestBody) }.getOrNull()
                if (updateDto == null) {
                    writeResponse(socket, 400, "Bad Request", """{"code":"INVALID_DATA"}""")
                } else {
                    val index = notes.indexOfFirst { it.id == id }
                    val updated = NoteDto(
                        id = id,
                        title = updateDto.title,
                        content = updateDto.content,
                        timestamp = System.currentTimeMillis(),
                        isFavorite = updateDto.isFavorite
                    )
                    if (index != -1) {
                        notes[index] = updated
                    } else {
                        notes.add(0, updated)
                    }
                    writeResponse(socket, 200, "OK", apiJson.encodeToString(updated))
                }
            } else {
                writeResponse(socket, 404, "Not Found", """{"code":"NOT_FOUND"}""")
            }
        }
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split("&").mapNotNull { pair ->
            val idx = pair.indexOf("=")
            if (idx == -1) null
            else {
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                k to v
            }
        }.toMap()
    }

    private fun writeResponse(
        socket: Socket,
        code: Int,
        reason: String,
        body: String,
        extraHeaders: List<String> = emptyList()
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            extraHeaders.forEach { append("$it\r\n") }
            append("Connection: close\r\n")
            append("\r\n")
        }
        val out = socket.getOutputStream()
        out.write(headers.toByteArray(Charsets.UTF_8))
        if (bytes.isNotEmpty()) {
            out.write(bytes)
        }
        out.flush()
    }
}