package com.multiai.core.common.result

sealed interface AppResult<out T> {
    data class Success<T>(val data: T) : AppResult<T>
    data class Error(
        val message: String,
        val httpCode: Int? = null,
        val isLockout: Boolean = httpCode == 401 || httpCode == 403,
        val cause: Throwable? = null,
    ) : AppResult<Nothing>
}
