package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.engine.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelLibraryTest {
    @Test fun mobileComparisonCatalogUsesPinnedIdentitiesAndHybridMemoryGeometry() {
        val models = ModelLibrary.read(ApplicationProvider.getApplicationContext())
        val expected = mapOf("LFM3-1.7B-QAD-Q4_0.gguf" to 44L, "Qwen3.5-2B-Q4_K_M.gguf" to 24L,
            "Qwen3.5-4B-Q4_K_M.gguf" to 64L, "gemma-4-E2B_q4_0-it.gguf" to 140L)
        expected.forEach { (filename, kvMb) ->
            val model = models.single { it.filename == filename }
            assertEquals(kvMb, ModelLibrary.memoryEstimate(model, 2048).kvMb)
            assertTrue(model.downloadUrl!!.contains(model.versionTag!!))
            assertEquals(64, model.sha256Checksum!!.length)
            assertEquals(filename == "Qwen3.5-2B-Q4_K_M.gguf", ModelLibrary.automaticUseAllowed(model))
            assertTrue(model.description.contains("Text", true))
        }
        assertEquals("lfm3", models.single { it.filename == "LFM3-1.7B-QAD-Q4_0.gguf" }.architecture)
        assertTrue(SmartBackendSelector.RUNTIME.startsWith("llama-0.8.0"))
    }
    @Test fun newGgufOptionsArePinnedAndAccountForDifferentKvGeometry() {
        val models = ModelLibrary.read(ApplicationProvider.getApplicationContext())
        val qwen = models.single { it.filename == "Qwen_Qwen3-1.7B-Q4_K_M.gguf" }
        val smol = models.single { it.filename == "SmolLM3-Q4_K_M.gguf" }
        assertEquals("qwen3", qwen.architecture); assertEquals("smollm3", smol.architecture)
        assertEquals(1801L, ModelLibrary.memoryEstimate(qwen, 2048).totalMb)
        assertEquals(2373L, ModelLibrary.memoryEstimate(smol, 2048).totalMb)
        assertTrue(listOf(qwen, smol).all { it.downloadUrl.orEmpty().contains(it.versionTag) && it.sha256Checksum!!.length == 64 })
        assertEquals("Advanced", ModelLibrary.categoryLabel(smol))
    }
    @Test fun float32GpuPolicyIsBoundToVerifiedGemmaPackagesAndReservesSharedRam() {
        val models = com.example.engine.ModelLibrary.read(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val model = models.first { it.filename == "gemma-4-E2B-it.litertlm" }
        assertTrue(com.example.engine.ModelLibrary.liteRtFloat32Gpu(model.sha256Checksum!!))
        assertFalse(com.example.engine.ModelLibrary.liteRtFloat32Gpu("unknown import"))
        val cpu = com.example.engine.ModelLibrary.memoryEstimate(model, 2048)
        val gpu = com.example.engine.ModelLibrary.memoryEstimate(model, 2048, Int.MAX_VALUE)
        assertTrue(gpu.totalMb > cpu.totalMb + cpu.kvMb + 128)
    }
    @Test fun fixedLiteRtExportsDoNotPromiseKvSavingsWhenOnlyTheRequestLimitShrinks() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val fixed = ModelLibrary.inferenceModel(context, "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm")!!
        assertEquals(ModelLibrary.memoryEstimate(fixed, 4096), ModelLibrary.memoryEstimate(fixed, 512))
        assertEquals(ModelLibrary.memoryEstimate(fixed, 4096), ModelLibrary.memoryEstimate(fixed.copy(filename = "renamed.litertlm"), 1024))
        val small = ModelLibrary.inferenceModel(context, "qwen3_0.6b_nothink_q4_block32_ekv1280.litertlm")!!
        assertEquals(ModelLibrary.memoryEstimate(small, 1280), ModelLibrary.memoryEstimate(small, 2048))
        val dynamic = ModelLibrary.read(context).single { it.filename == "gemma-4-E2B-it.litertlm" }
        assertEquals(ModelLibrary.memoryEstimate(dynamic, 1024), ModelLibrary.memoryEstimate(dynamic, 512))
        val advanced = ModelLibrary.read(context).single { it.filename == "gemma-4-E4B-it.litertlm" }
        assertEquals(1024, ModelLibrary.liteRtMinimumContext(advanced.sha256Checksum!!))
        assertEquals(512, ModelLibrary.liteRtMinimumContext("unknown-export"))
        assertTrue(ModelLibrary.memoryEstimate(dynamic, 512).totalMb < ModelLibrary.memoryEstimate(dynamic, 2048).totalMb)
        val different = dynamic.copy(sha256Checksum = "different-content")
        assertTrue(ModelLibrary.memoryEstimate(different).weightsMb >= different.fileSizeMb)
    }
    @Test fun knownLiteRtImportsUseTheirChecksumAndUnsafeExportKeepsCpuAvailable() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val e2 = ModelLibrary.read(context).single { it.filename == "gemma-4-E2B-it.litertlm" }
        assertEquals(e2.sha256Checksum, ModelLibrary.inferenceModel(context, "renamed.litertlm", e2.sha256Checksum!!)!!.sha256Checksum)
        assertEquals(ModelLibrary.memoryEstimate(e2), ModelLibrary.memoryEstimate(e2.copy(filename = "renamed.litertlm", isCustom = true)))
        assertNull(ModelLibrary.inferenceModel(context, e2.filename, "different-content"))
        assertTrue(ModelLibrary.liteRtGpuRestriction("7243c33c9c6192150ab6da7ac13a9efdc24ff1a653eabc93b2757de4b44b012a").contains("CPU inference remains available"))
        assertEquals("", ModelLibrary.liteRtGpuRestriction(e2.sha256Checksum!!))
        val gguf = ModelLibrary.read(context).single { it.filename == "Qwen_Qwen3-4B-Instruct-2507-Q4_K_M.gguf" }
        assertEquals("", ModelLibrary.liteRtGpuRestriction(gguf.sha256Checksum!!))
    }
    private fun profile(ram: Long = 2048, storage: Float = 10f, abi: String = "arm64-v8a") = HardwareProfile(
        "Test", "Test", "14", 4096, ram, 50, false, (ram - 512).coerceAtLeast(0), 2048,
        4, abi, abi == "arm64-v8a", storage, 64f, 80, 25f, false, "Normal", 0, false, 50, DeviceTier.ULTRA_LIGHT)

    @Test fun recommendationUsesAvailableMemoryAndStorage() {
        val models = ModelLibrary.read(ApplicationProvider.getApplicationContext())
        assertEquals(30, models.size)
        assertTrue(models.all { !it.isInstalled && !it.isActive && !it.isChecksumVerified })
        assertEquals("Qwen 3 0.6B Instruct · LiteRT", ModelLibrary.recommend(models, profile())!!.recommendedModelName)
        assertNull(ModelLibrary.recommend(models, profile(storage = 0.3f)))
        assertNull(ModelLibrary.recommend(models, profile(ram = 512)))
        assertNull(ModelLibrary.recommend(models, profile(abi = "armeabi-v7a")))
        assertEquals("BI One 1.0", ModelLibrary.recommend(models, profile(ram = 4096))!!.recommendedModelName)
    }

    @Test fun experimentalModelsAreDiscoverableButNeverAutoRecommended() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val models = ModelLibrary.read(context)
        val experimental = models.filter { ModelLibrary.category(it) == "EXPERIMENTAL" }
        assertEquals(setOf("LFM 2.5 1.2B Instruct · LiteRT (Experimental)", "SmolLM3 3B · LiteRT INT4 (Experimental)", "Qwen 3 1.7B · LiteRT INT4 (Experimental)"), experimental.map { it.name }.toSet())
        assertTrue(experimental.all { it.filename.endsWith(".litertlm") && it.description.contains("NOT benchmarked") })
        assertEquals("Experimental", ModelLibrary.categoryLabel(experimental.first()))
        assertTrue(experimental.all { ModelLibrary.inferenceModel(context, it.filename)?.filename == it.filename })
        assertEquals("BI One 1.0", ModelLibrary.recommend(models, profile(ram = 8192))!!.recommendedModelName)
        assertNull(ModelLibrary.recommend(experimental, profile(ram = 8192)))
    }

    @Test fun qwen17HasFixedAllocationAndAnExplicitRuntimeAllowance() {
        val model = ModelLibrary.read(ApplicationProvider.getApplicationContext()).single {
            it.parameterCount == "1.7B" && it.architecture == "qwen3" && it.filename.endsWith(".litertlm")
        }
        assertEquals("2a72330b504a6596d53a2c00923c57173b10f1b83e6a541213ffec08d1fc5de8", model.sha256Checksum)
        val cpu = ModelLibrary.memoryEstimate(model, 512)
        assertEquals(3100L, cpu.totalMb)
        assertEquals(cpu, ModelLibrary.memoryEstimate(model, 4096))
        assertTrue(cpu.weightsMb < model.ramRequiredMb)
        assertTrue(ModelLibrary.memoryEstimate(model, 512, 10).totalMb > cpu.totalMb)
        assertNotNull(ModelLibrary.incompatibilityReason(model, profile(ram = 3500), 512))
        assertNull(ModelLibrary.incompatibilityReason(model, profile(ram = 4096), 512))
    }

    @Test fun downloadDoesNotRequireEnoughRamToRunTheModel() {
        val model = ModelLibrary.read(ApplicationProvider.getApplicationContext()).single { it.filename == "gemma-4-E2B_q4_0-it.gguf" }
        assertTrue(ModelLibrary.canDownload(model, profile(ram = 512)))
        assertFalse(ModelLibrary.fits(model, profile(ram = 512)))
        assertFalse(ModelLibrary.canDownload(model, profile(storage = 0.1f)))
        assertNull(ModelLibrary.recommend(listOf(model.copy(isCustom = true)), profile(ram = 4096)))
    }

    @Test fun higherCapacityModelsRequireEnoughAvailableMemoryAndStorage() {
        val models = ModelLibrary.read(ApplicationProvider.getApplicationContext())
        val fourB = models.single { it.filename == "Qwen_Qwen3-4B-Instruct-2507-Q4_K_M.gguf" }
        val sevenB = models.single { it.parameterCount == "7B" }
        assertTrue(ModelLibrary.fits(fourB, profile(ram = 4096)))
        assertTrue(ModelLibrary.fits(fourB, profile(ram = 6144)))
        assertTrue(ModelLibrary.fits(sevenB, profile(ram = 6144)))
        assertTrue(ModelLibrary.fits(sevenB, profile(ram = 8192)))
        assertFalse(ModelLibrary.canDownload(sevenB, profile(ram = 8192, storage = 4f)))
        assertEquals("BI One 1.0", ModelLibrary.recommend(models, profile(ram = 6144))!!.recommendedModelName)
        assertEquals("BI One 1.0", ModelLibrary.recommend(models, profile(ram = 8192))!!.recommendedModelName)
        assertEquals(setOf("FAST", "BALANCED", "ADVANCED", "EXPERIMENTAL"), models.mapNotNull(ModelLibrary::category).toSet())
    }

    @Test fun qwen4BOn12GbPhoneUsesCurrentHeadroomContextAndQuantizedFileSize() {
        val model = ModelLibrary.read(ApplicationProvider.getApplicationContext()).single { it.filename == "Qwen_Qwen3-4B-Instruct-2507-Q4_K_M.gguf" }
        val phone = profile(ram = 3800).copy(totalRamMb = 12 * 1024, safeModelRamLimitMb = ModelMemoryPlanner.budget(12 * 1024, 3800))
        assertTrue(ModelLibrary.fits(model, phone))
        assertTrue(ModelLibrary.memoryEstimate(model, 4096).totalMb > ModelLibrary.memoryEstimate(model, 512).totalMb)
        assertNotNull(ModelLibrary.incompatibilityReason(model, phone, 4096))
        val cpu = ModelLibrary.memoryEstimate(model, 2048)
        val gpu = ModelLibrary.memoryEstimate(model, 2048, 16)
        assertTrue(gpu.totalMb > cpu.totalMb) // GPU does not provide additional RAM.
        assertTrue(ModelLibrary.incompatibilityReason(model, phone.copy(isLowMemory = true))!!.contains("low memory"))
    }

    @Test fun calibratedGpuEstimateIsSeparateFromCpuFloor() {
        val model = ModelLibrary.read(ApplicationProvider.getApplicationContext())
            .single { it.filename == "LFM2.5-2.6B_int4.litertlm" }
        val cpu = ModelLibrary.memoryEstimate(model, 512)
        val gpu = ModelLibrary.memoryEstimate(model, 512, Int.MAX_VALUE)
        assertTrue(ModelLibrary.hasCalibratedGpuMemory(model))
        assertTrue(gpu.totalMb >= 2350)
        assertTrue(gpu.totalMb < cpu.totalMb)
        assertEquals(cpu.totalMb, ModelLibrary.memoryEstimate(model, 2048).totalMb)
    }

    @Test fun catalogHasMatchingPinnedDownloadsAndHonestEstimates() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val asset = context.assets.open("model-library.json").bufferedReader().use { it.readText() }
        assertEquals(java.io.File("../models/library.json").readText().trim(), asset.trim())
        val models = ModelLibrary.read(context)
        assertEquals(30, models.map { it.filename }.distinct().size)
        assertEquals(setOf("LIGHTWEIGHT", "BALANCED", "QUALITY"), models.map { it.recommendedTier }.toSet())
        for (model in models) {
            assertTrue(model.sha256Checksum!!.matches(Regex("[a-f0-9]{64}")))
            assertTrue(model.versionTag.matches(Regex("[a-f0-9]{40}")))
            assertTrue(model.downloadUrl!!.contains("/resolve/${model.versionTag}/"))
            assertEquals(when {
                model.name.startsWith("LFM 2.5 1.2B") -> "INT4 block32 (GPU export)"
                model.filename in setOf("LFM2.5-VL-450M_int4_fixB.litertlm", "LFM2.5-2.6B_int4.litertlm") -> "INT4"
                model.filename in setOf("Qwen3.5-2B_int8.litertlm", "Qwen3.5-0.8B_int8.litertlm") -> "INT8"
                model.name.startsWith("SmolLM3 3B") && model.filename.endsWith(".litertlm") -> "INT4 block32 + INT8 embed"
                model.architecture == "qwen3" && model.filename.endsWith(".litertlm") -> "INT4 block32"
                model.architecture == "qwen3_5" && model.filename.endsWith(".litertlm") -> "INT4 block32"
                model.filename.endsWith(".litertlm") -> "Mixed 2/4/8-bit"
                model.architecture == "bert" -> "F16"
                model.filename.contains("Q4_0", true) -> "Q4_0"
                model.filename.contains("Q4_K_S", true) -> "Q4_K_S"
                else -> "Q4_K_M"
            }, model.quantization)
            assertEquals(0f, model.speedScoreTokSec)
            assertTrue(model.description.contains("Memory is an estimate"))
        }
    }

    @Test fun availableLibraryFilesHaveRealGgufMetadata() {
        val models = ModelLibrary.read(ApplicationProvider.getApplicationContext())
        val requiredFixtures = setOf("SmolLM2-360M-Instruct-Q4_K_M.gguf", "gemma-3-1b-it-Q4_K_M.gguf",
            "qwen2.5-0.5b-instruct-q4_k_m.gguf", "smollm2-135m-instruct-q4_k_m.gguf")
        assertTrue(models.map { it.filename }.containsAll(requiredFixtures))
        for (model in models) {
            val file = java.io.File("../models", model.filename)
            if (model.filename in requiredFixtures) assertTrue("Missing ${model.filename}; run git lfs pull", file.isFile)
            if (!file.isFile) continue
            if (model.filename.endsWith(".litertlm")) continue // These packages need the real LiteRT runtime, not a GGUF parser.
            val metadata = GgufParser().parseFromFile(file).getOrThrow()
            assertEquals(model.architecture, metadata.architecture)
            assertTrue(metadata.tensorCount > 0)
            assertTrue(metadata.vocabSize > 1000)
            assertEquals(ModelMemoryPlanner.estimate(metadata, 2048).totalMb, model.ramRequiredMb.toLong())
        }
    }

    @Test fun noDefaultModelIsReportedReady() {
        assertFalse(InferenceEngine().isReady())
    }

    @Test fun gemma4HasBothVerifiedFormatsAndDoesNotCountUnloadedAudioVisionWeights() {
        val models = ModelLibrary.read(ApplicationProvider.getApplicationContext()).filter { it.architecture == "gemma4" }
        assertEquals(setOf("E2B", "E4B"), models.map { it.parameterCount }.toSet())
        for (size in listOf("E2B", "E4B")) {
            val pair = models.filter { it.parameterCount == size }
            assertEquals(if (size == "E2B") 3 else 2, pair.size)
            val lite = pair.single { it.filename.endsWith(".litertlm") }
            assertTrue(ModelLibrary.memoryEstimate(lite).weightsMb < lite.fileSizeMb)
            assertTrue(ModelLibrary.memoryEstimate(lite, 4096).totalMb > ModelLibrary.memoryEstimate(lite, 512).totalMb)
            assertNull(ModelLibrary.incompatibilityReason(lite, profile(ram = 8192).copy(totalRamMb = 12 * 1024)))
            assertTrue(lite.description.contains("apache-2.0"))
        }
    }
}
