package com.brainpad.app.data.network

import kotlin.time.Duration

sealed interface NetworkError {
    data object Unauthorized : NetworkError
    data object NotFound : NetworkError
    data class Conflict(val reloadAllowed: Boolean) : NetworkError
    data class RateLimited(val retryAfter: Duration?) : NetworkError
    data object Unavailable : NetworkError
    data object InvalidData : NetworkError
}

sealed interface LoadResult<out T> {
    data class Success<T>(val value: T) : LoadResult<T>
    data class Failure(val error: NetworkError) : LoadResult<Nothing>
}

class ApiFailure(
    val statusCode: Int,
    val error: NetworkError
) : Exception()

fun NetworkError.userMessage(): String = when (this) {
    NetworkError.Unauthorized -> "Сессия истекла (401). Обновите авторизацию"
    NetworkError.NotFound -> "Запрашиваемая заметка не найдена (404)"
    is NetworkError.Conflict -> if (reloadAllowed) {
        "Конфликт версий данных (409). Перечитайте список"
    } else {
        "Конфликт изменения данных на сервере (409)"
    }
    is NetworkError.RateLimited -> "Слишком много запросов (429). Подождите перед повтором"
    NetworkError.Unavailable -> "Сервер временно недоступен или превышен тайм-аут. Попробуйте ещё раз"
    NetworkError.InvalidData -> "Не удалось прочитать данные ответа сервера (Invalid JSON / DTO)"
}