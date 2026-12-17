package com.betterintelligence

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.betterintelligence.ui.screens.AssignmentCard
import com.betterintelligence.ui.screens.PlannerPermissionDialog
import com.betterintelligence.chat.PlannerModel
import com.betterintelligence.chat.Role
import com.betterintelligence.cloud.CloudProviderId
import com.betterintelligence.ui.theme.MyApplicationTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h640dp")
class PlannerUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun assignmentRequiresExplicitApproval() {
        val model = PlannerModel("id", "nvidia/nemotron:free", provider = CloudProviderId.OPENROUTER,
            endpoint = CloudProviderId.OPENROUTER.defaultBaseUrl)
        var approved = false
        var cancelled = false
        compose.setContent {
            MyApplicationTheme {
                PlannerPermissionDialog(Role.PLANNER, model, { cancelled = true }, { approved = true })
            }
        }
        compose.onNodeWithText("Allow cloud access for Planner?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertTrue(cancelled && !approved) }
        compose.onNodeWithText("Always allow").performClick()
        compose.runOnIdle { assertTrue(approved) }
    }

    @Test fun cardIsTappableAcrossTheRowAndAnnouncesSelection() {
        val selected = mutableStateOf(false)
        compose.setContent {
            MyApplicationTheme {
                AssignmentCard("Planner", "Choose a text model", Icons.Outlined.AccountTree,
                    "planner", highlight = true, selected = selected.value) { selected.value = true }
            }
        }
        compose.onNodeWithTag("planner").assertIsDisplayed().assertHasClickAction().performClick()
        compose.onNodeWithContentDescription("Assigned").assertIsDisplayed()
        assertTrue(selected.value)
    }
}
