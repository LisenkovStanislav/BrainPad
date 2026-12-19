package com.brainpad.app.data.network

import com.brainpad.core.model.NetworkError
import com.brainpad.core.model.SearchParams
import io.ktor.client.call.body
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.time.Clock
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

suspend fun decodeError(response: HttpResponse): ApiErrorDto? = try {
    apiJson.decodeFromString<ApiErrorDto>(response.bodyAsText())
} catch (error: CancellationException) {
    throw error
} catch (error: SerializationException) {
    null
} catch (error: IOException) {
    currentCoroutineContext().ensureActive()
    null
}

fun parseRetryAfter(value: String?, clock: Clock): Duration? {
    if (value == null) return null
    value.toLongOrNull()?.takeIf { it >= 0 }?.let { return it.seconds }
    return try {
        val date = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)
        (date.toInstant().toEpochMilli() - clock.millis())
            .coerceAtLeast(0L).milliseconds
    } catch (error: DateTimeParseException) {
        null
    }
}

suspend fun httpFailure(response: HttpResponse, clock: Clock): ApiFailure {
    val body = decodeError(response)
    val error = when (response.status.value) {
        401 -> NetworkError.Unauthorized
        404 -> NetworkError.NotFound
        409 -> NetworkError.Conflict(body?.code == "VERSION_CONFLICT")
        429 -> NetworkError.RateLimited(
            parseRetryAfter(response.headers[HttpHeaders.RetryAfter], clock)
        )
        else -> NetworkError.Unavailable
    }
    return ApiFailure(response.status.value, error)
}

@Singleton
class RemoteNoteDataSource @Inject constructor(
    private val api: NoteApiService,
    private val clock: Clock
) {
    suspend fun search(params: SearchParams, cursor: String?): NotePageDto {
        val sortParam = if (params.isAscending) "oldest" else "newest"
        val response = api.search(
            query = params.query,
            sort = sortParam,
            cursor = cursor
        )
        if (!response.status.isSuccess()) {
            throw httpFailure(response, clock)
        }
        return response.body<NotePageDto>()
    }

    suspend fun searchWithRetry(
        params: SearchParams,
        cursor: String?
    ): NotePageDto {
        var retries = 0
        while (true) {
            try {
                return search(params, cursor)
            } catch (failure: ApiFailure) {
                if (failure.statusCode !in setOf(502, 503, 504) || retries >= 2) {
                    throw failure
                }
                val backoff = 250L shl retries++
                delay((backoff + Random.nextLong(100)).milliseconds)
            }
        }
    }

    suspend fun getById(id: String): NoteDto {
        val response = api.getById(id)
        if (!response.status.isSuccess()) {
            throw httpFailure(response, clock)
        }
        return response.body<NoteDto>()
    }

    suspend fun create(body: CreateNoteDto): NoteDto {
        val response = api.create(body)
        if (!response.status.isSuccess()) {
            throw httpFailure(response, clock)
        }
        return response.body<NoteDto>()
    }

    suspend fun update(id: String, body: UpdateNoteDto): NoteDto {
        val response = api.update(id, body)
        if (!response.status.isSuccess()) {
            throw httpFailure(response, clock)
        }
        return response.body<NoteDto>()
    }
}