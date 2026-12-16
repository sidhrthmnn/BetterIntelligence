package com.betterintelligence

import androidx.test.core.app.ApplicationProvider
import com.betterintelligence.engine.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelLibraryTest {
    private fun profile(ram: Long = 2048, storage: Float = 10f, abi: String = "arm64-v8a") = HardwareProfile(
        "Test", "Test", "14", 4096, ram, 50, false, (ram - 512).coerceAtLeast(0), 2048,
        4, abi, abi == "arm64-v8a", storage, 64f, 80, 25f, false, "Normal", 0, false, 50, DeviceTier.ULTRA_LIGHT
    )

    @Test fun builtInLibraryContainsOnlyOfficialBiModelsAndMatchesMirror() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val asset = context.assets.open("model-library.json").bufferedReader().use { it.readText() }
        assertEquals(java.io.File("../models/library.json").readText().trim(), asset.trim())
        val models = ModelLibrary.read(context)
        assertEquals(3, models.size)
        assertEquals(
            setOf("BI-One-1.0-Q4_K_S.gguf", "BI-One-1.0-int4.litertlm", "BI-One-1.1-E2B-int4.litertlm"),
            models.map { it.filename }.toSet()
        )
        assertTrue(models.all { ModelLibrary.isBiModel(it) && ModelLibrary.visibleInLibrary(it) })
        assertTrue(models.all { !it.isInstalled && !it.isActive && !it.isChecksumVerified })
        for (model in models) {
            assertTrue(model.sha256Checksum!!.matches(Regex("[a-f0-9]{64}")))
            assertTrue(model.versionTag.matches(Regex("[a-f0-9]{40}")))
            assertTrue(model.downloadUrl!!.contains("/resolve/${model.versionTag}/"))
        }
        val bi11 = models.single { it.filename == "BI-One-1.1-E2B-int4.litertlm" }
        assertTrue(ModelLibrary.liteRtFloat32Gpu(bi11.sha256Checksum!!))
        assertEquals(1024, ModelLibrary.liteRtMinimumContext(bi11.sha256Checksum!!))
        val honorIdleProfile = profile(ram = 2920, storage = 50f).copy(totalRamMb = 11238, safeModelRamLimitMb = 2408, cpuCores = 8)
        assertTrue(ModelLibrary.fits(bi11, honorIdleProfile, 2048))
    }

    @Test fun calibratedThirdPartyProfilesStayAvailableViaInferenceLookupWithoutPollutingBuiltInCatalog() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val library = ModelLibrary.read(context)
        assertTrue(SmartBackendSelector.RUNTIME.startsWith("llama-0.8.0"))

        val lfm = ModelLibrary.inferenceModel(context, "LFM3-1.7B-QAD-Q4_0.gguf")!!
        val qwen2 = ModelLibrary.inferenceModel(context, "Qwen3.5-2B-Q4_K_M.gguf")!!
        val qwen4 = ModelLibrary.inferenceModel(context, "Qwen3.5-4B-Q4_K_M.gguf")!!
        val gemmaGguf = ModelLibrary.inferenceModel(context, "gemma-4-E2B_q4_0-it.gguf")!!
        val gemmaLite = ModelLibrary.inferenceModel(context, "gemma-4-E2B-it.litertlm")!!

        assertEquals(44L, ModelLibrary.memoryEstimate(lfm, 2048).kvMb)
        assertEquals(24L, ModelLibrary.memoryEstimate(qwen2, 2048).kvMb)
        assertEquals(64L, ModelLibrary.memoryEstimate(qwen4, 2048).kvMb)
        assertEquals(140L, ModelLibrary.memoryEstimate(gemmaGguf, 2048).kvMb)

        assertFalse(ModelLibrary.visibleInLibrary(qwen2))
        assertFalse(ModelLibrary.visibleInLibrary(gemmaLite))
        assertTrue(ModelLibrary.automaticUseAllowed(qwen2))
        assertTrue(ModelLibrary.liteRtFloat32Gpu(gemmaLite.sha256Checksum!!))
        assertFalse(ModelLibrary.liteRtFloat32Gpu("unknown import"))

        val cpu = ModelLibrary.memoryEstimate(gemmaLite, 2048)
        val gpu = ModelLibrary.memoryEstimate(gemmaLite, 2048, Int.MAX_VALUE)
        assertTrue(gpu.totalMb > cpu.totalMb + cpu.kvMb + 128)
        assertTrue(ModelLibrary.incompatibilityReason(library.first(), profile(ram = 512), 2048) != null)
    }

    @Test fun fixedLiteRtExportsDoNotPromiseKvSavingsWhenOnlyTheRequestLimitShrinks() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        ModelLibrary.read(context)
        val fixed = ModelLibrary.inferenceModel(context, "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm")!!
        assertEquals(ModelLibrary.memoryEstimate(fixed, 4096), ModelLibrary.memoryEstimate(fixed, 512))
        assertEquals(ModelLibrary.memoryEstimate(fixed, 4096), ModelLibrary.memoryEstimate(fixed.copy(filename = "renamed.litertlm"), 1024))
        val small = ModelLibrary.inferenceModel(context, "qwen3_0.6b_nothink_q4_block32_ekv1280.litertlm")!!
        assertEquals(ModelLibrary.memoryEstimate(small, 1280), ModelLibrary.memoryEstimate(small, 2048))
        val dynamic = ModelLibrary.inferenceModel(context, "gemma-4-E2B-it.litertlm")!!
        assertEquals(ModelLibrary.memoryEstimate(dynamic, 1024), ModelLibrary.memoryEstimate(dynamic, 512))
        val advanced = ModelLibrary.inferenceModel(context, "gemma-4-E4B-it.litertlm")!!
        assertEquals(1024, ModelLibrary.liteRtMinimumContext(advanced.sha256Checksum!!))
        assertEquals(512, ModelLibrary.liteRtMinimumContext("unknown-export"))
        assertTrue(ModelLibrary.memoryEstimate(dynamic, 512).totalMb < ModelLibrary.memoryEstimate(dynamic, 2048).totalMb)
    }

    @Test fun recommendationSelectsBiOneWhenHardwareFitsAndRespectsMinimumLimits() {
        val models = ModelLibrary.read(ApplicationProvider.getApplicationContext())
        assertEquals("BI One 1.0", ModelLibrary.recommend(models, profile(ram = 4096))!!.recommendedModelName)
        assertNull(ModelLibrary.recommend(models, profile(storage = 0.3f)))
        assertNull(ModelLibrary.recommend(models, profile(ram = 512)))
        assertNull(ModelLibrary.recommend(models, profile(abi = "armeabi-v7a")))
    }

    @Test fun calibratedGpuEstimateIsSeparateFromCpuFloor() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        ModelLibrary.read(context)
        val model = ModelLibrary.inferenceModel(context, "LFM2.5-2.6B_int4.litertlm")!!
        val cpu = ModelLibrary.memoryEstimate(model, 512)
        val gpu = ModelLibrary.memoryEstimate(model, 512, Int.MAX_VALUE)
        assertTrue(ModelLibrary.hasCalibratedGpuMemory(model))
        assertTrue(gpu.totalMb >= 2350)
        assertTrue(gpu.totalMb < cpu.totalMb)
        assertEquals(cpu.totalMb, ModelLibrary.memoryEstimate(model, 2048).totalMb)
    }

    @Test fun noDefaultModelIsReportedReady() {
        assertFalse(InferenceEngine().isReady())
    }
}
