package com.betterintelligence

import com.betterintelligence.cloud.CloudLlmClient
import com.betterintelligence.grounding.GroundingResult
import com.betterintelligence.grounding.EvidenceSource
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlannerMediaTest {
    @Test fun generationUsesFixedOriginAndOnlyReturnsPublicLinks() = runBlocking {
        val calls = mutableListOf<String>()
        var link = "https://cdn.example.org/image.png"
        val client = CloudLlmClient(okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.isHttps && request.url.host == "api.x.ai")
            check(request.header("Authorization") == "Bearer test")
            calls += request.url.encodedPath
            val body = when (request.url.encodedPath) {
                "/v1/models" -> """{"data":[{"id":"grok-4"},{"id":"grok-imagine-image-2.0"},{"id":"grok-imagine-video-1.5"}]}"""
                "/v1/images/generations" -> """{"data":[{"url":"$link"}]}"""
                "/v1/videos/generations" -> """{"request_id":"video-1"}"""
                "/v1/videos/video-1" -> """{"status":"done","video":{"url":"$link"}}"""
                else -> error("Unexpected request")
            }
            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        assertEquals(setOf("grok-imagine-image-2.0", "grok-imagine-video-1.5"), client.creationModels("test"))
        val image = client.createMedia("grok-imagine-image-2.0", "Garden", false) { "test" }
        assertEquals(link, image)
        val stored = GroundingResult(sources = listOf(EvidenceSource(1, "Open image", image, kind = "GENERATED"))).json()
        assertEquals("GENERATED", GroundingResult.sources(stored).single().kind)
        link = "https://cdn.example.org/video.mp4"
        assertEquals(link, client.createMedia("grok-imagine-video-1.5", "Garden", true) { "test" })
        assertEquals("/v1/videos/video-1", calls.last())
        link = "http://127.0.0.1/image.png"
        assertTrue(runCatching { client.createMedia("grok-imagine-image-2.0", "Garden", false) { "test" } }.isFailure)
    }
}
