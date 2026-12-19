package com.brainpad.app.data.network

import androidx.annotation.StringRes
import com.brainpad.app.R
import com.brainpad.core.model.NetworkError

class ApiFailure(
    val statusCode: Int,
    val error: NetworkError
) : Exception()

@StringRes
fun NetworkError.userMessageRes(): Int = when (this) {
    NetworkError.Unauthorized -> R.string.error_msg_unauthorized
    NetworkError.NotFound -> R.string.error_msg_not_found
    is NetworkError.Conflict -> if (reloadAllowed) {
        R.string.error_msg_conflict_reload
    } else {
        R.string.error_msg_conflict
    }
    is NetworkError.RateLimited -> R.string.error_msg_rate_limited
    NetworkError.Unavailable -> R.string.error_msg_unavailable
    NetworkError.InvalidData -> R.string.error_msg_invalid_data
}