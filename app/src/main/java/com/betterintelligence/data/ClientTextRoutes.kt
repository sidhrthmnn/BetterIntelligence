package com.betterintelligence.data

import com.betterintelligence.ipc.ClientRequestFailure
import com.betterintelligence.tasks.TaskFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A client can authorize at most one retry. Never replay a partial response or a rejected request. */
internal object ClientTextRoutes {
    suspend fun <T> run(
        cloudPrimary: Boolean,
        cloudBackup: Boolean,
        canRetry: () -> Boolean,
        cloud: suspend (backup: Boolean) -> T,
        local: suspend (explicitFallback: Boolean) -> T
    ): T {
        try {
            return if (cloudPrimary) cloud(false) else local(false)
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            val retryable = when (failure) {
                is CancellationException, is SecurityException, is IllegalArgumentException,
                is android.os.RemoteException -> false
                is ClientRequestFailure -> failure.status in setOf("ERROR", "MODEL_REQUIRED", "LOAD_FAILED")
                is TaskFailure -> failure.code in setOf("INFERENCE_FAILED", "MODEL_REQUIRED", "RESOURCE_LIMIT", "BACKEND_UNAVAILABLE", "LOAD_FAILED")
                else -> true
            }
            if (!retryable || !canRetry()) throw failure
            return when {
                cloudBackup -> cloud(true)
                cloudPrimary -> local(true)
                else -> throw failure
            }
        }
    }
}
