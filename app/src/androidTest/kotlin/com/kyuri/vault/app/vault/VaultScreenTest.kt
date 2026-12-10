package com.kyuri.vault.app.vault

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.KyuriTheme
import com.kyuri.vault.app.ui.assertClickablesAreAccessible
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class VaultScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun string(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test
    fun showsTheEmptyStateAndALockButtonThatCallsBack() {
        var locks = 0
        composeRule.setContent { KyuriTheme { VaultScreen(onLock = { locks++ }) } }

        composeRule.onNodeWithText(string(R.string.vault_empty_title)).assertIsDisplayed()
        composeRule.assertClickablesAreAccessible()
        composeRule.onNodeWithText(string(R.string.vault_lock_button)).assertIsDisplayed().performClick()

        assertEquals(1, locks)
    }
}
