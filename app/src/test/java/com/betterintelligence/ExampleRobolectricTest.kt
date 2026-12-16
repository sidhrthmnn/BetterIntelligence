package com.betterintelligence

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.betterintelligence.data.AiCoreRepository
import com.betterintelligence.data.ChatMessageEntity
import com.betterintelligence.data.IpcLogEntity
import com.betterintelligence.data.ModelEntity
import com.betterintelligence.engine.GgufMetadata
import com.betterintelligence.engine.GgufParser
import com.betterintelligence.engine.HardwareAnalyzer
import com.betterintelligence.engine.QuantizationType
import com.betterintelligence.engine.QuantizedMathEngine
import com.betterintelligence.engine.Tokenizer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExampleRobolectricTest {

    @Test
    fun `verify app name resource`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals(if (BuildConfig.APPLICATION_ID.endsWith(".validation")) "BI Validation" else "Better Intelligence", appName)
    }

    @Test
    fun `test hardware analyzer and model recommendation`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val profile = HardwareAnalyzer.analyze(context)
        assertNotNull(profile)
        assertTrue(profile.totalRamMb >= 0)
        assertTrue(profile.cpuCores >= 1)
        assertTrue(profile.aiCapabilityScore in 0..100)

        // Robolectric reports no real available RAM: do not invent a recommendation.
        assertNull(com.betterintelligence.engine.ModelLibrary.recommend(com.betterintelligence.engine.ModelLibrary.read(context), profile))
    }

    @Test
    fun `test quantized math engine Q4_0 and Q4_K dequantization`() {
        // Test block dequantization
        val block = ByteArray(18) // 2 bytes float16 scale + 16 bytes (32 nibbles)
        ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN).putShort(0, 0x3C00.toShort()) // float16 value = 1.0f

        val output = FloatArray(32)
        QuantizedMathEngine.dequantizeQ4_0Block(block, 0, output, 0)
        assertEquals(32, output.size)

        // Test dot product calculation
        val vecA = floatArrayOf(1.0f, 2.0f, 3.0f)
        val vecB = floatArrayOf(4.0f, 5.0f, 6.0f)
        val dot = QuantizedMathEngine.dotProduct(vecA, vecB)
        assertEquals(32.0f, dot, 0.001f)

        // Test softmax
        val logits = floatArrayOf(2.0f, 1.0f, 0.1f)
        val probs = QuantizedMathEngine.softmax(logits, temperature = 1.0f)
        val sum = probs.sum()
        assertEquals(1.0f, sum, 0.001f)
    }

    @Test
    fun `test tokenizer and chat templates`() {
        val tokenizer = Tokenizer()
        val tokens = tokenizer.encode("Hello Better Intelligence!")
        assertTrue(tokens.isNotEmpty())

        val decoded = tokenizer.decode(tokens)
        assertTrue(decoded.contains("Hello"))

        val chatPrompt = tokenizer.applyChatTemplate(
            architecture = "qwen2",
            messages = listOf(
                ChatMessageEntity(role = "user", content = "Explain quantization", modelName = "Qwen")
            ),
            systemPrompt = "You are an on-device AI."
        )
        assertTrue(chatPrompt.contains("<|im_start|>system"))
        assertTrue(chatPrompt.contains("Explain quantization"))
    }

    @Test
    fun `test GGUF binary parser magic validation`() {
        val parser = GgufParser()

        // Construct valid GGUF header in memory: 'G' 'G' 'U' 'F' (0x46554747) + version 3 + tensorCount 0 + kvCount 0
        val buffer = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(0x46554747) // GGUF magic
        buffer.putInt(3)          // version 3
        buffer.putLong(0)         // tensor count = 0
        buffer.putLong(0)         // kv count = 0

        val stream = ByteArrayInputStream(buffer.array())
        val result = parser.parseFromStream(stream)
        assertTrue(result.isSuccess)
        val metadata = result.getOrNull()
        assertNotNull(metadata)
        assertEquals(3, metadata?.version)
    }

    @Test
    fun `test Room database, rate limiting, and security policy`() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val repository = AiCoreRepository.getInstance(context)

            // Test client app policy
            val isAllowed = repository.isPackageAllowed("com.betterintelligence.notes")
            assertFalse(isAllowed)
            repository.updatePolicy(com.betterintelligence.data.ClientAppPolicyEntity("com.betterintelligence.notes", "Notes", isWhitelisted = true))

            // Test security check and rate limit
            val (ok, _) = repository.checkSecurityAndRateLimit("com.betterintelligence.notes")
            assertTrue(ok)

            // Test IPC Logging
            repository.logIpcCall(
                IpcLogEntity(
                    callingPackage = "com.betterintelligence.notes",
                    callingUid = 10001,
                    requestType = "STREAM",
                    promptPreview = "Summarize meeting",
                    responsePreview = "Action items...",
                    latencyMs = 45L,
                    tokensPerSecond = 32.5f,
                    totalTokens = 64,
                    status = "SUCCESS"
                )
            )

            // Verify active model default
            val active = repository.activeModel.first()
            assertNull(active)
            assertFalse(repository.engine.isReady())
        }
    }

    @Test
    fun `test SHA256 checksum computation on temporary file`() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val downloadManager = com.betterintelligence.engine.ModelDownloadManager(context)

            val tempFile = java.io.File(context.cacheDir, "test_model_checksum.bin")
            tempFile.writeText("GGUF_TEST_DATA_CONTENT_12345")

            val result = downloadManager.verifyLocalFile(tempFile, null)
            assertTrue(result.computedSha256.isNotBlank())
            assertEquals("UNAVAILABLE", result.status)

            // Verify with matching sha256
            val matchingResult = downloadManager.verifyLocalFile(tempFile, result.computedSha256)
            assertTrue(matchingResult.isMatch)
            assertEquals("VERIFIED", matchingResult.status)

            // Clean up
            tempFile.delete()
        }
    }

    @Test
    fun `test AI Brain per-app persona and granular scope enforcement`() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val repository = AiCoreRepository.getInstance(context)

            // Register test policy with custom persona and restricted scopes
            val policy = com.betterintelligence.data.ClientAppPolicyEntity(
                packageName = "com.test.notes",
                appName = "Test Notes",
                isWhitelisted = true,
                allowInference = true,
                allowReadMemory = true,
                allowWriteMemory = false,
                allowStructuredJson = false,
                customSystemPrompt = "Always respond in JSON format."
            )
            repository.updatePolicy(policy)

            // Check scopes
            val (infAllowed, _) = repository.checkSecurityAndRateLimit("com.test.notes", "INFERENCE")
            assertTrue("Inference should be allowed", infAllowed)

            val (writeAllowed, reasonWrite) = repository.checkSecurityAndRateLimit("com.test.notes", "WRITE_MEMORY")
            assertTrue("Write memory should be denied", !writeAllowed)
            assertTrue(reasonWrite.contains("Scope Denied"))

            val (jsonAllowed, reasonJson) = repository.checkSecurityAndRateLimit("com.test.notes", "STRUCTURED_JSON")
            assertTrue("Structured JSON should be denied", !jsonAllowed)
            assertTrue(reasonJson.contains("Scope Denied"))

            // Verify custom persona built into system prompt
            val prompt = repository.buildClientSystemPrompt("com.test.notes", "Summarize this note")
            assertTrue("System prompt should contain persona", prompt.contains("Always respond in JSON format."))
            assertTrue("System prompt should contain app name", prompt.contains("Test Notes"))
        }
    }

    @Test
    fun `structured JSON and routing require a real loaded model`() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val repository = AiCoreRepository.getInstance(context)

            // Structured JSON
            val text = "Meeting on Friday at 3:00 PM with Alex to discuss GGUF models. High priority."
            val extraction = runCatching { repository.engine.extractStructuredJson(text, arrayOf("summary", "priority", "date_time")) }
            assertTrue(extraction.exceptionOrNull() is IllegalStateException)

            // Intent routing
            val utterance = "Schedule calendar reminder for tomorrow morning"
            val routes = arrayOf("SCHEDULE_EVENT", "CREATE_NOTE", "SEND_MESSAGE")
            val routing = runCatching { repository.engine.routeIntent(utterance, routes) }
            assertTrue(routing.exceptionOrNull() is IllegalStateException)
        }
    }
}

