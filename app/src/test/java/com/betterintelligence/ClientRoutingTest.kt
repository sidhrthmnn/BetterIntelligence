package com.betterintelligence

import com.betterintelligence.data.ClientTextRoutes
import com.betterintelligence.ipc.ClientRequestFailure
import com.betterintelligence.ipc.SyncAdmission
import com.betterintelligence.ipc.legacyError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ClientRoutingTest {
    @Test fun onlyRetryBeforeOutputAndNeverRetryDeniedOrCancelledRequests() = runBlocking {
        val calls = mutableListOf<String>()
        suspend fun route(failure: Exception?, emitted: Boolean = false, backup: Boolean = true) =
            ClientTextRoutes.run(false, backup, { !emitted }, {
                calls.add("cloud-$it")
                "remote"
            }, {
                calls.add("local-$it")
                if (failure != null) throw failure
                "local"
            })
        assertEquals("local", route(null))
        assertEquals(listOf("local-false"), calls)
        calls.clear()
        assertEquals("remote", route(ClientRequestFailure("MODEL_REQUIRED", "missing")))
        assertEquals(listOf("local-false", "cloud-true"), calls)
        calls.clear()
        for (failure in listOf(CancellationException(), SecurityException(), IllegalArgumentException(),
            ClientRequestFailure("BUSY", "busy"), ClientRequestFailure("DENIED", "denied"))) {
            assertSame(failure, runCatching { route(failure) }.exceptionOrNull())
        }
        assertTrue(runCatching { route(IllegalStateException(), emitted = true) }.isFailure)
        assertTrue(runCatching { route(IllegalStateException(), backup = false) }.isFailure)
        assertTrue(calls.none { it.startsWith("cloud") })
    }

    @Test fun cloudPrimaryCanUseCloudOrExplicitLocalBackupExactlyOnce() = runBlocking {
        for (cloudBackup in listOf(true, false)) {
            val calls = mutableListOf<Boolean>()
            val output = ClientTextRoutes.run(true, cloudBackup, { true }, {
                calls.add(it)
                if (!it) error("unavailable")
                "cloud"
            }, { check(it); "local" })
            assertEquals(if (cloudBackup) "cloud" else "local", output)
            assertEquals(if (cloudBackup) listOf(false, true) else listOf(false), calls)
        }
    }

    @Test fun synchronousRequestsAreBoundedAndReleaseSlotsOnFailure() {
        val rejected = runCatching { SyncAdmission.run { SyncAdmission.run { SyncAdmission.run { fail() } } } }.exceptionOrNull()
        assertEquals("BUSY", (rejected as ClientRequestFailure).status)
        assertEquals("Error: BI[BUSY] Later", legacyError(rejected.status, "Later"))
        assertTrue(SyncAdmission.run { SyncAdmission.run { true } })
    }
}
