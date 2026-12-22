package com.example

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MainActivityUiSmokeTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `navigate across all studio tabs and interact with fx file search without crashing`() {
        composeTestRule.waitForIdle()

        // 1. Sampler tab
        composeTestRule.onNodeWithTag("nav_sampler").performClick()
        composeTestRule.waitForIdle()

        // 2. Riddim tab
        composeTestRule.onNodeWithTag("nav_riddim").performClick()
        composeTestRule.waitForIdle()

        // 3. FX & Export + File Search tab
        composeTestRule.onNodeWithTag("nav_fx").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("fx_lazy_column")
            .performScrollToNode(hasTestTag("open_worklet_preview_button"))
        composeTestRule.onNodeWithTag("open_worklet_preview_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("close_worklet_dialog_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("fx_lazy_column")
            .performScrollToNode(hasTestTag("device_file_search_input"))
        composeTestRule.onNodeWithTag("device_file_search_input").performTextInput("aura")
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("fx_lazy_column")
            .performScrollToNode(hasTestTag("file_filter_html"))
        composeTestRule.onNodeWithTag("file_filter_html").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("file_filter_all").performClick()
        composeTestRule.waitForIdle()

        // 4. Return to Play tab
        composeTestRule.onNodeWithTag("nav_play").performClick()
        composeTestRule.waitForIdle()
    }
}
