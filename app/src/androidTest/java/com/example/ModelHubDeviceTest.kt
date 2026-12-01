package com.example

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.AiCoreRepository
import com.example.ui.AiCoreViewModel
import com.example.ui.AppTab
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ModelHubDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    @Test fun chatIsHomeAndDrawerKeepsModelAndConnectionDestinations(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName.endsWith(".validation"))
        val vm = ViewModelProvider(compose.activity)[AiCoreViewModel::class.java]
        val repo = AiCoreRepository.getInstance(context)
        val before = repo.conversations.first().size
        assertEquals(AppTab.CHAT, vm.currentTab.value)
        compose.onNodeWithTag("chat_screen").assertIsDisplayed()
        compose.onNodeWithTag("chat_input").assertIsDisplayed()
        for ((nav, page) in listOf("CONNECT" to "connect_list", "SETTINGS" to "settings_list", "MODELS" to "models_list")) {
            compose.onNodeWithTag("nav_open").performClick()
            compose.waitUntil(10_000) { runCatching { compose.onNodeWithTag("nav_$nav").assertIsDisplayed() }.isSuccess }
            compose.onNodeWithTag("nav_$nav").performClick()
            compose.onNodeWithTag(page).assertIsDisplayed()
        }
        assertEquals(before, repo.conversations.first().size)
    }
}
