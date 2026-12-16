package com.betterintelligence.ipc

import java.util.concurrent.Semaphore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** Shared by the provider and Binder. Never queue on a Binder thread for a free slot. */
internal object SyncAdmission {
    private val slots = Semaphore(2)
    fun <T> run(work: () -> T): T {
        if (!slots.tryAcquire()) throw ClientRequestFailure("BUSY", "Busy. Try again shortly.")
        return try { work() } finally { slots.release() }
    }
}

internal fun <T> blockingInference(work: suspend CoroutineScope.() -> T): T =
    SyncAdmission.run { runBlocking(Dispatchers.Default, work) }

internal fun legacyError(code: String, reason: String) = "Error: BI[$code] $reason"
