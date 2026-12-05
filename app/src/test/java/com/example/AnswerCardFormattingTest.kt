package com.example

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.chat.ChatActivity
import com.example.data.ChatMessageEntity
import com.example.grounding.EvidenceSource
import com.example.grounding.GroundingResult
import com.example.grounding.ResearchLink
import com.example.ui.components.AnswerCard
import com.example.ui.components.ChatMarkdown
import com.example.ui.components.MarkdownBlock
import com.example.ui.theme.MyApplicationTheme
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
    fun markdownParsesLanguagesDividersStreamingAndPipeMetadata() {
        val md = """
            Lead summary line.
            ---
            ```kotlin
            val answer = 42
            ```
            ## Highlights
            1. First step
            2. Second step
        """.trimIndent()

        val blocks = ChatMarkdown.parse(md)
        assertTrue(blocks.any { it is MarkdownBlock.Divider })
        val code = blocks.filterIsInstance<MarkdownBlock.Code>().single()
        assertEquals("kotlin", code.language)
        assertEquals("val answer = 42", code.text)

        val sections = ChatMarkdown.sections(blocks)
        assertEquals(2, sections.size)
        assertNull(sections[0].heading)
        assertEquals("Highlights", sections[1].heading?.text)
        assertEquals(2, sections[1].blocks.size)

        val streamed = ChatMarkdown.parseStreaming("Intro\n```python\nprint('hi')")
        val streamedCode = streamed.filterIsInstance<MarkdownBlock.Code>().single()
        assertEquals("python", streamedCode.language)
        assertEquals("print('hi')", streamedCode.text)

        val parsedRow = ChatMarkdown.parseStructuredPipeRow(
            "Category: UI | Type: Feature | Name: Adaptive cards display clean sections across Light and Dark themes."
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
                kind = "WEB_PAGE"
            ),
            EvidenceSource(
                id = 2,
                title = "Blocked Publisher Snippet",
                url = "https://example.org/post",
                excerpt = "Excerpt discussing the public launch timeline.",
                retrievedAt = 1000L,
                kind = "SEARCH_EXCERPT"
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
            modelName = "SmolLM2 360M Instruct",
            sourcesJson = GroundingResult(status = "EVIDENCE_CITED", sources = sources).json(),
            groundingStatus = "EVIDENCE_CITED",
            messageState = "COMPLETE"
        )

        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    AnswerCard(
                        message = message,
                        live = null,
                        latest = true,
                        web = true,
                        regenerate = {},
                        continueAnswer = {},
                        speak = null
                    )
                }
            }
        }

        compose.onNodeWithTag("chat_answer_card").assertIsDisplayed()
        compose.onNodeWithTag("answer_status_badge").assertIsDisplayed()
        compose.onNodeWithText("Web verified").assertIsDisplayed()
        compose.onNodeWithTag("bi_chat_avatar").assertIsDisplayed()
        compose.onNodeWithText("KOTLIN").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("source_cards_strip").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("source_preview_card_1").assertIsDisplayed()
        compose.onNodeWithTag("source_preview_card_2").assertIsDisplayed()
        compose.onNodeWithText("Excerpt").assertIsDisplayed()
        compose.onNodeWithTag("answer_sources").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("answer_actions").performScrollTo().assertIsDisplayed()

        compose.onNodeWithTag("source_preview_card_2").performScrollTo().performClick()
        compose.onNodeWithText("Open source").assertIsDisplayed()
        compose.onNodeWithText("Search result excerpt. Check the original source.", substring = true).assertIsDisplayed()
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
                    web = false,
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
            modelName = "SmolLM2 360M Instruct",
            groundingStatus = "LOCAL",
            messageState = "COMPLETE"
        )

        compose.setContent {
            MyApplicationTheme(darkTheme = true, amoled = true) {
                AnswerCard(
                    message = localMsg,
                    live = null,
                    latest = true,
                    web = false,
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
    fun incompleteAnswerOpensTheSelectedLinkWithoutShowingACitationBadge() {
        val url = "https://publisher.example/orion/battery"
        val opened = mutableListOf<String>()
        val link = requireNotNull(ResearchLink.create("Orion battery capacity", url, false))
        val message = ChatMessageEntity(
            id = 13L, role = "assistant", content = "I couldn't verify the answer.",
            groundingStatus = "WEB_UNAVAILABLE", sourcesJson = GroundingResult(fallbackLink = link).json(),
        )
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides object : UriHandler {
                override fun openUri(uri: String) { opened += uri }
            }) {
                MyApplicationTheme(darkTheme = false) {
                    AnswerCard(message, null, true, true, {}, {}, null)
                }
            }
        }
        compose.onNodeWithText("Search incomplete").assertIsDisplayed()
        compose.onNodeWithText("publisher.example · Page not verified").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithTag("source_cards_strip").fetchSemanticsNodes().size)
        compose.onNodeWithTag("research_fallback_link").performClick()
        compose.runOnIdle { assertEquals(listOf(url), opened) }
    }

}
