package com.betterintelligence

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.betterintelligence.cloud.ActiveModelSelection
import com.betterintelligence.cloud.CloudChatRequest
import com.betterintelligence.cloud.CloudCredentialsStore
import com.betterintelligence.cloud.CloudLlmClient
import com.betterintelligence.cloud.CloudProviderId
import com.betterintelligence.cloud.CloudProviderState
import com.betterintelligence.grounding.GroundingPolicy
import com.betterintelligence.data.AiCoreRepository
import com.betterintelligence.data.AppDatabase
import com.betterintelligence.data.ClientAppPolicyEntity
import com.betterintelligence.data.ModelEntity
import com.betterintelligence.data.SettingsPreferencesRepository
import com.betterintelligence.engine.ChatTurn
import com.betterintelligence.engine.EngineManager
import com.betterintelligence.engine.HuggingFaceCatalog
import com.betterintelligence.engine.HuggingFaceGgufFile
import com.betterintelligence.ipc.LocalAiAccess
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudModelsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun backupConsentIsIndependentPinnedAndRevocable() {
        val store = CloudCredentialsStore.get(context)
        val provider = CloudProviderId.OPENAI
        val pkg = "test.backup"
        val endpoint = provider.defaultBaseUrl
        store.clearAll()
        try {
            store.saveProviderConfig(provider, "sk-test-valid-123456789", "gpt-4o-mini", "")
            store.updateFetchedModels(provider, listOf("gpt-4o-mini", "gpt-4o"))
            assertTrue(runCatching { store.assignClientBackup(pkg, provider, "gpt-4o", "https://wrong.example") }.isFailure)
            store.assignClientBackup(pkg, provider, "gpt-4o", endpoint)
            assertNull(store.clientCloudConfig(pkg))
            assertNull(store.clientCloudConfig("another.app", backup = true))
            assertEquals("gpt-4o", store.clientCloudConfig(pkg, backup = true)?.second)
            store.assignClientCloud(pkg, provider, endpoint)
            assertEquals("gpt-4o-mini", store.clientCloudConfig(pkg)?.second)
            store.clearClientCloudAssignment(pkg, includeBackup = false)
            assertEquals("gpt-4o", store.clientCloudConfig(pkg, backup = true)?.second)
            store.clearClientCloudAssignment(pkg)
            assertNull(store.clientCloudConfig(pkg, backup = true))
            store.assignClientBackup(pkg, provider, "gpt-4o", endpoint)
            store.saveProviderConfig(provider, null, "gpt-4o-mini", "https://custom.example/v1")
            assertNull(store.clientCloudConfig(pkg, backup = true))
        } finally { store.clearAll() }
    }

    @Test fun longLocalNotesAreUsefulButNeverInjectedIntoProviderPrompts(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val memory = com.betterintelligence.data.LocalMemory(context, db)
            val pkg = "test.reader"
            db.clientPolicyDao().insertOrUpdatePolicy(ClientAppPolicyEntity(pkg, "Reader", isWhitelisted = true, allowReadMemory = true))
            val id = memory.insertMemory(com.betterintelligence.data.MemorySnippetEntity(title = "Travel", content =
                "note ".repeat(400) + "Kyoto in spring", category = "Plans", sourceApp = "Manual"))
            memory.shareMemory(pkg, id, true)
            val answer = memory.buildMemoryContextPrompt("When is Kyoto?", 320)
            assertTrue(answer.length <= 320 && "Kyoto in spring" in answer)
            assertTrue("Travel" in memory.buildClientSystemPrompt(pkg, null))
            assertFalse("Travel" in memory.buildClientSystemPrompt(pkg, null, includeMemories = false))
            assertEquals("", memory.buildMemoryContextPrompt("Sailing"))
        } finally { db.close() }
    }


    @Test
    fun credentialsStoreEncryptsKeysValidatesUrlsAndFallsBackOnDelete() {
        val store = CloudCredentialsStore.get(context)
        store.clearAll()
        try {
            assertTrue(store.state.value.activeSelection is ActiveModelSelection.Local)

            // Reject insecure / loopback / private URLs
            for (badUrl in listOf(
                "http://api.openai.com/v1",
                "https://localhost/v1",
                "https://127.0.0.1/v1",
                "https://192.168.1.10/v1",
                "https://api.example.com/v1?token=leak"
            )) {
                assertTrue(badUrl, runCatching {
                    store.saveProviderConfig(CloudProviderId.CUSTOM, "sk-custom-123456", "my-model", badUrl)
                }.isFailure)
            }

            val secretKey = "sk-openai-secret-999888777"
            store.saveProviderConfig(CloudProviderId.OPENAI, secretKey, "gpt-4.1", "")
            store.saveProviderConfig(CloudProviderId.ANTHROPIC, "sk-ant-secret-111222", "claude-sonnet-4-20250514", "")
            store.selectCloud(CloudProviderId.OPENAI, "gpt-4.1", CloudProviderId.OPENAI.defaultBaseUrl)

            val active = store.state.value.activeSelection as ActiveModelSelection.Cloud
            assertEquals(CloudProviderId.OPENAI, active.provider)
            assertEquals("gpt-4.1", active.modelId)
            assertEquals(secretKey, store.getApiKey(CloudProviderId.OPENAI))

            // Encrypted file on disk must not contain plaintext secret
            val keyFile = File(context.noBackupFilesDir, "cloud_credentials_v1.bin")
            assertTrue(keyFile.exists())
            assertFalse(keyFile.readText(Charsets.ISO_8859_1).contains(secretKey))

            // Deleting active provider key automatically falls back to Local mode
            store.deleteApiKey(CloudProviderId.OPENAI)
            assertEquals(ActiveModelSelection.Local, store.state.value.activeSelection)
            assertNull(store.getApiKey(CloudProviderId.OPENAI))
            assertTrue(store.state.value.providerState(CloudProviderId.ANTHROPIC).hasApiKey)
        } finally {
            store.clearAll()
        }
    }

    @Test
    fun cloudLlmClientBuildsNativeWebSearchPayloadsAndRedactsKeys() {
        val openAiWeb = CloudLlmClient.buildOpenAiResponsesPayload(
            CloudChatRequest(
                provider = CloudProviderId.OPENAI,
                modelId = "gpt-4.1",
                baseUrl = CloudProviderId.OPENAI.defaultBaseUrl,
                apiKey = "sk-test-secret",
                systemPrompt = "Be helpful",
                history = listOf(ChatTurn("user", "Hi"), ChatTurn("assistant", "Hello")),
                userMessage = "Latest Android version?",
                enableWebSearch = true
            )
        )
        assertEquals("web_search", openAiWeb.getJSONArray("tools").getJSONObject(0).getString("type"))
        assertTrue(openAiWeb.has("temperature"))

        val openAiReasoning = CloudLlmClient.buildOpenAiResponsesPayload(
            CloudChatRequest(
                provider = CloudProviderId.OPENAI,
                modelId = "o4-mini",
                baseUrl = CloudProviderId.OPENAI.defaultBaseUrl,
                apiKey = "sk-test-secret",
                systemPrompt = "",
                history = emptyList(),
                userMessage = "Solve this",
                enableWebSearch = false
            )
        )
        assertFalse(openAiReasoning.has("tools"))
        assertFalse(openAiReasoning.has("temperature"))

        val anthropic = CloudLlmClient.buildAnthropicPayload(
            CloudChatRequest(
                provider = CloudProviderId.ANTHROPIC,
                modelId = "claude-sonnet-4-20250514",
                baseUrl = CloudProviderId.ANTHROPIC.defaultBaseUrl,
                apiKey = "sk-ant-test",
                systemPrompt = "Sys",
                history = listOf(ChatTurn("user", "A"), ChatTurn("user", "B")),
                userMessage = "Question",
                enableWebSearch = true
            )
        )
        assertEquals("web_search_20250305", anthropic.getJSONArray("tools").getJSONObject(0).getString("type"))
        assertEquals(1, anthropic.getJSONArray("messages").length())

        val gemini = CloudLlmClient.buildGeminiPayload(
            CloudChatRequest(
                provider = CloudProviderId.GEMINI,
                modelId = "gemini-2.5-flash",
                baseUrl = CloudProviderId.GEMINI.defaultBaseUrl,
                apiKey = "AIzaTest1234567890",
                systemPrompt = "Sys",
                history = emptyList(),
                userMessage = "Check news",
                enableWebSearch = true
            )
        )
        assertTrue(gemini.getJSONArray("tools").getJSONObject(0).has("google_search"))

        val openRouter = CloudLlmClient.buildOpenAiCompatiblePayload(
            CloudChatRequest(
                provider = CloudProviderId.OPENROUTER,
                modelId = "openai/gpt-4.1-mini",
                baseUrl = CloudProviderId.OPENROUTER.defaultBaseUrl,
                apiKey = "sk-or-test",
                systemPrompt = "",
                history = emptyList(),
                userMessage = "Hello",
                enableWebSearch = true
            )
        )
        assertEquals("web", openRouter.getJSONArray("plugins").getJSONObject(0).getString("id"))

        val geminiModels = CloudLlmClient.parseModelsList(
            CloudProviderId.GEMINI,
            """{"models":[{"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]},{"name":"models/embedding-001","supportedGenerationMethods":["embedContent"]}]}"""
        )
        assertEquals(listOf("gemini-2.5-flash"), geminiModels)

        val secret = "sk-supersecret12345"
        val scrubbed = CloudLlmClient.sanitizeError("Failed auth with $secret", secret)
        assertFalse(scrubbed.contains(secret))
    }

    @Test
    fun connectedAppStatusDoesNotAdvertiseCloudInference(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val store = CloudCredentialsStore.get(context)
        store.clearAll()
        try {
            val repo = AiCoreRepository(context, db, EngineManager(context), SettingsPreferencesRepository(context))
            repo.awaitModelInitialization()
            val access = LocalAiAccess(context, repo)
            store.saveProviderConfig(CloudProviderId.GEMINI, "AIzaSyValidKey12345", "gemini-2.5-flash", "")
            store.selectCloud(CloudProviderId.GEMINI, "gemini-2.5-flash", CloudProviderId.GEMINI.defaultBaseUrl)
            assertNotNull(store.activeCloudConfig())

            val after = access.status()
            assertEquals("", after.getString("active_model"))
            assertNotEquals("READY", after.getString("status"))
            assertFalse(after.getBoolean("model_loaded"))
            assertFalse(after.getBoolean("supports_vision"))
            assertTrue(after.getBoolean("supports_model_preparation"))
            assertNotEquals("CLOUD", after.getString("intelligence_engine"))
        } finally {
            store.clearAll()
            db.close()
        }
    }

    @Test
    fun endpointChangesRequireFreshCloudChatConfirmation() {
        val store = CloudCredentialsStore.get(context)
        val provider = CloudProviderId.OPENAI
        store.clearAll()
        try {
            assertFalse(store.state.value.cloudWebSearchDefault)
            store.saveProviderConfig(provider, "sk-test-secret", provider.defaultModel)
            assertNull(store.activeCloudConfig())
            assertTrue(runCatching {
                store.selectCloud(provider, provider.defaultModel, "https://not-the-selected.example/v1")
            }.isFailure)
            assertNull(store.activeCloudConfig())
            store.selectCloud(provider, provider.defaultModel, provider.defaultBaseUrl)
            assertNotNull(store.activeCloudConfig())
            val newEndpoint = "https://custom-api.example/v1"
            store.saveProviderConfig(provider, null, provider.defaultModel, newEndpoint)
            assertNull(store.activeCloudConfig())
            assertTrue(runCatching {
                store.selectCloud(provider, provider.defaultModel, provider.defaultBaseUrl)
            }.isFailure)
            store.selectCloud(provider, provider.defaultModel, newEndpoint)
            assertEquals(newEndpoint, store.activeCloudConfig()?.first?.effectiveBaseUrl)
        } finally {
            store.clearAll()
        }
    }

    @Test
    fun huggingFaceRecommendBestFilePicksOptimalQuantizationForRamBudget() {
        fun file(name: String, quant: String, ramMb: Int, sizeMb: Long) = HuggingFaceGgufFile(
            filename = name,
            downloadUrl = "https://huggingface.co/test/repo/resolve/main/$name",
            sizeBytes = sizeMb * 1024L * 1024L,
            sizeMb = sizeMb,
            sha256Oid = "a".repeat(64),
            quantization = quant,
            recommendedRamMb = ramMb,
            estimatedSpeedTokSec = 0f
        )
        val candidates = listOf(
            file("model-Q2_K.gguf", "Q2_K", 1500, 1000),
            file("model-Q4_K_M.gguf", "Q4_K_M", 2600, 1800),
            file("model-Q5_K_M.gguf", "Q5_K_M", 3200, 2200),
            file("model-Q8_0.gguf", "Q8_0", 4800, 3500)
        )
        assertEquals("model-Q4_K_M.gguf", HuggingFaceCatalog.recommendBestFile(candidates, 3600L)?.filename)
        assertEquals("model-Q2_K.gguf", HuggingFaceCatalog.recommendBestFile(candidates, 1000L)?.filename)
    }

    @Test
    fun providersExposeApiKeyLinksAndLatestModelPresets() {
        for (provider in CloudProviderId.entries) {
            if (!provider.requiresCustomUrl) {
                assertTrue("${provider.name} must have a public HTTPS apiKeyUrl", GroundingPolicy.publicHttpsUrl(provider.apiKeyUrl))
                assertTrue("${provider.name} must include defaultModel in presetModels", provider.defaultModel in provider.presetModels)
            }
        }

        val gpt6Payload = CloudLlmClient.buildOpenAiResponsesPayload(
            CloudChatRequest(
                provider = CloudProviderId.OPENAI,
                modelId = "gpt-6.2-sol",
                baseUrl = CloudProviderId.OPENAI.defaultBaseUrl,
                apiKey = "sk-test-secret",
                systemPrompt = "",
                history = emptyList(),
                userMessage = "Hello",
                enableWebSearch = false
            )
        )
        assertFalse(gpt6Payload.has("temperature"))

        val stateWithFetched = CloudProviderState(
            provider = CloudProviderId.OPENAI,
            hasApiKey = true,
            selectedModel = "gpt-6.2-sol",
            fetchedModels = listOf("gpt-6.2-astra", "gpt-6.1-terra")
        )
        assertEquals(
            listOf("gpt-6.2-sol", "gpt-6.2-astra", "gpt-6.1-terra", "gpt-6-luna", "gpt-5"),
            stateWithFetched.availableModels
        )
    }

    @Test
    fun retiredModelsMigrateAutomaticallyAndLiveListsRankNewestFirst() {
        val store = CloudCredentialsStore.get(context)
        store.clearAll()
        try {
            store.saveProviderConfig(CloudProviderId.DEEPSEEK, "sk-ds-secret-1234", "deepseek-chat", "")
            store.selectCloud(CloudProviderId.DEEPSEEK, "deepseek-chat", CloudProviderId.DEEPSEEK.defaultBaseUrl)

            // Simulate persisted retired legacy values in SharedPreferences before reloading state
            val prefs = context.getSharedPreferences("bi_cloud_settings", Context.MODE_PRIVATE)
            prefs.edit()
                .putString("model_DEEPSEEK", "deepseek-chat")
                .putString("active_model", "deepseek-chat")
                .putString("model_XAI", "grok-2-vision-1212")
                .commit()

            // Force store re-read through save/status update
            store.setProviderStatus(CloudProviderId.DEEPSEEK, "Loaded")
            val state = store.state.value
            assertEquals("deepseek-flash", state.providerState(CloudProviderId.DEEPSEEK).selectedModel)
            assertEquals("deepseek-flash", (state.activeSelection as ActiveModelSelection.Cloud).modelId)
            assertEquals("grok-4.7", state.providerState(CloudProviderId.XAI).selectedModel)

            val parsedOpenAi = CloudLlmClient.parseModelsList(
                CloudProviderId.OPENAI,
                """{"data":[
                    {"id":"text-embedding-3-large","created":1700000000},
                    {"id":"gpt-4o","created":1715000000},
                    {"id":"gpt-6.2-sol-2026-10-01","created":1790000000},
                    {"id":"gpt-6.2-sol","created":1790000000},
                    {"id":"dall-e-3","created":1700000000}
                ]}"""
            )
            assertEquals(listOf("gpt-6.2-sol", "gpt-6.2-sol-2026-10-01", "gpt-4o"), parsedOpenAi)

            val parsedGemini = CloudLlmClient.parseModelsList(
                CloudProviderId.GEMINI,
                """{"models":[
                    {"name":"models/gemini-1.5-pro","supportedGenerationMethods":["generateContent"]},
                    {"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]},
                    {"name":"models/gemini-4-neon","supportedGenerationMethods":["generateContent"]},
                    {"name":"models/gemini-embedding-2","supportedGenerationMethods":["embedContent"]}
                ]}"""
            )
            assertEquals(listOf("gemini-4-neon", "gemini-2.5-flash"), parsedGemini)
        } finally {
            store.clearAll()
        }
    }

    @Test
    fun perAppCloudAssignmentRoutesAssignedAppRequiresConsentAndHasNoSilentFallback(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val store = CloudCredentialsStore.get(context)
        store.clearAll()
        try {
            val repo = AiCoreRepository(context, db, EngineManager(context), SettingsPreferencesRepository(context))
            repo.awaitModelInitialization()
            val access = LocalAiAccess(context, repo)
            val appA = context.packageName
            val appB = "com.betterintelligence.otherapp"

            store.saveProviderConfig(CloudProviderId.GEMINI, "AIzaSyValidKey99999", "gemini-4-neon", "")
            assertTrue(
                runCatching {
                    store.assignClientCloud(appA, CloudProviderId.GEMINI, "https://wrong.example/v1")
                }.isFailure
            )

            // Assigning cloud to appB must NOT affect appA (or any unassigned app)
            store.assignClientCloud(appB, CloudProviderId.GEMINI, CloudProviderId.GEMINI.defaultBaseUrl)
            assertNotNull(repo.assignedClientCloud(appB))
            assertNull(repo.assignedClientCloud(appA))
            assertNotEquals("CLOUD", access.status().getString("intelligence_engine"))

            // Explicitly assigning cloud to appA enables CLOUD status ONLY for appA
            store.assignClientCloud(appA, CloudProviderId.GEMINI, CloudProviderId.GEMINI.defaultBaseUrl)
            val assignedStatus = access.status()
            assertEquals("READY", assignedStatus.getString("status"))
            assertEquals("CLOUD", assignedStatus.getString("intelligence_engine"))
            assertTrue(assignedStatus.getBoolean("model_loaded"))
            assertFalse(assignedStatus.getBoolean("supports_model_preparation"))
            assertEquals("Gemini · gemini-4-neon", assignedStatus.getString("active_model"))

            // Changing the provider endpoint revokes per-app consent and reverts to local
            store.saveProviderConfig(CloudProviderId.GEMINI, null, "gemini-4-neon", "https://custom-gemini.example/v1")
            assertNull(repo.assignedClientCloud(appA))
            assertNull(repo.assignedClientCloud(appB))
            assertNotEquals("CLOUD", access.status().getString("intelligence_engine"))

            // Re-assigning and then deleting the API key also clears per-app assignments
            store.assignClientCloud(appA, CloudProviderId.GEMINI, "https://custom-gemini.example/v1")
            assertNotNull(store.clientCloudConfig(appA))
            store.deleteApiKey(CloudProviderId.GEMINI)
            assertNull(store.clientCloudConfig(appA))
            assertNotEquals("CLOUD", access.status().getString("intelligence_engine"))

            // Blocking / removing / revoking an enrolled app policy clears its cloud assignment,
            // and prepareClientFallbackInference never falls back silently without fallbackModelId
            store.saveProviderConfig(CloudProviderId.OPENAI, "sk-test-12345678", "gpt-6.2-sol", "")
            val extPkg = "com.betterintelligence.client.writer"
            val extPolicy = ClientAppPolicyEntity(
                packageName = extPkg,
                appName = "Writer",
                isWhitelisted = true,
                allowInference = true,
                allowStructuredJson = true,
                fallbackModelId = null,
            )
            db.clientPolicyDao().insertOrUpdatePolicy(extPolicy)
            store.assignClientCloud(extPkg, CloudProviderId.OPENAI, CloudProviderId.OPENAI.defaultBaseUrl)
            assertNotNull(repo.assignedClientCloud(extPkg))

            // Insert an installed local model, verify NO silent fallback when fallbackModelId == null
            val localId = db.modelDao().insertModel(
                ModelEntity(
                    name = "Local Test",
                    filename = "local-test.gguf",
                    architecture = "qwen3",
                    quantization = "Q4_K_M",
                    parameterCount = "1B",
                    contextLength = 2048,
                    fileSizeMb = 500,
                    ramRequiredMb = 800,
                    isInstalled = true,
                    isActive = false,
                    isCustom = false,
                    description = "Test installed model",
                    localFilePath = "/nonexistent/local-test.gguf",
                )
            )
            assertNull(repo.prepareClientFallbackInference(extPkg))

            // Even if fallbackModelId points to an uninstalled model, it does not fall back to another model
            val uninstalledId = db.modelDao().insertModel(
                ModelEntity(
                    name = "Uninstalled Model",
                    filename = "uninstalled.gguf",
                    architecture = "qwen3",
                    quantization = "Q4_K_M",
                    parameterCount = "1B",
                    contextLength = 2048,
                    fileSizeMb = 500,
                    ramRequiredMb = 800,
                    isInstalled = false,
                    isActive = false,
                    isCustom = false,
                    description = "Test uninstalled model",
                )
            )
            assertNotEquals(localId, uninstalledId)
            db.clientPolicyDao().insertOrUpdatePolicy(extPolicy.copy(fallbackModelId = uninstalledId))
            assertNull(repo.prepareClientFallbackInference(extPkg))

            // Revoking policy clears cloud assignment
            repo.updatePolicy(extPolicy.copy(isWhitelisted = false))
            assertNull(repo.assignedClientCloud(extPkg))

            // Re-enrolling & blocking or deleting clears cloud assignment
            repo.updatePolicy(extPolicy)
            store.assignClientCloud(extPkg, CloudProviderId.OPENAI, CloudProviderId.OPENAI.defaultBaseUrl)
            assertNotNull(repo.assignedClientCloud(extPkg))
            repo.deletePolicy(extPkg)
            assertNull(repo.assignedClientCloud(extPkg))
        } finally {
            store.clearAll()
            db.close()
        }
    }

    @Test
    fun setSelectedModelUpdatesProviderAndActiveSelectionAndRejectsBlank() {
        val store = CloudCredentialsStore.get(context)
        store.clearAll()
        try {
            // Custom provider can set a model before URL/key are saved
            store.setSelectedModel(CloudProviderId.CUSTOM, "  my-local-llama  ")
            assertEquals("my-local-llama", store.state.value.providerState(CloudProviderId.CUSTOM).selectedModel)

            // Updating active provider's model also keeps activeSelection in sync
            store.saveProviderConfig(CloudProviderId.OPENAI, "sk-openai-secret-1234", "gpt-6.2-sol", "")
            store.selectCloud(CloudProviderId.OPENAI, "gpt-6.2-sol", CloudProviderId.OPENAI.defaultBaseUrl)
            store.setSelectedModel(CloudProviderId.OPENAI, "gpt-6.2-astra")

            val updated = store.state.value
            assertEquals("gpt-6.2-astra", updated.providerState(CloudProviderId.OPENAI).selectedModel)
            assertEquals("gpt-6.2-astra", (updated.activeSelection as ActiveModelSelection.Cloud).modelId)

            assertTrue(runCatching { store.setSelectedModel(CloudProviderId.OPENAI, "   ") }.isFailure)
        } finally {
            store.clearAll()
        }
    }
}
