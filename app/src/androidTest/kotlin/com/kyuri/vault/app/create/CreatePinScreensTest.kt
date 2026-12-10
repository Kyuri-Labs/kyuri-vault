package com.kyuri.vault.app.create

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.KyuriTheme
import com.kyuri.vault.app.ui.assertClickablesAreAccessible
import com.kyuri.vault.app.ui.keypad.PinPadActions
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class CreatePinScreensTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun text(id: Int) = context.getString(id)

    private val layout = listOf(7, 2, 9, 0, 5, 3, 8, 1, 6, 4)

    private class Calls {
        val digits = mutableListOf<Int>()
        var deletes = 0
        var confirms = 0
        fun actions() = PinPadActions(onDigit = { digits += it }, onDelete = { deletes++ }, onConfirm = { confirms++ })
    }

    private fun setEntry(
        step: CreateStep = CreateStep.ENTER,
        state: CreatePinUiState = CreatePinUiState(digits = layout),
        calls: Calls = Calls(),
    ): Calls {
        composeRule.setContent { KyuriTheme { CreatePinEntryScreen(step, state, calls.actions()) } }
        return calls
    }

    @Test
    fun enterStepShowsItsTitleAndSubtitleAndNoError() {
        setEntry()
        composeRule.onNodeWithText(text(R.string.create_enter_pin_title)).assertExists()
        composeRule.onNodeWithText(text(R.string.create_enter_pin_subtitle)).assertExists()
        composeRule.onNodeWithText(text(R.string.pin_error_trivial)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.pin_error_mismatch)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.pin_fixed_keypad_banner)).assertDoesNotExist()
    }

    @Test
    fun confirmStepShowsItsTitleAndSubtitle() {
        setEntry(CreateStep.CONFIRM)
        composeRule.onNodeWithText(text(R.string.create_confirm_pin_title)).assertExists()
        composeRule.onNodeWithText(text(R.string.create_confirm_pin_subtitle)).assertExists()
    }

    @Test
    fun trivialPinShowsTheMessageOnTheFirstStep() {
        setEntry(state = CreatePinUiState(digits = layout, error = CreatePinError.TRIVIAL))
        composeRule.onNodeWithText(text(R.string.create_enter_pin_title)).assertExists()
        composeRule.onNodeWithText(text(R.string.pin_error_trivial)).assertExists()
    }

    @Test
    fun mismatchShowsTheMessage() {
        setEntry(state = CreatePinUiState(digits = layout, error = CreatePinError.MISMATCH))
        composeRule.onNodeWithText(text(R.string.pin_error_mismatch)).assertExists()
    }

    @Test
    fun everyCreateFailureHasAMessage() {
        val errors = mapOf(
            CreatePinError.DEVICE_LOCKED to R.string.create_error_device_locked,
            CreatePinError.OUT_OF_MEMORY to R.string.create_error_memory,
            CreatePinError.FAILED to R.string.create_error_failed,
        )
        val current = mutableStateOf(CreatePinError.FAILED)
        composeRule.setContent {
            KyuriTheme {
                val state = CreatePinUiState(digits = layout, error = current.value)
                CreatePinEntryScreen(CreateStep.ENTER, state, Calls().actions())
            }
        }
        for ((error, message) in errors) {
            current.value = error
            composeRule.waitForIdle()
            composeRule.onNodeWithText(text(message)).assertExists()
        }
    }

    @Test
    fun theKeypadUsesTheGivenLayoutAndForwardsKeys() {
        val calls = setEntry(state = CreatePinUiState(digits = layout, enteredCount = 6))
        composeRule.onNode(hasClickAction() and hasText("7")).performClick()
        composeRule.onNode(hasContentDescription(text(R.string.pin_delete_description))).performClick()
        composeRule.onNode(hasContentDescription(text(R.string.pin_confirm_description)))
            .assertIsEnabled()
            .performClick()
        assertEquals(listOf(7), calls.digits)
        assertEquals(1, calls.deletes)
        assertEquals(1, calls.confirms)
    }

    @Test
    fun confirmIsDisabledWhileIncomplete() {
        setEntry(state = CreatePinUiState(digits = layout, enteredCount = 5))
        composeRule.onNode(hasContentDescription(text(R.string.pin_confirm_description))).assertIsNotEnabled()
    }

    @Test
    fun dotsAnnounceTheCountOnly() {
        setEntry(state = CreatePinUiState(digits = layout, enteredCount = 4))
        val expected = context.resources.getQuantityString(R.plurals.pin_dots_description, 4, 4, 6)
        composeRule.onNode(hasContentDescription(expected)).assertExists()
    }

    @Test
    fun fixedKeypadShowsTheBannerAndTheFixedOrder() {
        setEntry(state = CreatePinUiState(digits = listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0), fixedKeypad = true))
        composeRule.onNodeWithText(text(R.string.pin_fixed_keypad_banner)).assertExists()
        val labels = composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
            .map { it.config.getOrNullLabel() }
        assertEquals(
            (1..9).map { it.toString() } +
                text(R.string.pin_delete_description) + "0" + text(R.string.pin_confirm_description),
            labels,
        )
    }

    @Test
    fun theWholePadIsDisabledWhileCreating() {
        val calls = setEntry(state = CreatePinUiState(digits = layout, enteredCount = 6, busy = true))
        val keys = composeRule.onAllNodes(hasClickAction())
        for (i in 0 until keys.fetchSemanticsNodes().size) keys[i].assertIsNotEnabled().performClick()
        assertEquals(0, calls.digits.size + calls.deletes + calls.confirms)
    }

    @Test
    fun hardwareKeyboardWorksWithoutTappingTheKeypad() {
        val calls = setEntry(state = CreatePinUiState(digits = layout, enteredCount = 6))
        composeRule.waitForIdle()
        composeRule.onRoot().performKeyInput {
            pressKey(Key.Three)
            pressKey(Key.Backspace)
            pressKey(Key.Enter)
        }
        assertEquals(listOf(3), calls.digits)
        assertEquals(1, calls.deletes)
        assertEquals(1, calls.confirms)
    }

    @Test
    fun entryScreenClickablesAreAccessible() {
        setEntry(state = CreatePinUiState(digits = layout, enteredCount = 6, error = CreatePinError.MISMATCH))
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun emptyLayoutShowsNoKeypadYet() {
        setEntry(state = CreatePinUiState())
        assertEquals(0, composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
    }

    // --- warning -----------------------------------------------------------------------------------------------

    private class WarningCalls {
        var creates = 0
        val acknowledged = mutableListOf<Boolean>()
    }

    private fun setWarning(
        acknowledged: Boolean = false,
        busy: Boolean = false,
        calls: WarningCalls = WarningCalls(),
    ): WarningCalls {
        composeRule.setContent {
            KyuriTheme {
                CreateWarningScreen(
                    acknowledged = acknowledged,
                    busy = busy,
                    onAcknowledgedChange = { calls.acknowledged += it },
                    onCreate = { calls.creates++ },
                )
            }
        }
        return calls
    }

    @Test
    fun warningShowsItsTextAndThreePoints() {
        setWarning()
        for (id in listOf(
            R.string.create_warning_title, R.string.create_warning_body, R.string.create_warning_point_1,
            R.string.create_warning_point_2, R.string.create_warning_point_3, R.string.create_warning_acknowledge,
            R.string.create_warning_button,
        )) {
            composeRule.onNodeWithText(text(id)).assertExists()
        }
    }

    @Test
    fun createButtonIsDisabledUntilTheBoxIsTicked() {
        val calls = setWarning(acknowledged = false)
        composeRule.onNodeWithText(text(R.string.create_warning_button)).assertIsNotEnabled().performClick()
        assertEquals(0, calls.creates)
    }

    @Test
    fun tickingTheBoxReportsTheChange() {
        val calls = setWarning(acknowledged = false)
        composeRule.onNodeWithText(text(R.string.create_warning_acknowledge)).performClick()
        assertEquals(listOf(true), calls.acknowledged)
    }

    @Test
    fun createButtonIsEnabledOnceTicked() {
        val calls = setWarning(acknowledged = true)
        composeRule.onNodeWithText(text(R.string.create_warning_button)).assertIsEnabled().performClick()
        assertEquals(1, calls.creates)
    }

    @Test
    fun whileCreatingTheButtonShowsProgressAndEverythingIsDisabled() {
        val calls = setWarning(acknowledged = true, busy = true)
        composeRule.onNodeWithText(text(R.string.create_warning_creating)).assertIsNotEnabled().performClick()
        composeRule.onNodeWithText(text(R.string.create_warning_acknowledge)).assertIsNotEnabled()
        assertEquals(0, calls.creates)
    }

    @Test
    fun warningClickablesAreAccessible() {
        setWarning(acknowledged = true)
        composeRule.assertClickablesAreAccessible()
    }

    private fun androidx.compose.ui.semantics.SemanticsConfiguration.getOrNullLabel(): String? =
        getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)?.firstOrNull()
            ?: getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.firstOrNull()?.text
}
