package com.betterintelligence

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.betterintelligence.data.AppearanceMode
import com.betterintelligence.ui.screens.AppearanceOptions
import com.betterintelligence.ui.theme.MyApplicationTheme
import com.betterintelligence.ui.theme.SlateLightBg
import com.betterintelligence.ui.theme.chatColors
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppearanceModeTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun resolvesOldDarkToAmoledButPreservesLight() {
        assertEquals(AppearanceMode.AMOLED, AppearanceMode.fromStorage("DARK", "false"))
        assertEquals(AppearanceMode.AMOLED, AppearanceMode.fromStorage("AMOLED", null))
        assertEquals(AppearanceMode.AMOLED, AppearanceMode.fromStorage(null, "true"))
        assertEquals(AppearanceMode.AMOLED, AppearanceMode.fromStorage(null, null))
        assertEquals(AppearanceMode.LIGHT, AppearanceMode.fromStorage("LIGHT", "true"))
        assertEquals(AppearanceMode.LIGHT, AppearanceMode.fromStorage(null, "false"))
    }

    @Test
    fun appearanceShowsOnlyLightAndAmoledAndBothSetTheCanvas() {
        val selected = mutableStateOf(AppearanceMode.AMOLED)
        var materialCanvas = Color.Unspecified
        var chatCanvas = Color.Unspecified
        compose.setContent {
            MyApplicationTheme(darkTheme = selected.value == AppearanceMode.AMOLED) {
                val background = MaterialTheme.colorScheme.background
                val chatBackground = chatColors().background
                SideEffect {
                    materialCanvas = background
                    chatCanvas = chatBackground
                }
                AppearanceOptions(selected.value) { selected.value = it }
            }
        }
        compose.onNodeWithTag("appearance_DARK").assertDoesNotExist()
        compose.onNodeWithTag("appearance_AMOLED").assertIsDisplayed().assertIsSelected()
        compose.runOnIdle {
            assertEquals(Color.Black, materialCanvas)
            assertEquals(Color.Black, chatCanvas)
        }
        compose.onNodeWithTag("appearance_LIGHT").assertIsDisplayed().performClick().assertIsSelected()
        compose.runOnIdle {
            assertEquals(SlateLightBg, materialCanvas)
            assertEquals(SlateLightBg, chatCanvas)
        }
        compose.onNodeWithTag("appearance_AMOLED").performClick().assertIsSelected()
        compose.runOnIdle { assertEquals(Color.Black, materialCanvas) }
    }
}
