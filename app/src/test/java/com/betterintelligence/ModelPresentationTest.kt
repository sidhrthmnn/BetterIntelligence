package com.betterintelligence

import androidx.test.core.app.ApplicationProvider
import com.betterintelligence.engine.*
import com.betterintelligence.ui.screens.ModelPresentation
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelPresentationTest {
    private fun model() = ModelLibrary.read(ApplicationProvider.getApplicationContext()).first().copy(id = 1)
    private fun profile(ram: Long, total: Long = 6144) = HardwareProfile("Test", "Test", "14", total, ram, 50,
        false, ModelMemoryPlanner.budget(total, ram), 512, 4, "arm64-v8a", true, 20f, 64f,
        80, 25f, false, "Normal", 0, false, 50, DeviceTier.ULTRA_LIGHT)

    @Test fun progressNeverReordersCardsAndCompletionStaysInPlace() {
        val base = model()
        val downloading = base.copy(id = 3, downloadState = "DOWNLOADING", downloadProgress = .1f)
        val installed = base.copy(id = 2, isInstalled = true)
        val initial = ModelPresentation.transfers(listOf(base, installed, downloading), listOf(3)).map { it.id }
        assertEquals(listOf(3L), initial)
        assertEquals(initial, ModelPresentation.transfers(listOf(base, installed, downloading.copy(downloadProgress = .9f)), listOf(3)).map { it.id })
        assertEquals(initial, ModelPresentation.transfers(listOf(base, installed, downloading.copy(isInstalled = true, downloadState = "DOWNLOADED")), listOf(3)).map { it.id })
    }

    @Test fun myModelsIncludesIncompleteDownloadsAndClearCompletion() {
        val base = model()
        for (state in listOf("DOWNLOADING", "QUEUED", "PAUSED", "ERROR")) assertTrue(ModelPresentation.hasTransfer(base.copy(downloadState = state)))
        assertFalse(ModelPresentation.hasTransfer(base))
        assertFalse(ModelPresentation.hasTransfer(base.copy(isInstalled = true, downloadState = "ERROR")))
        assertEquals("Downloaded · Ready to use", ModelPresentation.status(base.copy(isInstalled = true)))
        assertEquals("Checking file before installing…", ModelPresentation.status(base.copy(downloadState = "DOWNLOADING", checksumVerificationStatus = "VERIFYING")))
        assertEquals("Paused · 65% saved", ModelPresentation.status(base.copy(downloadState = "PAUSED", downloadProgress = .65f)))
    }

    @Test fun memoryDistinguishesPressureFromInsufficientDeviceCapacity() {
        val base = model()
        val memory = ModelPresentation.estimatedRam(base, 512)
        assertEquals("Checking available RAM…", ModelPresentation.memoryLabel(memory, null, false))
        assertEquals("Can run · Fits available RAM", ModelPresentation.memoryLabel(memory, profile(4000), false))
        assertEquals("Can't run now · Close other apps to free RAM", ModelPresentation.memoryLabel(memory, profile(550), false))
        assertEquals("Can't run · Needs more RAM than this phone has", ModelPresentation.memoryLabel(12000, profile(4000), false))
        assertEquals("In use · Ready", ModelPresentation.memoryLabel(memory, profile(550), true))
    }

    @Test fun recommendsTasksThatFitCurrentMemoryStorageAndUserLimit() {
        val text = ModelLibrary.inferenceModel(ApplicationProvider.getApplicationContext(), "SmolLM2-360M-Instruct-Q4_K_M.gguf")!!.copy(id = 1)
        val vision = model().copy(id = 2, filename = "vision.litertlm", sha256Checksum = com.betterintelligence.tasks.TaskModels.LFM_VISION)
        val gemma = model().copy(id = 3, filename = "gemma.litertlm", sha256Checksum = com.betterintelligence.tasks.TaskModels.GEMMA_E2B)
        val models = listOf(text, vision, gemma)
        val result = ModelPresentation.recommendations(models, profile(2900), 2048, 2300)
        assertTrue("Vision" in result.getValue(2L))
        assertTrue("Voice" in result.getValue(3L))
        assertTrue(result.values.flatten().contains("Text"))
        assertFalse(ModelPresentation.recommendations(models, profile(2900), 2048, 2000).values.flatten().contains("Audio"))
        assertTrue(ModelPresentation.recommendations(models, profile(550), 2048, 0).isEmpty())
        assertTrue(ModelPresentation.recommendations(models, profile(2900).copy(internalStorageFreeGb = 0f), 2048, 0).isEmpty())
    }

    @Test fun compatibilityExplainsWhenOnlyAShorterTextContextFits() {
        val base = model().copy(filename = "dynamic-fit.gguf", sha256Checksum = null, fileSizeMb = 512)
        val memory = ModelPresentation.estimatedRam(base, 512, "Text")
        val device = profile(memory + 612)
        assertEquals("Can run · Uses a shorter context to fit",
            ModelPresentation.compatibilityLabel(base, 4096, "Text", device, false, 0))
        assertEquals("Can run · Fits available RAM",
            ModelPresentation.compatibilityLabel(base, 512, "Text", device, false, 0))
        assertTrue(ModelPresentation.compatibilityLabel(base, 4096, "Text", profile(550), false, 0).startsWith("Can't run"))
    }

    @Test fun memoryDisplayUsesMinimumSupportedTextContext() {
        val base = model()
        assertEquals(512, ModelPresentation.loadContext(base, 2048))
        assertEquals(512, ModelPresentation.loadContext(base.copy(filename = "model.litertlm"), 2048))
        assertEquals(512, ModelPresentation.loadContext(base.copy(filename = "model.litertlm", contextLength = 1024), 2048))
    }
}
