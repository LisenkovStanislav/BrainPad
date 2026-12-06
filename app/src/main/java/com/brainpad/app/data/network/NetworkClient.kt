package com.brainpad.app.data.network

import android.util.Log
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logger
import io.ktor.client.plugins.logging.Logging
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.client.request.accept
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import java.util.concurrent.atomic.AtomicReference

val apiJson = Json {
    ignoreUnknownKeys = true
    isLenient = false
    coerceInputValues = false
}

fun interface TokenProvider {
    fun token(): String?
}

class MemoryTokenProvider(initialToken: String? = "brainpad-secret-token") : TokenProvider {
    private val current = AtomicReference<String?>(initialToken)

    override fun token(): String? = current.get()

    fun update(token: String?) {
        current.set(token)
    }
}

class ApiAuthConfig {
    lateinit var origin: Url
    lateinit var tokens: TokenProvider
}

val ApiAuth = createClientPlugin("ApiAuth", ::ApiAuthConfig) {
    val origin = pluginConfig.origin
    val tokens = pluginConfig.tokens
    onRequest { request, _ ->
        val url = request.url
        if (url.protocol == origin.protocol &&
            url.host == origin.host &&
            url.port == origin.port
        ) {
            tokens.token()?.takeIf { it.isNotBlank() }?.let {
                request.headers[HttpHeaders.Authorization] = "Bearer $it"
            }
        }
    }
}

val TimestampPlugin = createClientPlugin("TimestampPlugin") {
    onRequest { request, _ ->
        request.headers["X-Timestamp"] = System.currentTimeMillis().toString()
    }
}

fun createHttpClient(
    baseUrl: Url,
    tokens: TokenProvider,
    engine: HttpClientEngineFactory<*> = CIO,
    enableLogging: Boolean = false
): HttpClient = HttpClient(engine) {
    expectSuccess = false
    defaultRequest {
        url(baseUrl.toString())
        contentType(ContentType.Application.Json)
        accept(ContentType.Application.Json)
    }
    install(ContentNegotiation) {
        json(apiJson)
    }
    install(ApiAuth) {
        origin = baseUrl
        this.tokens = tokens
    }
    install(TimestampPlugin)
    install(Logging) {
        level = if (enableLogging) LogLevel.INFO else LogLevel.NONE
        sanitizeHeader { name ->
            name.equals(HttpHeaders.Authorization, ignoreCase = true) ||
                    name.equals(HttpHeaders.Cookie, ignoreCase = true)
        }
        logger = object : Logger {
            override fun log(message: String) {
                Log.d("BrainPad_Network", message)
            }
        }
    }
    install(HttpTimeout) {
        connectTimeoutMillis = 5_000
        socketTimeoutMillis = 10_000
        requestTimeoutMillis = 20_000
    }
}