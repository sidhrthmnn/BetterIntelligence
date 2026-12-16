package com.betterintelligence

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.betterintelligence.ui.AppTab
import com.betterintelligence.ui.screens.ConversationDrawerBottomBar
import com.betterintelligence.ui.screens.ConversationDrawerTopNav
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
class ConversationDrawerFooterTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun drawerTopNavAndFloatingBottomBarRouteCleanlyWithAccessibleLabels() {
        val selected = mutableStateOf(AppTab.CHAT)
        val searchOpen = mutableStateOf(false)
        var newChatClicks = 0

        compose.setContent {
            MyApplicationTheme {
                Column(Modifier.width(260.dp)) {
                    ConversationDrawerTopNav(
                        selected = selected.value,
                        onSelect = { selected.value = it },
                    )
                    Spacer(Modifier.height(16.dp))
                    ConversationDrawerBottomBar(
                        selected = selected.value,
                        searchOpen = searchOpen.value,
                        onNewChat = { newChatClicks++ },
                        onToggleSearch = { searchOpen.value = !searchOpen.value },
                        onOpenSettings = { selected.value = AppTab.SETTINGS },
                    )
                }
            }
        }

        for ((tab, label) in listOf(
            AppTab.CHAT to "Home",
            AppTab.MODELS to "Models",
            AppTab.CONNECT to "Connected apps",
        )) {
            compose.onNodeWithText(label).assertIsDisplayed()
            compose.onNode(hasTestTag("nav_" + tab.name) and hasContentDescription(label))
                .assertIsDisplayed()
                .performClick()
                .assertIsSelected()
            compose.runOnIdle { assertEquals(tab, selected.value) }
        }

        compose.onNodeWithText("New").assertIsDisplayed()
        compose.onNode(hasTestTag("new_chat") and hasContentDescription("New chat"))
            .assertIsDisplayed()
            .performClick()
        compose.runOnIdle { assertEquals(1, newChatClicks) }

        compose.onNodeWithTag("drawer_search_btn").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(searchOpen.value) }

        compose.onNode(hasTestTag("nav_SETTINGS") and hasContentDescription("Settings"))
            .assertIsDisplayed()
            .performClick()
            .assertIsSelected()
        compose.runOnIdle { assertEquals(AppTab.SETTINGS, selected.value) }
    }
}
