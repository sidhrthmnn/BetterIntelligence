package com.betterintelligence

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.betterintelligence.chat.ChatActivity
import com.betterintelligence.data.ChatMessageEntity
import com.betterintelligence.grounding.EvidenceSource
import com.betterintelligence.grounding.GroundingResult
import com.betterintelligence.ui.components.AnswerCard
import com.betterintelligence.ui.components.ChatMarkdown
import com.betterintelligence.ui.components.MarkdownBlock
import com.betterintelligence.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AnswerCardFormattingTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun markdownTablesAndCodeFencesKeepStructure() {
        val input = """
            Leading summary sentence [1].

            | Engine | Backend | Speed |
            | :--- | --- | ---: |
            | llama.cpp | Vulkan | 12 t/s |
            | LiteRT | NPU | 18 t/s |

            ```kotlin
            fun answer(): Int = 42
            ```
        """.trimIndent()

        val blocks = ChatMarkdown.parse(input)
        assertTrue(blocks.any { it is MarkdownBlock.Table })
        assertTrue(blocks.any { it is MarkdownBlock.Code && it.language == "kotlin" })
        val table = blocks.filterIsInstance<MarkdownBlock.Table>().single()
        assertEquals(listOf("Engine", "Backend", "Speed"), table.rows[0])
        assertEquals(3, table.rows.size)
        assertEquals(listOf("LiteRT", "NPU", "18 t/s"), table.rows[2])

        val parsedRow = ChatMarkdown.parseStructuredPipeRow(
            "Category: UI | Type: Platform | Name: Adaptive cards display clean sections across Light and Dark themes."
        )
        assertNotNull(parsedRow)
        assertEquals(2, parsedRow!!.first.size)
        assertEquals("Category" to "UI", parsedRow.first[0])
        assertTrue(parsedRow.second.contains("Adaptive cards display clean sections"))

        assertNull(ChatMarkdown.parseStructuredPipeRow("Plain sentence without metadata pipes."))
    }

    @Test
    fun groundedAnswerCardRendersBadgesCardsAndClickableSources() {
        val sources = listOf(
            EvidenceSource(
                id = 1,
                title = "Android Developers Overview",
                url = "https://developer.android.com/overview",
                excerpt = "Android 17 introduces adaptive UI refinements and developer APIs.",
                retrievedAt = 1000L,
                kind = "CLOUD_WEB"
            ),
            EvidenceSource(
                id = 2,
                title = "Developer Blog Update",
                url = "https://example.org/post",
                excerpt = "Summary of platform improvements.",
                retrievedAt = 1000L,
                kind = "CLOUD_WEB"
            )
        )
        val message = ChatMessageEntity(
            id = 10L,
            role = "assistant",
            content = """
                Android 17 focuses on adaptive layout polish [1].

                ## Highlights
                Category: UI | Type: Platform | Name: Adaptive answer cards keep answers tidy and readable on phones [1, 2].

                ```kotlin
                fun greet() = "hi"
                ```
            """.trimIndent(),
            modelName = "OpenAI · gpt-4.1",
            sourcesJson = GroundingResult(status = "CLOUD_WEB", sources = sources).json(),
            groundingStatus = "CLOUD_WEB",
            messageState = "COMPLETE"
        )

        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    AnswerCard(
                        message = message,
                        live = null,
                        latest = true,
                        regenerate = {},
                        continueAnswer = {},
                        speak = null
                    )
                }
            }
        }

        compose.onNodeWithTag("chat_answer_card").assertIsDisplayed()
        compose.onNodeWithTag("answer_status_badge").assertIsDisplayed()
        compose.onNodeWithText("Cloud · Web search").assertIsDisplayed()
        compose.onNodeWithTag("bi_chat_avatar").assertIsDisplayed()
        compose.onNodeWithText("KOTLIN").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("source_cards_strip").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("source_preview_card_1").assertIsDisplayed()
        compose.onNodeWithTag("source_preview_card_2").assertIsDisplayed()
        compose.onNodeWithTag("answer_sources").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("answer_actions").performScrollTo().assertIsDisplayed()

        compose.onNodeWithTag("source_preview_card_2").performScrollTo().performClick()
        compose.onNodeWithText("Open source").assertIsDisplayed()
        compose.onNodeWithText("Cloud search citation. Check the original website.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Close").performClick()
    }

    @Test
    fun streamingAndLocalCardsShowAppropriateChrome() {
        val streamingMsg = ChatMessageEntity(id = 11L, role = "assistant", content = "", messageState = "STREAMING")
        val live = ChatActivity(phase = "Preparing your answer…", text = "## Step\n```python\nprint(1)", messageId = 11L)

        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                AnswerCard(
                    message = streamingMsg,
                    live = live,
                    latest = true,
                    regenerate = {},
                    continueAnswer = {},
                    speak = null
                )
            }
        }

        compose.onNodeWithTag("chat_answer_card").assertIsDisplayed()
        compose.onNodeWithText("Preparing your answer…").assertIsDisplayed()
        compose.onNodeWithText("PYTHON").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithTag("answer_actions").fetchSemanticsNodes().size)
    }

    @Test
    fun localAnswerCardShowsOnDeviceBadgeWithoutSourceStrip() {
        val localMsg = ChatMessageEntity(
            id = 12L,
            role = "assistant",
            content = "1. First do this\n2. Then do that",
            modelName = "BI One 1.0",
            groundingStatus = "LOCAL",
            messageState = "COMPLETE"
        )

        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                AnswerCard(
                    message = localMsg,
                    live = null,
                    latest = true,
                    regenerate = {},
                    continueAnswer = {},
                    speak = null
                )
            }
        }

        compose.onNodeWithTag("chat_answer_card").assertIsDisplayed()
        compose.onNodeWithText("On-device").assertIsDisplayed()
        compose.onNodeWithTag("answer_actions").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithTag("source_cards_strip").fetchSemanticsNodes().size)
    }

    @Test
    fun cloudAnswerWithoutWebSourcesShowsCloudBadgeCleanly() {
        val message = ChatMessageEntity(
            id = 13L,
            role = "assistant",
            content = "Here is a concise explanation.",
            modelName = "Anthropic · claude-sonnet-4-20250514",
            groundingStatus = "CLOUD",
            sourcesJson = "[]"
        )
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                AnswerCard(message, null, true, false, {}, {}, null)
            }
        }
        compose.onNodeWithText("Cloud").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithTag("source_cards_strip").fetchSemanticsNodes().size)
    }
}
