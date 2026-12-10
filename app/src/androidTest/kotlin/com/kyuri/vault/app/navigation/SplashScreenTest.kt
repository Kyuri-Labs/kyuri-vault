package com.kyuri.vault.app.navigation

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.app.R
import com.kyuri.vault.app.splash.SplashScreen
import com.kyuri.vault.app.ui.KyuriTheme
import com.kyuri.vault.app.ui.assertClickablesAreAccessible
import org.junit.Rule
import org.junit.Test

class SplashScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun splashAnnouncesLoadingToAccessibilityServices() {
        val loading = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.splash_loading)
        composeRule.setContent { KyuriTheme { SplashScreen() } }

        composeRule.onNodeWithContentDescription(loading).assertIsDisplayed()
        composeRule.assertClickablesAreAccessible(requireClickables = false)
    }
}
