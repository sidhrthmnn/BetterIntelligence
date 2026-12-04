package com.example

import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.example.chat.ChatMode
import com.example.chat.ChatViewModel
import com.example.data.AiCoreRepository
import com.example.grounding.GroundingResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import kotlin.random.Random

/** Opt-in live release check. Uses only the isolated validation installation and public prompts. */
class AutoChatQualityPhoneTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private data class Question(val web: Boolean, val text: String)
    private val questions = listOf(
        Question(true, "What's the weather in London United Kingdom?"),
        Question(true, "What is the current temperature in Tokyo, Japan?"),
        Question(true, "What is the latest stable Android version?"),
        Question(true, "Who plays Doctor Doom in Avengers Doomsday?"),
        Question(true, "Who is the current UK prime minister?"),
        Question(true, "Who is the current mayor of New York City?"),
        Question(true, "What is the latest stable version of Python?"),
        Question(true, "When is the next event at The O2 in Greenwich, London?"),
        Question(true, "Look up which countries will host the 2030 FIFA World Cup."),
        Question(true, "Find the official airport sources: how many terminals does Heathrow have?"),
        Question(false, "What is 17 multiplied by 6?"),
        Question(false, "What is 25 percent of 80?"),
        Question(false, "Convert 2.5 kilometres to metres."),
        Question(false, "What is the freezing point of pure water at standard pressure?"),
        Question(false, "What is the chemical formula for water?"),
        Question(false, "How does photosynthesis work? Explain in two sentences."),
        Question(false, "Translate 'Good morning' into Spanish."),
        Question(false, "Rewrite this politely: send me the file now."),
        Question(false, "Write a short birthday message for a colleague."),
        Question(false, "Explain the difference between a square and a rectangle in two sentences.")
    )

    @Test fun evaluatePublicQuestionsInAutoMode(): Unit = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("autoQuality") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName.endsWith(".validation"))
        val repo = AiCoreRepository.getInstance(context)
        repo.awaitModelInitialization()
        val chat = ViewModelProvider(compose.activity)[ChatViewModel::class.java]
        val model = repo.allModels.first().single {
            it.isInstalled && it.filename == (args.getString("fixtureModel") ?: "BI-One-1.0-int4.litertlm")
        }
        val previousWeb = repo.preferencesRepository.webAllowed.first()
        val previousConversation = chat.composer.value.conversationId
        val fixtureIds = mutableListOf<Long>()
        val records = JSONArray()
        val selected = if (args.getString("groundingSmoke") == "true") questions.filter {
            Regex("(?i)weather|temperature|latest stable|official airport sources|current UK prime minister|current mayor|birthday").containsMatchIn(it.text)
        } else questions.shuffled(Random(4812))
        try {
            repo.preferencesRepository.saveWebAllowed(true)
            compose.runOnUiThread { compose.activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            repo.switchActiveModel(model)
            compose.waitUntil(15_000) { chat.webEnabled.value }
            for (question in selected) {
                compose.runOnUiThread { chat.open() }
                compose.waitUntil(15_000) { chat.composer.value.conversationId == 0L }
                assertEquals(ChatMode.AUTO, chat.composer.value.mode)
                val start = SystemClock.elapsedRealtime()
                withTimeout(15_000) {
                    var queued = false
                    while (!queued) {
                        compose.runOnUiThread {
                            chat.send(question.text)
                            queued = chat.activity.value != null || chat.composer.value.conversationId != 0L
                        }
                        if (!queued) delay(50)
                    }
                }
                android.util.Log.i("BiAutoQuality", "Started question ${records.length() + 1}/${selected.size}")
                compose.waitUntil(20_000) { chat.composer.value.conversationId > 0L }
                val id = chat.composer.value.conversationId
                fixtureIds += id
                val answer = withTimeout(240_000) {
                    repo.messages(id).first { rows ->
                        rows.any { it.role == "assistant" && it.messageState != "STREAMING" }
                    }.last { it.role == "assistant" }
                }
                val elapsed = SystemClock.elapsedRealtime() - start
                compose.waitUntil(15_000) { chat.activity.value == null }
                val sources = GroundingResult.sources(answer.sourcesJson)
                records.put(JSONObject().put("prompt", question.text).put("expectedWeb", question.web)
                    .put("groundingStatus", answer.groundingStatus).put("messageState", answer.messageState)
                    .put("answer", answer.content).put("elapsedMs", elapsed).put("model", answer.modelName)
                    .put("sources", JSONArray(sources.map {
                        JSONObject().put("id", it.id).put("title", it.title).put("url", it.url).put("kind", it.kind)
                            .put("excerpt", it.excerpt.take(2100))
                    })))
                context.openFileOutput("auto-quality-benchmark.json", 0).use {
                    it.write(JSONObject().put("model", model.name).put("rows", records).toString(2).toByteArray())
                }
                android.util.Log.i("BiAutoQuality", "${records.length()}/${selected.size} ${answer.groundingStatus} ${elapsed}ms")
            }
            assertEquals(selected.size, records.length())
        } finally {
            compose.runOnUiThread { chat.open(previousConversation) }
            compose.waitUntil(15_000) { chat.composer.value.conversationId == previousConversation }
            fixtureIds.forEach { repo.deleteConversation(it) }
            repo.preferencesRepository.saveWebAllowed(previousWeb)
        }
    }
}
