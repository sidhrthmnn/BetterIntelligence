package com.betterintelligence

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.betterintelligence.cloud.CloudProviderId
import com.betterintelligence.ui.screens.ChatComposerBar
import com.betterintelligence.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatComposerUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun modelDetailsAppearBelowInputOnlyWhenFocusedOrNonEmpty() {
        val draft = mutableStateOf("")
        var switcherClicks = 0
        var sendClicks = 0

        compose.setContent {
            val focus = LocalFocusManager.current
            MyApplicationTheme {
                Surface {
                    Column(Modifier.width(360.dp)) {
                        TextButton(
                            onClick = { focus.clearFocus(force = true) },
                            modifier = Modifier.testTag("clear_focus_btn"),
                        ) {
                            Text("Blur")
                        }
                        ChatComposerBar(
                            draft = draft.value,
                            onDraftChange = { draft.value = it },
                            busy = false,
                            readingAttachment = false,
                            isEditing = false,
                            attachment = null,
                            onCancelEdit = {},
                            onPreviewAttachment = {},
                            vision = true,
                            isCloud = true,
                            cloudSupportsWebSearch = true,
                            cloudWebSearch = false,
                            cloudProvider = CloudProviderId.OPENAI,
                            modelName = "gpt-5.4",
                            modelDetail = "OpenAI",
                            hasLocalModel = true,
                            isModelLoaded = false,
                            isModelBusy = false,
                            voiceAvailable = false,
                            voiceListening = false,
                            onToggleVoice = {},
                            onToggleWebSearch = {},
                            onOpenSwitcher = { switcherClicks++ },
                            attachDocument = {},
                            attachImage = {},
                            onStop = {},
                            onSend = { sendClicks++ },
                        )
                    }
                }
            }
        }

        // Unfocused & empty: compact 1-row pill, no model details row yet.
        compose.onNodeWithTag("chat_input").assertIsDisplayed()
        compose.onNodeWithTag("chat_attach_btn").assertIsDisplayed()
        compose.onNodeWithTag("chat_model_pill").assertDoesNotExist()
        compose.onNodeWithTag("chat_send").assertDoesNotExist()

        // Focusing the text field reveals inline model details below it.
        compose.onNodeWithTag("chat_input").performClick()
        compose.onNodeWithTag("chat_model_pill").assertIsDisplayed()
        compose.onNodeWithText("gpt-5.4").assertIsDisplayed()
        compose.onNodeWithText("OpenAI").assertIsDisplayed()
        compose.onNodeWithTag("chat_send").assertIsDisplayed()

        // Tapping inline model details opens the model switcher.
        compose.onNodeWithTag("chat_model_pill").performClick()
        compose.runOnIdle { assertEquals(1, switcherClicks) }

        // Typing text keeps the expanded bar visible and enables send.
        compose.onNodeWithTag("chat_input").performTextInput("Summarize this spec")
        compose.onNodeWithTag("chat_model_pill").assertIsDisplayed()
        compose.onNodeWithTag("chat_send").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, sendClicks) }

        // Clearing text & clearing focus collapses back to the 1-row pill.
        compose.runOnIdle { draft.value = "" }
        compose.onNodeWithTag("clear_focus_btn").performClick()
        compose.onNodeWithTag("chat_model_pill").assertDoesNotExist()
        compose.onNodeWithTag("chat_send").assertDoesNotExist()
    }
}
