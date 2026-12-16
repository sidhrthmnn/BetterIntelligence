package com.betterintelligence

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.betterintelligence.cloud.CloudProviderId
import com.betterintelligence.cloud.CloudProviderState
import com.betterintelligence.ui.components.InsetGroup
import com.betterintelligence.ui.screens.CloudProviderNavigationRow
import com.betterintelligence.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [36])
class CloudProviderBrandingTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun providerRowsRenderAndStayClickableInBothThemes() {
        val dark = mutableStateOf(true)
        var opened: CloudProviderId? = null
        compose.setContent {
            MyApplicationTheme(darkTheme = dark.value) {
                Surface {
                    Column(Modifier.fillMaxWidth()) {
                        InsetGroup {
                            CloudProviderId.entries.forEach { provider ->
                                CloudProviderNavigationRow(
                                    state = CloudProviderState(provider = provider, selectedModel = provider.defaultModel),
                                    onClick = { opened = provider },
                                )
                            }
                        }
                    }
                }
            }
        }
        for (theme in listOf("amoled", "light")) {
            compose.runOnIdle { dark.value = theme == "amoled" }
            CloudProviderId.entries.forEach { provider ->
                compose.onNodeWithTag("cloud_provider_" + provider.name)
                    .assertIsDisplayed()
                    .performClick()
                compose.runOnIdle { assertEquals(provider, opened) }
            }
            compose.onRoot().captureRoboImage(filePath = "build/reports/provider-branding/" + theme + ".png")
        }
    }
}
