package com.betterintelligence

import androidx.test.core.app.ApplicationProvider
import com.betterintelligence.chat.ChatAttachment
import com.betterintelligence.chat.PlanPolicy
import com.betterintelligence.chat.PlannerCatalog
import com.betterintelligence.chat.Role
import com.betterintelligence.cloud.CloudCredentialsStore
import com.betterintelligence.cloud.CloudProviderId
import com.betterintelligence.cloud.CloudProviderState
import com.betterintelligence.cloud.CloudSettingsState
import com.betterintelligence.data.ModelEntity
import com.betterintelligence.tasks.TaskModels
import org.junit.Assert.*
import com.betterintelligence.chat.ChatInference
import com.betterintelligence.chat.ChatPlanner
import com.betterintelligence.cloud.CloudLlmClient
import com.betterintelligence.data.*
import com.betterintelligence.engine.EngineManager
import androidx.room.Room
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlannerTest {
    private val text = ModelEntity(1, "Text", "text.gguf", "llama", "Q4", "1B", 2048, 1000, 1200,
        isInstalled = true, isActive = false, isCustom = false, description = "")
    private val vision = text.copy(id = 2, filename = "vision.litertlm", sha256Checksum = TaskModels.LFM_VISION)
    private val speech = text.copy(id = 3, filename = "audio.litertlm", sha256Checksum = TaskModels.BI_ONE_1_1_E2B)
    private val models = listOf(text, vision, speech, speech.copy(id = 4, isInstalled = false),
        text.copy(id = 5, sha256Checksum = TaskModels.BGE_SMALL))

    @Test fun onlyInstalledValidatedWeightsCanBeAssigned() {
        fun candidates(role: Role) = PlannerCatalog.choices(role, models, CloudSettingsState()).map { it.localId }
        assertEquals(listOf(1L, 2L, 3L), candidates(Role.PLANNER))
        assertEquals(listOf(2L, 3L), candidates(Role.IMAGE))
        assertEquals(listOf(3L), candidates(Role.TRANSCRIBE))
        assertTrue(candidates(Role.DRAW).isEmpty())
        assertTrue(candidates(Role.VIDEO).isEmpty())
        val id = PlannerCatalog.choices(Role.IMAGE, models, CloudSettingsState()).first().id
        val config = CloudSettingsState(plannerAssignments = mapOf("IMAGE" to id))
        assertNull(PlannerCatalog.assigned(Role.IMAGE, listOf(vision.copy(sha256Checksum = TaskModels.GEMMA_E2B)), config))
    }

    @Test fun cloudCapabilityRequiresMatchingModelAndAccount() {
        val gemini = CloudProviderId.GEMINI
        val router = CloudProviderId.OPENROUTER
        val grok = CloudProviderId.XAI
        val state = CloudSettingsState(providers = mapOf(
            gemini to CloudProviderState(gemini, true, "gemini-2.5-flash"),
            router to CloudProviderState(router, true, "deepseek/deepseek-chat"),
            grok to CloudProviderState(grok, true, "grok-4.7")
        ), creationModels = setOf("grok-imagine-video-1.5", "grok-imagine-image-2.0"))
        fun choices(role: Role) = PlannerCatalog.choices(role, emptyList(), state).map { it.name }
        assertEquals(listOf("gemini-2.5-flash"), choices(Role.VIDEO))
        assertEquals(listOf("gemini-2.5-flash"), choices(Role.TRANSCRIBE))
        assertFalse("deepseek/deepseek-chat" in choices(Role.IMAGE))
        assertEquals(listOf("grok-imagine-image-2.0"), choices(Role.DRAW))
        assertEquals(listOf("grok-imagine-video-1.5"), choices(Role.FILM))
        assertFalse(PlannerCatalog.supports(router, "openai/gpt-image-1", Role.PLANNER))
        assertTrue(PlannerCatalog.choices(Role.FILM, emptyList(), state.copy(providers = emptyMap())).isEmpty())
    }

    @Test fun unknownAndInjectedRoutesCannotTriggerTools() {
        assertEquals(Role.FILM, PlanPolicy.requestedCreation("Make a short video of a garden"))
        assertNull(PlanPolicy.requestedCreation("How do I make a video?"))
        val allowed = setOf(Role.PLANNER, Role.CODE, Role.WRITE, Role.DRAW)
        for (response in listOf("", "DRAW,DRAW", "FILM", "DRAW|https://other.example", "WRITE,CODE,DRAW")) {
            assertEquals(listOf(Role.PLANNER), PlanPolicy.steps(response, allowed, null))
        }
        assertEquals(listOf(Role.CODE, Role.WRITE), PlanPolicy.steps("code, write", allowed, null))
        assertEquals(listOf(Role.IMAGE), PlanPolicy.steps("DRAW", allowed, Role.IMAGE))
    }

    @Test fun audioComesBeforeTextAndNeverBecomesAnImage() {
        val first = PlanPolicy.inputRole(ChatAttachment.Clip("clip.wav", byteArrayOf(), false), "Transcribe and translate")
        assertEquals(Role.TRANSCRIBE, first)
        val allowed = setOf(Role.PLANNER, Role.TRANSCRIBE, Role.TRANSLATE)
        assertEquals(listOf(Role.TRANSCRIBE, Role.TRANSLATE), PlanPolicy.steps("TRANSLATE", allowed, first))
        assertEquals(listOf(Role.TRANSCRIBE), PlanPolicy.steps("IMAGE", allowed, first))
    }

    @Test fun onlyFinalWorkerStreamsAndOnlyMediaWorkerGetsAudio() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val store = CloudCredentialsStore.get(context)
        store.clearAll()
        try {
            val repo = AiCoreRepository(context, db, EngineManager(context), SettingsPreferencesRepository(context))
            // The repository starts both jobs independently. Let them finish before the
            // test closes Room and Robolectric tears down the Android context.
            withTimeout(15_000) {
                repo.awaitModelInitialization()
                repo.hardwareProfile.first { it != null }
            }
            val p = CloudProviderId.GEMINI
            store.saveProviderConfig(p, "unit-test-only", "gemini-2.5-flash")
            store.updateFetchedModels(p, listOf("gemini-2.5-pro"))
            for (role in listOf(Role.PLANNER, Role.TRANSCRIBE, Role.TRANSLATE)) {
                val options = PlannerCatalog.choices(role, emptyList(), store.state.value)
                val id = if (role == Role.TRANSCRIBE) options.last().id else options.first().id
                store.assignRole(role.name, id, allowCloud = role == Role.PLANNER)
            }
            store.selectPlanner()
            val bodies = mutableListOf<String>()
            val replies = listOf("TRANSCRIBE,TRANSLATE", "Buenos dias", "Good morning")
            val http = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                val buffer = okio.Buffer()
                chain.request().body!!.writeTo(buffer)
                val reply = replies[bodies.size % replies.size]
                bodies.add(buffer.readUtf8())
                val event = """data: {"candidates":[{"content":{"parts":[{"text":"$reply"}]}}]}"""
                okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("OK").body("$event\n\n".toResponseBody()).build()
            }.build()
            val planner = ChatPlanner(repo, ChatInference(repo, context.packageName), CloudLlmClient(http))
            val approvals = mutableListOf<Role>()
            val output = StringBuilder()
            val answer = planner.run(store.state.value, "Transcribe and translate into English", emptyList(),
                ChatAttachment.Clip("voice.wav", byteArrayOf(1, 2), false), {}, { output.append(it) },
                { approvals.add(it.role) })
            // Planner was approved at assignment. Only the two legacy tasks ask,
            // even when a specialist uses the same model as the coordinator.
            assertEquals(listOf(Role.TRANSCRIBE, Role.TRANSLATE), approvals)
            assertEquals(listOf(false, true, false), bodies.map { "inlineData" in it })
            assertTrue("Buenos dias" in bodies.last())
            assertEquals("Good morning", output.toString())
            assertEquals(output.toString(), answer.text)
            assertEquals("CLOUD", answer.status)
            val next = planner.run(store.state.value, "Translate another clip", emptyList(),
                ChatAttachment.Clip("next.wav", byteArrayOf(3, 4), false), {}, {},
                { error("Already approved: ${it.role}") })
            assertEquals("Good morning", next.text)
            assertEquals(6, bodies.size)
        } finally {
            store.clearAll()
            db.close()
        }
    }

    @Test fun assignmentApprovalSurvivesReloadAndDoesNotFollowOtherModelsOrKeys() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = CloudCredentialsStore.get(context)
        val p = CloudProviderId.OPENROUTER
        store.clearAll()
        try {
            store.saveProviderConfig(p, "test-key", "nvidia/nemotron:free")
            val id = PlannerCatalog.choices(Role.PLANNER, emptyList(), store.state.value).single().id
            store.assignRole("PLANNER", id, allowCloud = true)
            store.selectPlanner()
            val reopened = CloudCredentialsStore::class.java.getDeclaredConstructor(android.content.Context::class.java)
                .apply { isAccessible = true }.newInstance(context)
            assertNotNull(reopened.plannerKey("PLANNER", id, p, p.defaultBaseUrl))
            store.assignRole("CODE", id)
            assertNull(store.plannerKey("CODE", id, p, p.defaultBaseUrl))
            store.assignRole("PLANNER", null)
            store.approveExistingRole("PLANNER", id)
            assertTrue(store.state.value.plannerApprovals.isEmpty())
            assertFalse("PLANNER" in store.state.value.plannerAssignments)
            store.assignRole("PLANNER", id, allowCloud = true)
            store.assignRole("PLANNER", "$id-other")
            assertNull(store.plannerKey("PLANNER", "$id-other", p, p.defaultBaseUrl))
            store.assignRole("PLANNER", id, allowCloud = true)
            store.saveProviderConfig(p, "replacement-key", "nvidia/nemotron:free")
            assertTrue(store.state.value.plannerApprovals.isEmpty())
            assertTrue(store.state.value.plannerAssignments.isEmpty())
            store.assignRole("PLANNER", id, allowCloud = true)
            store.saveProviderConfig(p, null, "nvidia/nemotron:free", "https://openrouter.ai/other")
            assertTrue(store.state.value.plannerApprovals.isEmpty())
        } finally { store.clearAll() }
    }

    @Test fun savedApprovalNeverAuthorizesPaidCreationOnItsOwn() {
        val store = CloudCredentialsStore.get(ApplicationProvider.getApplicationContext())
        val provider = CloudProviderId.XAI
        store.clearAll()
        try {
            store.saveProviderConfig(provider, "test-key", "grok-4")
            store.saveCreationModels(setOf("grok-imagine-image"), "test-key")
            val id = PlannerCatalog.choices(Role.DRAW, emptyList(), store.state.value).single().id
            store.assignRole("PLANNER", "local:1")
            store.assignRole("DRAW", id, allowCloud = true)
            store.selectPlanner()
            assertNull(store.plannerKey("DRAW", id, provider, provider.defaultBaseUrl))
            assertNotNull(store.plannerKey("DRAW", id, provider, provider.defaultBaseUrl, confirmedCreation = true))
            assertNull(store.plannerKey("DRAW", id, provider, provider.defaultBaseUrl))
        } finally { store.clearAll() }
    }

    @Test fun plannerDoesNotGrantClientAccessAndRevocationInvalidatesSelection() {
        val store = CloudCredentialsStore.get(ApplicationProvider.getApplicationContext())
        val p = CloudProviderId.GEMINI
        store.clearAll()
        try {
            store.saveProviderConfig(p, "unit-test-only", "gemini-2.5-flash")
            val id = PlannerCatalog.choices(Role.PLANNER, emptyList(), store.state.value).single().id
            store.assignRole("PLANNER", id, allowCloud = true)
            assertNull(store.plannerKey("PLANNER", id, p, p.defaultBaseUrl))
            store.selectPlanner()
            assertTrue(store.state.value.plannerActive)
            assertNull(store.activeCloudConfig())
            assertNull(store.clientCloudConfig("example.app"))
            assertNull(store.plannerKey("PLANNER", id, p, "https://wrong.example"))
            assertNotNull(store.plannerKey("PLANNER", id, p, p.defaultBaseUrl))
            store.selectLocal()
            assertFalse(store.state.value.plannerActive)
            store.selectPlanner()
            store.deleteApiKey(p)
            assertTrue(store.state.value.plannerAssignments.isEmpty())
            assertNull(store.plannerKey("PLANNER", id, p, p.defaultBaseUrl))
        } finally { store.clearAll() }
    }
}
