package com.betterintelligence.ipc

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

internal data class ClientWork(val packageName: String, val phase: String)

internal class ClientRequestFailure(val status: String, message: String) : IllegalStateException(message)

/** One model owner across Binder, ContentProvider and task requests. Only the
 * wait for legacy admission is bounded. A timeout must never release a live engine. */
internal class ClientRequests(legacySlots: Int = 3, private val waitMs: Long = 12_000) {
    private val mutex = Mutex()
    private val legacy = Semaphore(legacySlots)
    private val mutableWork = MutableStateFlow<ClientWork?>(null)
    val work = mutableWork.asStateFlow()
    val isInUse get() = mutex.isLocked

    suspend fun <T> legacy(pkg: String, block: suspend () -> T): T {
        if (!legacy.tryAcquire()) throw waitingFailure()
        val owner = Any()
        try {
            if (withTimeoutOrNull(waitMs) { mutex.lock(owner); true } != true) throw waitingFailure()
            return run(pkg, block)
        } finally {
            if (mutex.holdsLock(owner)) mutex.unlock(owner)
            legacy.release()
        }
    }

    suspend fun <T> task(pkg: String, block: suspend () -> T): T = mutex.withLock { run(pkg, block) }

    suspend fun <T> maintenance(block: suspend () -> T): T = mutex.withLock { block() }

    suspend fun <T> tryMaintenance(block: suspend () -> T): T? {
        if (!mutex.tryLock()) return null
        try { return block() } finally { mutex.unlock() }
    }

    fun phase(value: String) {
        mutableWork.value?.let { mutableWork.value = it.copy(phase = value) }
    }

    private suspend fun <T> run(pkg: String, block: suspend () -> T): T {
        mutableWork.value = ClientWork(pkg, "PREPARING_INPUT")
        try { return block() } finally { mutableWork.value = null }
    }

    private fun waitingFailure() = ClientRequestFailure("BUSY", "Another app is still using the model. Try again shortly.")
}
