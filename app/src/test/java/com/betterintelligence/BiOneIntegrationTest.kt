package com.betterintelligence

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.betterintelligence.data.*
import com.betterintelligence.engine.*
import com.betterintelligence.ipc.LocalAiAccess
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BiOneIntegrationTest {
    @Test fun reasoningProfilesConfigureThinkingAndBudgetsWithoutBreakingDefaults() {
        val base = GenerationParams(contextSize = 2048, maxTokens = 512, temperature = 0.7f)
        val fast = ReasoningProfile.FAST.applyTo(base)
        assertFalse(fast.enableThinking)
        assertEquals(256, fast.maxTokens)
        assertEquals(0.3f, fast.temperature)
        assertEquals(ReasoningProfile.FAST, fast.reasoningProfile)

        val balanced = ReasoningProfile.BALANCED.applyTo(base)
        assertFalse(balanced.enableThinking)
        assertEquals(512, balanced.maxTokens)
        assertEquals(ReasoningProfile.BALANCED, balanced.reasoningProfile)

        val deep = ReasoningProfile.DEEP.applyTo(base)
        assertTrue(deep.enableThinking)
        assertEquals(1024, deep.maxTokens)
        assertEquals(0.6f, deep.temperature)
        assertEquals(ReasoningProfile.DEEP, deep.reasoningProfile)
    }

    @Test fun biModelMetadataParsesFirstPartyCatalogEntriesWhileExcludingThirdParty() {
        val biJson = JSONObject()
            .put("isBiModel", true)
            .put("developer", "Have an Idea")
            .put("version", "1.0")
            .put("releaseStatus", "EXPERIMENTAL")
            .put("supportedEngines", JSONArray(listOf("llama.cpp (CPU/Vulkan)")))
            .put("benchmarkSummary", "MMLU-Pro +4.2% vs baseline")
            .put("reasoningProfiles", JSONArray(listOf("FAST", "BALANCED", "DEEP")))

        val parsed = ModelLibrary.parseCatalogEntryMetadata(biJson)
        assertNotNull(parsed)
        assertTrue(parsed!!.isBiModel)
        assertEquals("Have an Idea", parsed.developer)
        assertEquals("1.0", parsed.version)
        assertEquals("EXPERIMENTAL", parsed.releaseStatus)
        assertEquals(listOf("FAST", "BALANCED", "DEEP"), parsed.reasoningProfiles)
        assertEquals(listOf("llama.cpp (CPU/Vulkan)"), parsed.supportedEngines)
        assertTrue(parsed.benchmarkSummary.contains("MMLU-Pro"))

        val thirdPartyJson = JSONObject().put("name", "Qwen 3 4B").put("license", "apache-2.0")
        assertNull(ModelLibrary.parseCatalogEntryMetadata(thirdPartyJson))
    }

    @Test fun capabilityDiscoveryReportsTruthfulActiveCapabilities() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val repository = AiCoreRepository(context, db, EngineManager(context), SettingsPreferencesRepository(context))
        // The hardware scan also uses the Robolectric context. Wait for it before
        // teardown so its receiver registration cannot leak into the next test.
        kotlinx.coroutines.withTimeout(10_000) {
            repository.awaitModelInitialization()
            repository.hardwareProfile.first { it != null }
        }

        val caps = LocalAiAccess(context, repository).capabilities()
        assertTrue(caps.getBoolean("supports_polish"))
        assertFalse(caps.getBoolean("supports_vision"))
        assertFalse(caps.getBoolean("supports_audio"))
        assertFalse(caps.getBoolean("supports_image_generation"))
        val capList = caps.getStringArrayList("supported_capabilities") ?: emptyList()
        assertTrue("chat" in capList)
        assertTrue("polish" in capList)
        assertTrue("structured_json" in capList)
        val profiles = caps.getStringArrayList("supported_reasoning_profiles") ?: emptyList()
        assertTrue("FAST" in profiles && "BALANCED" in profiles)
    }

    @Test fun biOneCatalogEntryIsPrimaryModelWithPinnedHuggingFaceRelease() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val models = ModelLibrary.read(context).mapIndexed { index, model -> model.copy(id = index + 1L) }
        val biOne = models.single { it.filename == "BI-One-1.0-Q4_K_S.gguf" }

        assertEquals("BI One 1.0", biOne.name)
        assertEquals("sidhrth/BI-1", biOne.huggingFaceRepo)
        assertEquals("903fbd6450ba0911fe2ad404c6b5c7f4e7338670", biOne.versionTag)
        assertEquals("0ea1b0e3f05d7fa5baa7f0f37333e73213177aece121f68f9d7c266b40b60da2", biOne.sha256Checksum)
        assertTrue(ModelLibrary.isBiModel(biOne))
        assertTrue(ModelLibrary.isPrimaryModel(biOne))
        assertTrue(ModelLibrary.visibleInLibrary(biOne))
        assertTrue(biOne.isBaseModel)
        assertTrue(ModelLibrary.automaticUseAllowed(biOne))
        assertEquals(2969L, ModelLibrary.memoryEstimate(biOne, 2048).totalMb)

        val biOneLitert = models.single { it.filename == "BI-One-1.0-int4.litertlm" }
        assertEquals("BI One 1.0 · LiteRT", biOneLitert.name)
        assertEquals("sidhrth/BI-1", biOneLitert.huggingFaceRepo)
        assertEquals("903fbd6450ba0911fe2ad404c6b5c7f4e7338670", biOneLitert.versionTag)
        assertEquals("a3968e921ea53cf79d99936f0a22daad70d93a08e2bc67db3716019c2515b735", biOneLitert.sha256Checksum)
        assertTrue(ModelLibrary.isBiModel(biOneLitert))
        assertFalse(ModelLibrary.isPrimaryModel(biOneLitert))
        assertTrue(ModelLibrary.visibleInLibrary(biOneLitert))
        assertTrue(ModelLibrary.automaticUseAllowed(biOneLitert))

        val capableProfile = HardwareProfile(
            "Test", "Test", "14", 8192, 6144, 50, false,
            ModelMemoryPlanner.budget(8192, 6144), 512, 8, "arm64-v8a", true,
            20f, 64f, 80, 25f, false, "Normal", 0, false, 50, DeviceTier.PERFORMANCE
        )
        assertEquals("BI-One-1.0-Q4_K_S.gguf", ModelLibrary.recommend(models, capableProfile)?.recommendedFilename)
        assertEquals("BI-One-1.0-Q4_K_S.gguf", AutomaticModelSelector.recommend(models, capableProfile).primary?.filename)

        val lowRamProfile = capableProfile.copy(
            totalRamMb = 4096,
            availableRamMb = 2048,
            safeModelRamLimitMb = 1536,
            tier = DeviceTier.ULTRA_LIGHT
        )
        assertNotEquals("BI-One-1.0-Q4_K_S.gguf", ModelLibrary.recommend(models, lowRamProfile)?.recommendedFilename)
        assertNotEquals("BI-One-1.0-Q4_K_S.gguf", AutomaticModelSelector.recommend(models, lowRamProfile).primary?.filename)
    }
}
