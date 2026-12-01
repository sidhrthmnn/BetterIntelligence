package com.example

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.example.chat.ChatViewModel
import com.example.data.AiCoreRepository
import com.example.data.ChatMessageEntity
import com.example.ui.AiCoreViewModel
import com.example.ui.AppTab
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Only the isolated validation app. No model downloads, deletion, app approvals
 * or changes to production chat data. Covers the core navigation destinations. */
class SimpleUiDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    @Test fun coreScreensRenderInLightDarkAndAmoled(): Unit = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("simpleUi") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName.endsWith(".validation"))
        val vm = ViewModelProvider(compose.activity)[AiCoreViewModel::class.java]
        val chat = ViewModelProvider(compose.activity)[ChatViewModel::class.java]
        val repository = AiCoreRepository.getInstance(context)
        repository.awaitModelInitialization()
        repository.unloadModel()
        val previous = vm.appearance.value
        val previousConversation = chat.composer.value.conversationId
        val example = repository.createConversation("AUTO")
        repository.beginChatTurn(ChatMessageEntity(conversationId = example, role = "user",
            content = "Can you summarise the benefits of using AI at work?"), replaceFrom = null)
        repository.insertChatMessage(ChatMessageEntity(conversationId = example, role = "assistant", content =
            "**Here’s a quick summary:**\n\n- **Save time** by automating repetitive work.\n- **Improve drafts** by exploring ideas.\n- **Support learning** with clear examples."))
        val screens = listOf(AppTab.CHAT to "chat_screen", AppTab.MODELS to "models_list", AppTab.CONNECT to "connect_list",
            AppTab.SETTINGS to "settings_list", AppTab.APPEARANCE to "appearance_LIGHT",
            AppTab.PRIVACY to "privacy_list", AppTab.ADVANCED to "advanced_list", AppTab.OPTIMISE to "automatic_setup_list")
        try {
            compose.runOnUiThread { chat.open(example) }
            compose.waitUntil(15_000) { chat.composer.value.conversationId == example }
            for (theme in listOf("LIGHT", "DARK", "AMOLED")) {
                compose.runOnUiThread { vm.setAppearance(theme) }
                compose.waitUntil(15_000) { vm.appearance.value == theme }
                for ((screen, tag) in screens) {
                    compose.runOnUiThread { vm.selectTab(screen) }
                    compose.waitUntil(15_000) { vm.currentTab.value == screen }
                    compose.waitForIdle()
                    compose.onNodeWithTag(tag).assertIsDisplayed()
                    if (screen == AppTab.CHAT) compose.onNodeWithTag("answer_actions").assertIsDisplayed()
                    capture("${theme.lowercase()}-${screen.name.lowercase()}.png")
                }
            }
            if (InstrumentationRegistry.getArguments().getString("reportFormLive") == "true") {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                compose.runOnUiThread { vm.selectTab(AppTab.CHAT) }
                compose.onNodeWithTag("answer_actions").assertIsDisplayed().performClick()
                compose.onNodeWithText("Report response").assertIsDisplayed().performClick()
                compose.onNodeWithText("Only the details you enter and submit", substring = true).assertIsDisplayed()
                compose.waitUntil(45_000) {
                    instrumentation.uiAutomation.rootInActiveWindow
                        ?.findAccessibilityNodeInfosByText("What was the problem with the response?")
                        ?.isNotEmpty() == true
                }
                compose.onNodeWithText("Close").performClick()
            }
        } finally {
            compose.runOnUiThread { vm.setAppearance(previous); vm.selectTab(AppTab.MODELS); chat.open(previousConversation) }
            compose.waitUntil(15_000) { chat.composer.value.conversationId != example }
            repository.deleteConversation(example)
        }
    }
    private fun capture(name: String) {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.filesDir, "simple-ui").apply { mkdirs() }
        File(directory, name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
