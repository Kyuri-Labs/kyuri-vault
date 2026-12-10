package com.kyuri.vault.app.unrecoverable

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.KyuriTheme
import com.kyuri.vault.app.ui.TestTags
import com.kyuri.vault.app.ui.assertClickablesAreAccessible
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class UnrecoverableScreensTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun text(id: Int) = context.getString(id)

    private class Calls {
        var erase = 0
        var restore = 0
        var back = 0
        val typed = mutableListOf<String>()
    }

    private fun setIntro(calls: Calls = Calls()): Calls {
        composeRule.setContent {
            KyuriTheme { UnrecoverableScreen(onErase = { calls.erase++ }, onRestore = { calls.restore++ }) }
        }
        return calls
    }

    private fun setErase(state: UnrecoverableEraseUiState, calls: Calls = Calls()): Calls {
        composeRule.setContent {
            KyuriTheme {
                UnrecoverableEraseScreen(
                    state = state,
                    onConfirmationChange = { calls.typed += it },
                    onErase = { calls.erase++ },
                    onBack = { calls.back++ },
                )
            }
        }
        return calls
    }

    // --- Unrecoverable at start --------------------------------------------------------------------------------------

    @Test
    fun explanationShowsBothOptionsAndNoKeypad() {
        val calls = setIntro()

        composeRule.onNodeWithText(text(R.string.unrecoverable_title)).assertExists()
        composeRule.onNodeWithText(text(R.string.unrecoverable_body)).assertExists()
        composeRule.onNodeWithText(text(R.string.unrecoverable_erase_action)).assertIsEnabled().performClick()
        composeRule.onNodeWithText(text(R.string.unrecoverable_restore_action)).assertIsEnabled().performClick()
        // Exactly the two options are actionable: no keypad keys.
        assertEquals(2, composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
        composeRule.onNodeWithText("7").assertDoesNotExist()
        assertEquals(1, calls.erase)
        assertEquals(1, calls.restore)
    }

    @Test
    fun explanationShowsNoTechnicalReason() {
        setIntro()

        listOf("KEY_INVALIDATED", "KEYS_FILE_CORRUPTED", "ATTEMPTS_MAC_UNVERIFIABLE").forEach {
            composeRule.onNode(hasText(it, substring = true, ignoreCase = true)).assertDoesNotExist()
        }
    }

    @Test
    fun explanationClickablesAreAccessible() {
        setIntro()
        composeRule.assertClickablesAreAccessible()
    }

    // --- Erase ----------------------------------------------------------------------------------------------------

    @Test
    fun eraseShowsTheWarningAndADisabledButtonWithoutText() {
        setErase(UnrecoverableEraseUiState())

        composeRule.onNodeWithText(text(R.string.unrecoverable_erase_warning)).assertExists()
        composeRule.onNodeWithText(text(R.string.unrecoverable_erase_instruction)).assertExists()
        composeRule.onNodeWithText(text(R.string.unrecoverable_erase_button)).assertIsNotEnabled()
    }

    @Test
    fun eraseButtonStaysDisabledUnlessTheTextIsExact() {
        val calls = Calls()
        var state by mutableStateOf(UnrecoverableEraseUiState())
        composeRule.setContent {
            KyuriTheme {
                UnrecoverableEraseScreen(state, onConfirmationChange = {}, onErase = { calls.erase++ }, onBack = {})
            }
        }
        listOf("borrar", " BORRAR", "BORRAR ", "BORRA", "").forEach { typed ->
            state = UnrecoverableEraseUiState(confirmation = typed)
            composeRule.onNodeWithText(text(R.string.unrecoverable_erase_button)).assertIsNotEnabled().performClick()
            assertEquals("'$typed' must not erase", 0, calls.erase)
        }
    }

    @Test
    fun eraseButtonIsEnabledOnTheExactPhraseAndCallsErase() {
        val calls = setErase(UnrecoverableEraseUiState(confirmation = "BORRAR"))

        composeRule.onNodeWithText(text(R.string.unrecoverable_erase_button)).assertIsEnabled().performClick()

        assertEquals(1, calls.erase)
    }

    @Test
    fun typingReportsTheTextToTheViewModel() {
        val calls = setErase(UnrecoverableEraseUiState())

        composeRule.onNode(hasSetTextAction()).performTextInput("BORRAR")

        assertEquals(listOf("BORRAR"), calls.typed)
    }

    @Test
    fun busyStateDisablesEverythingAndShowsProgress() {
        setErase(UnrecoverableEraseUiState(confirmation = "BORRAR", busy = true))

        composeRule.onNodeWithText(text(R.string.unrecoverable_erasing)).assertIsNotEnabled()
        composeRule.onNodeWithText(text(R.string.unrecoverable_back)).assertIsNotEnabled()
        composeRule.onNodeWithTag(TestTags.ERASE_CONFIRMATION).assertIsNotEnabled()
    }

    @Test
    fun failureShowsTheErrorAndKeepsTheButtonEnabled() {
        setErase(UnrecoverableEraseUiState(confirmation = "BORRAR", failed = true))

        composeRule.onNodeWithText(text(R.string.unrecoverable_erase_error)).assertExists()
        composeRule.onNodeWithText(text(R.string.unrecoverable_erase_button)).assertIsEnabled()
    }

    @Test
    fun backActionCallsBack() {
        val calls = setErase(UnrecoverableEraseUiState())

        composeRule.onNodeWithText(text(R.string.unrecoverable_back)).performClick()

        assertEquals(1, calls.back)
    }

    @Test
    fun eraseClickablesAreAccessible() {
        setErase(UnrecoverableEraseUiState(confirmation = "BORRAR"))
        // The text field keeps its own accessible name from the label, with no contentDescription override.
        composeRule.onNode(hasSetTextAction()).assertExists()
        composeRule.assertClickablesAreAccessible()
    }

    // --- Restore not yet available --------------------------------------------------------------------------------

    @Test
    fun restoreExplainsItIsNotAvailableAndOffersBack() {
        val calls = Calls()
        composeRule.setContent { KyuriTheme { RestorePendingScreen(onBack = { calls.back++ }) } }

        composeRule.onNodeWithText(text(R.string.restore_pending_title)).assertExists()
        composeRule.onNodeWithText(text(R.string.restore_pending_body)).assertExists()
        // Nothing destructive is offered here: the only action is back.
        assertEquals(1, composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
        composeRule.onNodeWithText(text(R.string.unrecoverable_back)).performClick()
        assertEquals(1, calls.back)
    }

    @Test
    fun restoreClickablesAreAccessible() {
        composeRule.setContent { KyuriTheme { RestorePendingScreen(onBack = {}) } }
        composeRule.assertClickablesAreAccessible()
    }
}
