package com.kyuri.vault.app.ui.keypad

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.input.key.Key
import androidx.compose.foundation.layout.Column
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.KyuriTheme
import com.kyuri.vault.app.ui.accessibleLabel
import com.kyuri.vault.app.ui.assertClickablesAreAccessible
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

private const val PAD_TAG = "pin_pad"

@OptIn(ExperimentalTestApi::class)
class PinPadTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val deleteLabel get() = context.getString(R.string.pin_delete_description)
    private val confirmLabel get() = context.getString(R.string.pin_confirm_description)

    private val shuffled = listOf(7, 2, 9, 0, 5, 3, 8, 1, 6, 4)
    private val fixed = listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0)

    private class Calls {
        val digits = mutableListOf<Int>()
        var deletes = 0
        var confirms = 0
        var interactions = 0

        fun actions() = PinPadActions(
            onDigit = { digits += it },
            onDelete = { deletes++ },
            onConfirm = { confirms++ },
            onInteraction = { interactions++ },
        )
    }

    private fun setPad(
        digits: List<Int> = shuffled,
        count: Int = 0,
        enabled: Boolean = true,
        calls: Calls = Calls(),
        focusRequester: FocusRequester? = null,
    ): Calls {
        composeRule.setContent {
            KyuriTheme {
                Column {
                    PinPad(
                        state = PinPadState(digits, count, pinLength = 6, enabled = enabled),
                        actions = calls.actions(),
                        modifier = Modifier.testTag(PAD_TAG),
                        focusRequester = focusRequester,
                    )
                }
            }
        }
        return calls
    }

    /**
     * Sets the pad holding keyboard focus the way [PinEntryContent] does. A key button cannot take focus in touch
     * mode, which is how instrumented tests run, so the events reach the pad's own focus target.
     */
    private fun setFocusedPad(count: Int): Calls {
        val focus = FocusRequester()
        val calls = setPad(count = count, focusRequester = focus)
        composeRule.runOnIdle { focus.requestFocus() }
        return calls
    }

    private fun pad() = composeRule.onNodeWithTag(PAD_TAG)

    private fun labelsInOrder(): List<String?> =
        composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.accessibleLabel() }

    private fun digitKey(digit: Int) = composeRule.onNode(hasClickAction() and hasText(digit.toString()))

    @Test
    fun rendersDigitsInTheGivenOrderRowByRow() {
        setPad(shuffled)
        val expected = shuffled.take(9).map { it.toString() } + deleteLabel + shuffled[9].toString() + confirmLabel
        assertEquals(expected, labelsInOrder())

        // Geometry agrees with the semantics order: sorted by (row, column) is the same sequence.
        val nodes = composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        val byPosition = nodes.sortedWith(compareBy({ it.boundsInRoot.top.toInt() / 10 }, { it.boundsInRoot.left }))
        assertEquals(expected, byPosition.map { it.accessibleLabel() })
    }

    @Test
    fun fixedLayoutRendersOneToZero() {
        setPad(fixed)
        val expected = (1..9).map { it.toString() } + deleteLabel + "0" + confirmLabel
        assertEquals(expected, labelsInOrder())
    }

    @Test
    fun clickingKeysCallsTheMatchingLambda() {
        val calls = setPad(count = 3)
        digitKey(7).performClick()
        digitKey(4).performClick()
        composeRule.onNode(hasContentDescription(deleteLabel)).performClick()
        assertEquals(listOf(7, 4), calls.digits)
        assertEquals(1, calls.deletes)
        assertEquals(3, calls.interactions)
    }

    @Test
    fun confirmIsDisabledUntilTheLastDigitAndNeverFiresWhileIncomplete() {
        val count = mutableIntStateOf(0)
        val calls = Calls()
        composeRule.setContent {
            KyuriTheme {
                PinPad(PinPadState(shuffled, count.intValue, 6), calls.actions())
            }
        }
        for (entered in 0..5) {
            count.intValue = entered
            composeRule.waitForIdle()
            composeRule.onNode(hasContentDescription(confirmLabel)).assertIsNotEnabled().performClick()
        }
        assertEquals(0, calls.confirms)
        count.intValue = 6
        composeRule.waitForIdle()
        composeRule.onNode(hasContentDescription(confirmLabel)).assertIsEnabled().performClick()
        assertEquals(1, calls.confirms)
    }

    @Test
    fun confirmIsEnabledWhenComplete() {
        val calls = setPad(count = 6)
        composeRule.onNode(hasContentDescription(confirmLabel)).assertIsEnabled().performClick()
        assertEquals(1, calls.confirms)
    }

    @Test
    fun deleteIsDisabledWhenNothingIsEntered() {
        val calls = setPad(count = 0)
        composeRule.onNode(hasContentDescription(deleteLabel)).assertIsNotEnabled().performClick()
        assertEquals(0, calls.deletes)
    }

    @Test
    fun disabledPadDisablesEveryKeyAndIgnoresClicks() {
        val calls = setPad(count = 6, enabled = false)
        val keys = composeRule.onAllNodes(hasClickAction())
        val total = keys.fetchSemanticsNodes().size
        assertEquals(12, total)
        for (i in 0 until total) keys[i].assertIsNotEnabled().performClick()
        assertEquals(0, calls.digits.size + calls.deletes + calls.confirms)
    }

    @Test
    fun everyClickableHasALabelAndAtLeast48dpTarget() {
        setPad(count = 6)
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun hardwareKeysMapToTheLambdasAndCountAsInteraction() {
        val calls = setFocusedPad(count = 6)
        pad().performKeyInput {
            pressKey(Key.Three)
            pressKey(Key.NumPad8)
            pressKey(Key.Backspace)
            pressKey(Key.Enter)
            pressKey(Key.A)
        }
        assertEquals(listOf(3, 8), calls.digits)
        assertEquals(1, calls.deletes)
        assertEquals(1, calls.confirms)
        assertEquals(4, calls.interactions)
    }

    @Test
    fun hardwareEnterIgnoredWhileIncompleteButDeleteWorks() {
        val calls = setFocusedPad(count = 2)
        pad().performKeyInput { pressKey(Key.Enter) }
        assertEquals(0, calls.confirms)
        pad().performKeyInput { pressKey(Key.Backspace) }
        assertEquals(1, calls.deletes)
        assertFalse(calls.digits.isNotEmpty())
    }

    @Test
    fun dotsAnnounceOnlyTheCount() {
        composeRule.setContent { KyuriTheme { PinDots(count = 3, pinLength = 6) } }
        val expected = context.resources.getQuantityString(R.plurals.pin_dots_description, 3, 3, 6)
        val nodes = composeRule.onAllNodes(hasContentDescription(expected)).fetchSemanticsNodes()
        assertEquals(1, nodes.size)
        // One node for the whole row: no children are exposed separately.
        assertEquals(null, nodes[0].config.getOrNull(SemanticsProperties.Text))
        assertEquals(0, nodes[0].children.size)
    }

    @Test
    fun dotsAtLimits() {
        composeRule.setContent { KyuriTheme { PinDots(count = 0, pinLength = 6) } }
        val none = context.resources.getQuantityString(R.plurals.pin_dots_description, 0, 0, 6)
        composeRule.onNode(hasContentDescription(none)).assertContentDescriptionEquals(none)
    }
}
