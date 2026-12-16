package com.betterintelligence

import android.graphics.Bitmap
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.webkit.WebView
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.betterintelligence.chat.ChatViewModel
import com.betterintelligence.data.AiCoreRepository
import com.betterintelligence.data.AppearanceMode
import com.betterintelligence.data.ChatMessageEntity
import com.betterintelligence.ui.AiCoreViewModel
import com.betterintelligence.ui.AppTab
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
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
        val pending = ChatMessageEntity(conversationId = example, role = "assistant", content = "", messageState = "STREAMING")
        val replyId = repository.insertChatMessage(pending)
        val screens = listOf(AppTab.CHAT to "chat_screen", AppTab.MODELS to "models_list", AppTab.CONNECT to "connect_list",
            AppTab.SETTINGS to "settings_list", AppTab.APPEARANCE to "appearance_LIGHT",
            AppTab.PRIVACY to "privacy_list", AppTab.ADVANCED to "advanced_list", AppTab.OPTIMISE to "automatic_setup_list",
            AppTab.MEMORY_PERFORMANCE to "memory_performance_list")
        try {
            compose.runOnUiThread { chat.open(example) }
            compose.waitUntil(15_000) { chat.composer.value.conversationId == example }
            compose.waitUntil(15_000) { compose.onAllNodesWithTag("chat_user_message").fetchSemanticsNodes().isNotEmpty() }
            val transcript = compose.onNodeWithTag("chat_messages")
            val sent = compose.onNodeWithTag("chat_user_message").assertIsDisplayed()
            val firstBottom = sent.getUnclippedBoundsInRoot().bottom
            val gapWhileWaiting = transcript.getUnclippedBoundsInRoot().bottom - firstBottom
            assertTrue("The first message must hug the bottom while the reply is pending: $gapWhileWaiting", gapWhileWaiting in 0.dp..12.dp)
            compose.onNodeWithTag("chat_assistant_message").assertDoesNotExist()
            compose.onNodeWithText("Help me write").assertDoesNotExist()
            capture("first-message-chat.png")

            repository.updateChatMessage(pending.copy(id = replyId, messageState = "COMPLETE", content =
                "**Here’s a quick summary:**\n\n- **Save time** by automating repetitive work.\n- **Improve drafts** by exploring ideas.\n- **Support learning** with clear examples."))
            compose.waitUntil(15_000) { compose.onAllNodesWithTag("chat_assistant_message").fetchSemanticsNodes().isNotEmpty() }
            val answer = compose.onNodeWithTag("chat_assistant_message").assertIsDisplayed().getUnclippedBoundsInRoot()
            val sentAfterReply = sent.getUnclippedBoundsInRoot()
            assertTrue("The reply must push the sent message up", sentAfterReply.bottom < firstBottom && sentAfterReply.bottom <= answer.top)
            val gapAfterReply = transcript.getUnclippedBoundsInRoot().bottom - answer.bottom
            assertTrue("The reply must hug the bottom of the transcript: $gapAfterReply", gapAfterReply in 0.dp..12.dp)

            for (theme in AppearanceMode.entries) {
                compose.runOnUiThread { vm.setAppearance(theme) }
                compose.waitUntil(15_000) { vm.appearance.value == theme }
                for ((screen, tag) in screens) {
                    compose.runOnUiThread { vm.selectTab(screen) }
                    compose.waitUntil(15_000) { vm.currentTab.value == screen }
                    compose.waitForIdle()
                    compose.onNodeWithTag(tag).assertIsDisplayed()
                    if (screen == AppTab.CHAT) {
                        compose.onNodeWithTag("answer_actions").assertIsDisplayed()
                        compose.onAllNodesWithTag("bi_chat_avatar").assertCountEquals(1)
                    }
                    capture("${theme.name.lowercase()}-${screen.name.lowercase()}.png")
                }
            }
            if (InstrumentationRegistry.getArguments().getString("reportFormLive") == "true") {
                check(Build.VERSION.SDK_INT >= 29) { "The opt-in report check needs Android 10 or later." }
                compose.runOnUiThread { vm.selectTab(AppTab.CHAT) }
                compose.onNodeWithTag("answer_actions").assertIsDisplayed().performClick()
                compose.onNodeWithText("Report response").assertIsDisplayed().performClick()
                compose.onNodeWithText("Only the details you enter and submit", substring = true).assertIsDisplayed()
                compose.waitUntil(45_000) {
                    compose.runOnUiThread { WindowInspector.getGlobalWindowViews().any(::showsReportForm) }
                }
                compose.onNodeWithText("Close").performClick()
            }
        } finally {
            compose.runOnUiThread { vm.setAppearance(previous); vm.selectTab(AppTab.MODELS); chat.open(previousConversation) }
            compose.waitUntil(15_000) { chat.composer.value.conversationId != example }
            repository.deleteConversation(example)
        }
    }

    private fun showsReportForm(view: View): Boolean = when (view) {
        is WebView -> view.isShown && view.title == "Better Intelligence response report" && view.progress >= 95
        is ViewGroup -> (0 until view.childCount).any { showsReportForm(view.getChildAt(it)) }
        else -> false
    }

    private fun capture(name: String) {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.filesDir, "simple-ui").apply { mkdirs() }
        File(directory, name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
