package com.betterintelligence

import androidx.test.platform.app.InstrumentationRegistry
import com.betterintelligence.data.AiCoreRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class AdaptiveMemoryDeviceTest {
    @Suppress("DEPRECATION")
    @Test fun pressureUnloadsOnlyIdleResourcesAndClearPreservesInstalledWeights(): Unit = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("adaptiveMemory") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName.endsWith(".validation"))
        val repository = AiCoreRepository.getInstance(context)
        repository.awaitModelInitialization()
        val engine = repository.engine
        val memory = checkNotNull(engine.adaptiveMemory)
        val model = repository.allModels.first().first { it.name == "SmolLM2 360M Instruct" && it.isInstalled }
        val weights = File(checkNotNull(model.localFilePath))
        assertTrue(weights.isFile)
        val weightLength = weights.length()
        val fixture = File(memory.liteRtCache(weights, false), "compiled-cache-test").apply { writeText("compiled artifact fixture") }
        val outside = File(context.cacheDir, "uncached-adaptive-test").apply { writeText("keep this") }
        try {
            repository.switchActiveModel(model)
            assertTrue(engine.isReady())
            memory.onLowMemory()
            withTimeout(30_000) { while (engine.isReady()) delay(50) }
            assertTrue(repository.clearAdaptiveCache())
            assertFalse(fixture.exists())
            assertTrue(outside.isFile)
            assertEquals(weightLength, weights.length())
            repository.switchActiveModel(model)
            assertTrue(engine.isReady())
        } finally {
            fixture.delete()
            outside.delete()
        }
    }
}
