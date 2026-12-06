package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.cloud.ActiveModelSelection
import com.example.cloud.CloudChatRequest
import com.example.cloud.CloudCredentialsStore
import com.example.cloud.CloudLlmClient
import com.example.cloud.CloudProviderId
import com.example.data.AiCoreRepository
import com.example.data.AppDatabase
import com.example.data.SettingsPreferencesRepository
import com.example.engine.ChatTurn
import com.example.engine.EngineManager
import com.example.engine.HuggingFaceCatalog
import com.example.engine.HuggingFaceGgufFile
import com.example.ipc.LocalAiAccess
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudModelsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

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
    fun connectedAppStatusDoesNotAdvertiseCloudInference() {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val store = CloudCredentialsStore.get(context)
        store.clearAll()
        try {
            val repo = AiCoreRepository(context, db, EngineManager(context), SettingsPreferencesRepository(context))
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
}
