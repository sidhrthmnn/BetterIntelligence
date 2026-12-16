package com.betterintelligence

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.betterintelligence.service.DownloadQueueStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.betterintelligence.data.AiCoreRepository
import com.betterintelligence.ui.AiCoreViewModel
import com.betterintelligence.ui.AppTab
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Live download in the isolated package; never changes the Play app or its models. */
class ModelDownloadUiDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun downloadIsPromotedAndFinishedFileIsClearlyUsable() = runBlocking {
        if (InstrumentationRegistry.getArguments().getString("modelUi") != "true") return@runBlocking
        val context = ApplicationProvider.getApplicationContext<Context>()
        check(context.packageName.endsWith(".validation"))
        val repository = AiCoreRepository.getInstance(context)
        val model = withTimeout(30_000) { repository.allModels.first { it.isNotEmpty() } }
            .single { it.filename == "qwen3_0.6b_nothink_q4_block32_ekv1280.litertlm" }
        val vm = ViewModelProvider(compose.activity)[AiCoreViewModel::class.java]
        compose.runOnUiThread { vm.selectTab(AppTab.MODELS) }
        compose.onNodeWithTag("model_ram_summary").assertExists()
        val backgroundCheck = InstrumentationRegistry.getArguments().getString("checkBackground") == "true"
        if (backgroundCheck) {
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            check(connectivity.getNetworkCapabilities(connectivity.activeNetwork)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) { "Use Wi-Fi for the real download check" }
            check(!model.isInstalled) { "This check needs an uninstalled test model" }
            val queue = DownloadQueueStore(context)
            queue.setWifiOnly(true)
            queue.setBackgroundDownloadsEnabled(true)
        }
        if (!model.isInstalled) {
            compose.onNodeWithTag("model_source_bi").performClick()
            compose.onNodeWithTag("models_list").performScrollToNode(hasTestTag("download_model_${model.id}"))
            compose.onNodeWithTag("download_model_${model.id}").performClick()
            compose.waitUntil(15_000) { vm.allModels.value.any { it.id == model.id && (it.downloadState == "DOWNLOADING" || it.isInstalled) } }
            compose.waitForIdle()
            compose.onNodeWithTag("model_card_${model.id}").assertIsDisplayed()
            if (backgroundCheck) {
                assertFalse("Transfer completed before the background check", repository.modelForDownload(model.id)!!.isInstalled)
                compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
                try {
                    withTimeout(180_000) { repository.allModels.first { rows -> rows.any { it.id == model.id && it.isInstalled } } }
                    android.util.Log.i("BiBackgroundTest", "Model completed while activity was stopped")
                } finally {
                    compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
                }
            } else {
                compose.waitUntil(180_000) { vm.allModels.value.any { it.id == model.id && it.isInstalled } }
            }
        }
        compose.onNodeWithTag("model_source_my_models").performClick()
        compose.onNodeWithTag("models_list").performScrollToNode(hasTestTag("model_status_${model.id}"))
        compose.onNodeWithTag("model_status_${model.id}").assertTextEquals("Downloaded")
        compose.onNodeWithTag("load_model_${model.id}").assertExists()
        val installed = repository.allModels.first().single { it.id == model.id }
        assertEquals("DOWNLOADED", installed.downloadState)
        assertTrue(installed.isChecksumVerified)
        assertTrue(File(installed.localFilePath!!).length() > 100_000_000)
        val screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(context.filesDir, "model-download-ready.png").outputStream().use { screen.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        Unit
    }
}
