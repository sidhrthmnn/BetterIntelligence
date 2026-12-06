package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.ui.AppTab
import com.example.ui.screens.ConversationDrawerFooter
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ConversationDrawerFooterTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun footerHasThreeAccessibleIconOnlyDestinations() {
        val selected = mutableStateOf(AppTab.CHAT)
        compose.setContent {
            MyApplicationTheme {
                Box(Modifier.width(232.dp)) {
                    ConversationDrawerFooter(selected.value) { selected.value = it }
                }
            }
        }
        for ((tab, label) in listOf(
            AppTab.MODELS to "Models",
            AppTab.CONNECT to "Connected apps",
            AppTab.SETTINGS to "Settings",
        )) {
            compose.onNodeWithText(label).assertDoesNotExist()
            compose.onNode(hasTestTag("nav_" + tab.name) and hasContentDescription(label))
                .assertIsDisplayed()
                .performClick()
                .assertIsSelected()
            compose.runOnIdle { assertEquals(tab, selected.value) }
        }
    }
}
