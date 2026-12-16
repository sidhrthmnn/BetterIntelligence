package com.betterintelligence

import com.betterintelligence.engine.AdaptiveMemoryPolicy as Policy
import com.betterintelligence.engine.MemoryMode
import com.betterintelligence.engine.MemoryOptions
import com.betterintelligence.engine.ResourceState
import org.junit.Assert.*
import org.junit.Test

class AdaptiveMemoryPolicyTest {
    @Test fun defaultBalancesPhysicalRamAcrossRepresentativeDevices() {
        val devices = listOf(4, 6, 8, 12, 16).map { ResourceState(totalMb = it * 1024L, availableMb = it * 360L) }
        assertEquals(listOf(2048, 4096, 4096, 4096, 4096), devices.map { Policy.contextLimit(4096, it, MemoryOptions()) })
        assertEquals(listOf(64, 128, 128, 128, 128), devices.map { Policy.promptBatch(it, MemoryOptions(), false) })
    }

    @Test fun lowRamAndPressureRemainBoundedEvenWithBoostDisabled() {
        val normal = ResourceState(8192, 3200)
        val low = MemoryOptions(mode = MemoryMode.LOW_RAM)
        assertEquals(1024, Policy.contextLimit(4096, normal, low))
        assertEquals(32, Policy.promptBatch(normal, low, false))
        assertEquals(4096, Policy.contextLimit(4096, normal, low.copy(boost = false)))
        assertEquals(1024, Policy.contextLimit(4096, normal.copy(lowMemory = true), low.copy(boost = false)))
        assertEquals(32, Policy.promptBatch(normal.copy(availableMb = 550), low.copy(boost = false), false))
    }

    @Test fun performanceRespectsThermalAndPowerSignals() {
        val state = ResourceState(16384, 8000)
        val performance = MemoryOptions(mode = MemoryMode.PERFORMANCE)
        assertEquals(128, Policy.promptBatch(state, performance, false))
        assertEquals(64, Policy.promptBatch(state.copy(thermal = 3), performance, false))
        assertEquals(64, Policy.promptBatch(state, performance, true))
        assertEquals(32, Policy.promptBatch(state.copy(lowMemory = true), performance, false))
    }

    @Test fun cacheAllowanceLeavesFreeSpaceAndCountsExistingCacheAsReclaimable() {
        val gb = 1024 * Policy.MIB
        assertEquals(16 * gb, Policy.cacheLimit(128 * gb, 30 * gb, 0, 16))
        assertEquals(4 * gb, Policy.cacheLimit(128 * gb, 30 * gb, 0, 0))
        assertEquals(2 * gb, Policy.cacheLimit(128 * gb, 7 * gb, 3 * gb, 16))
        assertEquals(0, Policy.cacheLimit(32 * gb, 2 * gb, 0, 16))
    }

    @Test fun idleRetentionUsesRequestedOrModeBasedDeadline() {
        assertEquals(300_000L, Policy.idleMillis(MemoryOptions()))
        assertEquals(60_000L, Policy.idleMillis(MemoryOptions(mode = MemoryMode.LOW_RAM)))
        assertEquals(900_000L, Policy.idleMillis(MemoryOptions(idleMinutes = 15)))
        assertNull(Policy.idleMillis(MemoryOptions(idleMinutes = -1)))
    }
}
