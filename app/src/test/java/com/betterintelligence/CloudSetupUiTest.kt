package com.betterintelligence

import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.betterintelligence.cloud.ActiveModelSelection
import com.betterintelligence.cloud.CloudProviderId
import com.betterintelligence.cloud.CloudProviderState
import com.betterintelligence.cloud.CloudSettingsState
import com.betterintelligence.ui.screens.CloudModelPickerContent
import com.betterintelligence.ui.screens.CloudModelsOverviewContent
import com.betterintelligence.ui.screens.CloudProviderSetupContent
import com.betterintelligence.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class CloudSetupUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun cloudModelsOverviewShowsWebSearchAndOmitsLocalModeToggle() {
        var webSearch by mutableStateOf(false)
        var opened: CloudProviderId? = null

        compose.setContent {
            MyApplicationTheme {
                Surface {
                    CloudModelsOverviewContent(
                        cloudSettings = CloudSettingsState(
                            activeSelection = ActiveModelSelection.Cloud(CloudProviderId.OPENAI, "gpt-6.2-sol"),
                            providers = CloudProviderId.entries.associateWith {
                                CloudProviderState(
                                    provider = it,
                                    hasApiKey = it == CloudProviderId.OPENAI,
                                    selectedModel = it.defaultModel,
                                )
                            },
                            cloudWebSearchDefault = webSearch,
                        ),
                        onSetWebSearch = { webSearch = it },
                        onOpenProvider = { opened = it },
                    )
                }
            }
        }

        compose.onNodeWithTag("cloud_web_search_switch").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(webSearch) }

        compose.onNodeWithTag("switch_to_local_btn").assertDoesNotExist()
        compose.onNodeWithText("Use Local").assertDoesNotExist()

        compose.onNodeWithTag("cloud_provider_OPENAI").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(CloudProviderId.OPENAI, opened) }
    }

    @Test
    fun cloudProviderSetupShowsApiKeySelectedModelRowAndChangeActionWithoutUseInChat() {
        var changedClicked = false
        var savedKey: String? = null
        var savedModel: String? = null

        compose.setContent {
            MyApplicationTheme {
                Surface {
                    CloudProviderSetupContent(
                        providerState = CloudProviderState(
                            provider = CloudProviderId.OPENAI,
                            hasApiKey = false,
                            selectedModel = "gpt-6.2-sol",
                        ),
                        isBusy = false,
                        onSaveAndConnect = { key, model, _ ->
                            savedKey = key
                            savedModel = model
                        },
                        onSaveUrl = {},
                        onTest = { _, _, _ -> },
                        onChangeModel = { changedClicked = true },
                        onDeleteKey = {},
                    )
                }
            }
        }

        compose.onNodeWithText("Use in chat").assertDoesNotExist()
        compose.onNodeWithText("gpt-6.2-sol").assertIsDisplayed()
        compose.onNodeWithTag("cloud_change_model_OPENAI").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(changedClicked) }

        compose.onNodeWithTag("cloud_key_input_OPENAI").performTextInput("sk-test-123456")
        compose.onNodeWithTag("cloud_save_OPENAI").performClick()
        compose.runOnIdle {
            assertEquals("sk-test-123456", savedKey)
            assertEquals("gpt-6.2-sol", savedModel)
        }
    }

    @Test
    fun cloudModelPickerSupportsListSelectionAndCustomModelApply() {
        var picked: String? = null

        compose.setContent {
            MyApplicationTheme {
                Surface {
                    CloudModelPickerContent(
                        providerState = CloudProviderState(
                            provider = CloudProviderId.OPENAI,
                            hasApiKey = true,
                            selectedModel = "gpt-6.2-sol",
                        ),
                        isBusy = false,
                        onSelectModel = { picked = it },
                    )
                }
            }
        }

        compose.onNodeWithTag("cloud_model_option_gpt-6.2-astra").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("gpt-6.2-astra", picked) }

        compose.onNodeWithTag("cloud_custom_model_input_OPENAI").performTextInput("gpt-custom-preview")
        compose.onNodeWithTag("cloud_custom_model_apply_OPENAI").performClick()
        compose.runOnIdle { assertEquals("gpt-custom-preview", picked) }
    }
}
