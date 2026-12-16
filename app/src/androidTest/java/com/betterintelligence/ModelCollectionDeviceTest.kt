package com.betterintelligence

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.betterintelligence.data.AiCoreRepository
import com.betterintelligence.tasks.TaskAccess
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class ModelCollectionDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun installedModelsAndSingleAppPermissionStaySeparate() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("collectionUi") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName.endsWith(".validation"))
        val repository = AiCoreRepository.getInstance(context)
        repository.awaitModelInitialization()
        val models = repository.allModels.first()
        compose.runOnUiThread { androidx.lifecycle.ViewModelProvider(compose.activity)[com.betterintelligence.ui.AiCoreViewModel::class.java].selectTab(com.betterintelligence.ui.AppTab.MODELS) }
        val installed = models.filter { it.isInstalled }
        assertTrue(installed.size >= 2)
        val one = installed.first()
        val available = models.first { !it.isInstalled && com.betterintelligence.engine.ModelLibrary.visibleInLibrary(it) }
        compose.onNodeWithTag("model_source_my_models").performClick().assertIsSelected()
        compose.onNodeWithTag("models_list").performScrollToNode(hasTestTag("model_card_${one.id}"))
        compose.onNodeWithTag("model_card_${one.id}").assertIsDisplayed()
        compose.onNodeWithTag("model_card_${available.id}").assertDoesNotExist()
        compose.onNodeWithTag("model_source_library").assertDoesNotExist()
        compose.onNodeWithTag("model_source_bi").performClick().assertIsSelected()
        compose.onNodeWithTag("models_list").performScrollToNode(hasTestTag("model_card_${available.id}"))
        compose.onNodeWithTag("model_card_${available.id}").assertIsDisplayed()
        compose.onNodeWithTag("nav_open").performClick()
        compose.onNodeWithTag("nav_SETTINGS").performClick()
        compose.onNodeWithTag("setting_Optimise your AI").assertDoesNotExist()
        compose.onNodeWithTag("setting_Models").assertDoesNotExist()
        compose.onNodeWithTag("setting_Connected apps").assertDoesNotExist()
        compose.onNodeWithTag("setting_Models_Downloads").assertExists()

        val pkg = InstrumentationRegistry.getInstrumentation().context.packageName
        repository.registerClient(pkg)
        try {
            compose.onNodeWithTag("nav_open").performClick()
            compose.onNodeWithTag("nav_CONNECT").performClick()
            val switch = "all_permissions_$pkg"
            compose.onNodeWithTag("connect_list").performScrollToNode(hasTestTag(switch))
            compose.onNodeWithTag(switch).assertIsOff().performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("manage_app_$pkg")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag(switch).assertIsOn()
            assertEquals("READY", repository.taskAccessStatus(pkg, TaskAccess.TEXT))
            assertEquals("READY", repository.taskAccessStatus(pkg, TaskAccess.VISION, intensive = true))
            assertEquals("READY", repository.taskAccessStatus(pkg, TaskAccess.DOWNLOAD))
            assertTrue(repository.checkSecurityAndRateLimit(pkg, "READ_MEMORY").first)
            compose.onNodeWithTag("manage_app_$pkg").performClick()
            compose.onNodeWithTag("permission_TEXT").assertDoesNotExist()
            compose.onNodeWithTag("permission_VISION").assertDoesNotExist()
            compose.onNodeWithTag(switch).performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("manage_app_$pkg")).fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag(switch).assertIsOff()
            assertEquals("APPROVAL_REQUIRED", repository.taskAccessStatus(pkg, TaskAccess.DOWNLOAD))
            assertFalse(repository.checkSecurityAndRateLimit(pkg, "READ_MEMORY").first)
        } finally {
            repository.deletePolicy(pkg)
        }
    }
}
