package com.example

import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.example.chat.ChatMode
import com.example.chat.ChatViewModel
import com.example.data.AiCoreRepository
import com.example.grounding.GroundingResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class LiveWebChatPhoneTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun liveWebSearchAndSynthesisWorkAcrossFollowUpAndMultiProviderQueries(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveWebPhone") == "true")
        val context = instrumentation.targetContext
        check(context.packageName.endsWith(".validation"))

        val repo = AiCoreRepository.getInstance(context)
        repo.awaitModelInitialization()
        val chat = ViewModelProvider(compose.activity)[ChatViewModel::class.java]
        val model = repo.allModels.first().first { it.name == "SmolLM2 360M Instruct" && it.isInstalled }
        val previousWebAllowed = repo.preferencesRepository.webAllowed.first()
        repo.preferencesRepository.saveWebAllowed(true)
        compose.runOnUiThread { compose.activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        repo.switchActiveModel(model)

        val records = JSONArray()
        val createdConversations = mutableListOf<Long>()
        try {
            compose.waitUntil(15_000) { chat.webEnabled.value }

            suspend fun runTurn(
                label: String,
                question: String,
                freshConversation: Boolean,
                expectedMessagesAfter: Int
            ): Pair<Long, JSONObject> {
                if (freshConversation) {
                    compose.runOnUiThread { chat.open() }
                    compose.waitUntil(15_000) { chat.composer.value.conversationId == 0L }
                }
                compose.runOnUiThread { chat.mode(ChatMode.WEB) }
                compose.waitUntil(5_000) { chat.composer.value.mode == ChatMode.WEB }

                compose.waitUntil(10_000) {
                    runCatching { compose.onNodeWithTag("chat_input").assertIsDisplayed() }.isSuccess
                }
                compose.onNodeWithTag("chat_input").assertIsDisplayed().performTextInput(question)
                compose.waitUntil(10_000) { chat.composer.value.draft == question }
                compose.waitUntil(10_000) {
                    runCatching {
                        compose.onNodeWithTag("chat_send").assertIsDisplayed().assertIsEnabled()
                    }.isSuccess
                }
                compose.waitForIdle()
                val started = SystemClock.elapsedRealtime()
                compose.onNodeWithTag("chat_send").performClick()
                compose.waitUntil(15_000) {
                    val cid = chat.composer.value.conversationId
                    chat.activity.value != null ||
                        (cid > 0L && chat.messages.value.count { it.conversationId == cid } >= expectedMessagesAfter)
                }
                Log.i("LiveWebPhone", "Started $label cid=${chat.composer.value.conversationId} activity=${chat.activity.value}")
                compose.waitUntil(120_000) {
                    val cid = chat.composer.value.conversationId
                    cid > 0L &&
                        chat.activity.value == null &&
                        chat.messages.value.count { it.conversationId == cid } >= expectedMessagesAfter
                }
                val cid = chat.composer.value.conversationId
                if (cid !in createdConversations) createdConversations += cid

                compose.waitUntil(15_000) {
                    runBlocking { repo.messages(cid).first().size >= expectedMessagesAfter }
                }
                val elapsedMs = SystemClock.elapsedRealtime() - started
                val answer = repo.messages(cid).first().last()
                val sources = GroundingResult.sources(answer.sourcesJson)
                val sourcesJson = JSONArray().apply {
                    sources.forEach { src ->
                        put(
                            JSONObject()
                                .put("id", src.id)
                                .put("provider", src.discoveryProvider)
                                .put("kind", src.kind)
                                .put("title", src.title)
                                .put("url", src.url)
                                .put("excerptPreview", src.excerpt.take(220))
                        )
                    }
                }
                val entry = JSONObject()
                    .put("turn", label)
                    .put("question", question)
                    .put("conversationId", cid)
                    .put("elapsedMs", elapsedMs)
                    .put("groundingStatus", answer.groundingStatus)
                    .put("messageState", answer.messageState)
                    .put("modelName", answer.modelName)
                    .put("sourceCount", sources.size)
                    .put("sources", sourcesJson)
                    .put("answer", answer.content)
                records.put(entry)
                Log.i("LiveWebPhone", entry.toString(2))
                return cid to entry
            }

            val (_, t1) = runTurn("turn1_android", "What is the latest Android version?", freshConversation = true, expectedMessagesAfter = 2)
            val (_, t2) = runTurn("turn2_followup", "What are its main new features?", freshConversation = false, expectedMessagesAfter = 4)
            val (_, t3) = runTurn("turn3_casting", "Who is acting as Doom in Avengers Doomsday?", freshConversation = true, expectedMessagesAfter = 2)

            for (entry in listOf(t1, t2, t3)) {
                val turnName = entry.getString("turn")
                assertTrue("$turnName state=${entry.getString("messageState")}", entry.getString("messageState") in setOf("COMPLETE", "LENGTH_LIMIT"))
                assertTrue("$turnName answer blank", entry.getString("answer").isNotBlank())
                assertTrue("$turnName status=${entry.getString("groundingStatus")}", entry.getString("groundingStatus") != "LOCAL")
            }
            assertTrue("turn1 should retrieve >= 1 source", t1.getInt("sourceCount") >= 1)
            assertTrue("turn3 should retrieve >= 1 source", t3.getInt("sourceCount") >= 1)
            val t3Answer = t3.getString("answer").trim()
            assertTrue("turn3 answer should not be a raw heading or question: $t3Answer", !t3Answer.startsWith("#") && !t3Answer.endsWith("?"))
        } finally {
            context.openFileOutput("live-web-phone.json", 0).use {
                it.write(records.toString(2).toByteArray(Charsets.UTF_8))
            }
            createdConversations.forEach { id -> runCatching { repo.deleteConversation(id) } }
            repo.preferencesRepository.saveWebAllowed(previousWebAllowed)
        }
    }
}
