package com.betterintelligence

import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.betterintelligence.chat.ChatViewModel
import com.betterintelligence.data.AiCoreRepository
import com.betterintelligence.engine.MemoryMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.json.JSONObject

class ChatWorkflowDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun chatUsesAnInstalledModelAndKeepsTheConversationAfterRecreation(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("assistantWorkflow") == "true")
        val context = instrumentation.targetContext
        check(context.packageName.endsWith(".validation"))
        val repo = AiCoreRepository.getInstance(context)
        repo.awaitModelInitialization()
        val chat = ViewModelProvider(compose.activity)[ChatViewModel::class.java]
        compose.runOnUiThread { chat.open() }
        compose.waitUntil(15_000) { chat.composer.value.conversationId == 0L }
        val model = repo.allModels.first().first { it.name == "SmolLM2 360M Instruct" && it.isInstalled }
        val adaptive = checkNotNull(repo.engine.adaptiveMemory)
        val previous = adaptive.options.value
        val mode = InstrumentationRegistry.getArguments().getString("memoryProfile")?.let(MemoryMode::valueOf) ?: MemoryMode.AUTO
        adaptive.save(previous.copy(boost = true, mode = mode))
        try {
            repo.switchActiveModel(model)
            compose.onNodeWithTag("chat_input").assertIsDisplayed().performTextInput("Finish this sentence with a colour: The clear sky is")
            val started = SystemClock.elapsedRealtime()
            compose.onNodeWithTag("chat_send").performClick()
            compose.waitUntil(120_000) { chat.composer.value.conversationId > 0L && chat.activity.value == null }
            val elapsed = SystemClock.elapsedRealtime() - started
            val conversation = checkNotNull(repo.conversation(chat.composer.value.conversationId))
            try {
                val messages = repo.messages(conversation.id).first()
                assertEquals(2, messages.size)
                val answer = messages.last()
                assertTrue(answer.content, answer.messageState in setOf("COMPLETE", "LENGTH_LIMIT"))
                assertTrue(answer.content.isNotBlank())
                compose.onNodeWithTag("answer_actions").assertIsDisplayed()
                assertEquals("LOCAL", answer.groundingStatus)
                assertEquals(model.name, answer.modelName)
                val stats = repo.engine.telemetry.value
                assertTrue(stats.completionTokens > 0)
                val memory = adaptive.diagnostics()
                if (mode == MemoryMode.LOW_RAM) {
                    assertEquals(32, stats.promptBatchSize)
                    assertTrue("SmolLM2 must initialize a quantized CPU key cache", stats.quantizedKeys)
                }
                val diagnostics = JSONObject().put("backend", stats.activeBackend).put("model", answer.modelName)
                    .put("mode", mode.name).put("promptBatch", stats.promptBatchSize).put("q8Keys", stats.quantizedKeys)
                    .put("nativeHeapMbAfter", memory.privateNativeMb).put("managedHeapMbAfter", memory.managedHeapMb)
                    .put("elapsedMs", elapsed).put("firstTokenMs", stats.timeToFirstTokenMs)
                    .put("tokensPerSecond", stats.tokensPerSecond.toDouble()).put("completionTokens", stats.completionTokens)
                    .put("loadMs", stats.modelLoadTimeMs).put("sampledPssMb", stats.peakMemoryUsageMb.toDouble())
                context.openFileOutput("assistant-workflow.json", 0).use { it.write(diagnostics.toString(2).toByteArray()) }
                compose.activityRule.scenario.recreate()
                compose.waitUntil(20_000) { compose.onAllNodesWithTag("answer_actions").fetchSemanticsNodes().isNotEmpty() }
            } finally { repo.deleteConversation(conversation.id) }
        } finally { adaptive.save(previous) }
    }
}
