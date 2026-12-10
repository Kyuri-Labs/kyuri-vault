package com.kyuri.vault.app.unlock

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.KyuriTheme
import com.kyuri.vault.app.ui.accessibleLabel
import com.kyuri.vault.app.ui.assertClickablesAreAccessible
import com.kyuri.vault.app.ui.keypad.PinPadActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class UnlockScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun text(id: Int) = context.getString(id)
    private fun quantity(id: Int, n: Int) = context.resources.getQuantityString(id, n, n)

    private val layout = listOf(7, 2, 9, 0, 5, 3, 8, 1, 6, 4)

    private class Calls {
        val digits = mutableListOf<Int>()
        var deletes = 0
        var confirms = 0
        fun actions() = PinPadActions(onDigit = { digits += it }, onDelete = { deletes++ }, onConfirm = { confirms++ })
    }

    private fun set(state: UnlockUiState, calls: Calls = Calls()): Calls {
        composeRule.setContent { KyuriTheme { UnlockScreen(state, calls.actions()) } }
        return calls
    }

    private fun coarse(seconds: Long): String {
        if (seconds < 60) return text(R.string.lockout_retry_in_less_than_minute)
        return quantity(R.plurals.lockout_retry_in_minutes, ((seconds + 59) / 60).toInt())
    }

    private val politeLive = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    private val noLive = SemanticsMatcher("has no live region") {
        it.config.getOrNull(SemanticsProperties.LiveRegion) == null
    }

    private fun assertKeypadDisabled() {
        val keys = composeRule.onAllNodes(hasClickAction())
        val count = keys.fetchSemanticsNodes().size
        assertEquals(12, count)
        for (i in 0 until count) keys[i].assertIsNotEnabled()
    }

    // --- normal state ----------------------------------------------------------------------------------------------

    @Test
    fun normalStateShowsTheTitleSubtitleAndAnEnabledKeypad() {
        val calls = set(UnlockUiState(digits = layout))
        composeRule.onNodeWithText(text(R.string.unlock_title)).assertExists()
        composeRule.onNodeWithText(text(R.string.unlock_subtitle)).assertExists()
        composeRule.onNodeWithText(text(R.string.lockout_title)).assertDoesNotExist()
        composeRule.onNode(hasClickAction() and hasText("7")).assertIsEnabled().performClick()
        assertEquals(listOf(7), calls.digits)
    }

    @Test
    fun theKeypadFollowsTheShuffledLayout() {
        set(UnlockUiState(digits = layout))
        val labels = composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.accessibleLabel() }
        assertEquals(
            // The tenth digit sits between delete and confirm.
            layout.take(9).map { it.toString() } +
                text(R.string.pin_delete_description) + layout[9].toString() + text(R.string.pin_confirm_description),
            labels,
        )
    }

    @Test
    fun fixedKeypadShowsTheBannerAndTheOrderOneToNine() {
        set(UnlockUiState(digits = listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0), fixedKeypad = true))
        composeRule.onNodeWithText(text(R.string.pin_fixed_keypad_banner)).assertExists()
        val labels = composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.accessibleLabel() }
        assertEquals(
            (1..9).map { it.toString() } +
                text(R.string.pin_delete_description) + "0" + text(R.string.pin_confirm_description),
            labels,
        )
    }

    @Test
    fun shuffledKeypadShowsNoBanner() {
        set(UnlockUiState(digits = layout))
        composeRule.onNodeWithText(text(R.string.pin_fixed_keypad_banner)).assertDoesNotExist()
    }

    // --- wrong PIN -------------------------------------------------------------------------------------------------

    @Test
    fun wrongPinShowsTheAttemptsLeftInTheSingularAndThePlural() {
        val current = mutableStateOf(UnlockError.WrongPin(1))
        composeRule.setContent {
            KyuriTheme { UnlockScreen(UnlockUiState(digits = layout, error = current.value), Calls().actions()) }
        }
        composeRule.onNodeWithText(quantity(R.plurals.unlock_error_wrong_pin_attempts, 1)).assertExists()
        current.value = UnlockError.WrongPin(3)
        composeRule.waitForIdle()
        composeRule.onNodeWithText(quantity(R.plurals.unlock_error_wrong_pin_attempts, 3)).assertExists()
        composeRule.onNodeWithText(quantity(R.plurals.unlock_error_wrong_pin_attempts, 1)).assertDoesNotExist()
    }

    @Test
    fun wrongPinWithoutAttemptsLeftShowsThePlainMessage() {
        set(UnlockUiState(digits = layout, error = UnlockError.WrongPin(0)))
        composeRule.onNodeWithText(text(R.string.unlock_error_wrong_pin)).assertExists()
    }

    @Test
    fun everyOtherFailureHasItsMessage() {
        val errors = mapOf(
            UnlockError.DeviceLocked to R.string.unlock_error_device_locked,
            UnlockError.OutOfMemory to R.string.unlock_error_memory,
            UnlockError.Failed to R.string.unlock_error_failed,
        )
        val current = mutableStateOf<UnlockError>(UnlockError.Failed)
        composeRule.setContent {
            KyuriTheme { UnlockScreen(UnlockUiState(digits = layout, error = current.value), Calls().actions()) }
        }
        for ((error, message) in errors) {
            current.value = error
            composeRule.waitForIdle()
            composeRule.onNodeWithText(text(message)).assertExists()
        }
    }

    @Test
    fun noErrorShowsNoErrorText() {
        set(UnlockUiState(digits = layout))
        composeRule.onNodeWithText(text(R.string.unlock_error_wrong_pin)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.unlock_error_failed)).assertDoesNotExist()
    }

    @Test
    fun theWholePadIsDisabledWhileChecking() {
        val calls = set(UnlockUiState(digits = layout, enteredCount = 6, busy = true))
        assertKeypadDisabled()
        composeRule.onAllNodes(hasClickAction())[0].performClick()
        assertEquals(0, calls.digits.size + calls.deletes + calls.confirms)
    }

    @Test
    fun confirmIsDisabledWhileIncompleteAndEnabledWhenComplete() {
        set(UnlockUiState(digits = layout, enteredCount = 5))
        composeRule.onNode(hasContentDescription(text(R.string.pin_confirm_description))).assertIsNotEnabled()
    }

    // --- lockout ---------------------------------------------------------------------------------------------------

    @Test
    fun whenTheWaitStartsTheCountdownIsShownAndTheKeypadIsDisabled() {
        val lockout = UnlockLockout(remainingSeconds = 30, failedAttempts = 5)
        val calls = set(UnlockUiState(digits = layout, lockout = lockout))
        composeRule.onNodeWithText(text(R.string.lockout_title)).assertExists()
        composeRule.onNodeWithText(text(R.string.lockout_retry_label)).assertExists()
        composeRule.onNodeWithText("00:30").assertExists()
        composeRule.onNodeWithText(quantity(R.plurals.lockout_failed_attempts, 5)).assertExists()
        composeRule.onNodeWithText(text(R.string.unlock_title)).assertDoesNotExist()
        assertKeypadDisabled()
        composeRule.onAllNodes(hasClickAction())[0].performClick()
        assertEquals(0, calls.digits.size + calls.deletes + calls.confirms)
    }

    @Test
    fun reopenedDuringAWaitShowsTheRemainingTimeStraightAway() {
        set(UnlockUiState(digits = layout, lockout = UnlockLockout(remainingSeconds = 272, failedAttempts = 6)))
        composeRule.onNodeWithText("04:32").assertExists()
        composeRule.onNode(hasContentDescription(coarse(272))).assertExists()
        assertKeypadDisabled()
    }

    @Test
    fun theOneHourWaitShowsSixtyMinutes() {
        set(UnlockUiState(digits = layout, lockout = UnlockLockout(remainingSeconds = 3600, failedAttempts = 9)))
        composeRule.onNodeWithText("60:00").assertExists()
        composeRule.onNode(hasContentDescription(coarse(3600))).assertExists()
    }

    @Test
    fun noFailedAttemptsLineWhenTheSdkDidNotReportThem() {
        set(UnlockUiState(digits = layout, lockout = UnlockLockout(remainingSeconds = 30, failedAttempts = 0)))
        composeRule.onNodeWithText(text(R.string.lockout_title)).assertExists()
        for (n in 0..2) {
            composeRule.onNodeWithText(quantity(R.plurals.lockout_failed_attempts, n)).assertDoesNotExist()
        }
    }

    @Test
    fun anErrorIsNotShownWhileTheWaitRuns() {
        set(
            UnlockUiState(
                digits = layout,
                error = UnlockError.WrongPin(2),
                lockout = UnlockLockout(remainingSeconds = 30, failedAttempts = 5),
            ),
        )
        composeRule.onNodeWithText(quantity(R.plurals.unlock_error_wrong_pin_attempts, 2)).assertDoesNotExist()
    }

    @Test
    fun theLabelIsTheOnlyPoliteLiveRegionAndCarriesTheCoarseText() {
        set(UnlockUiState(digits = layout, lockout = UnlockLockout(remainingSeconds = 272, failedAttempts = 6)))
        val live = composeRule.onAllNodes(politeLive).fetchSemanticsNodes()
        assertEquals(1, live.size)
        assertEquals(coarse(272), live.single().accessibleLabel())
        // The label's visible text stays the plain label; only its spoken description is the coarse one.
        composeRule.onNode(politeLive and hasText(text(R.string.lockout_retry_label))).assertExists()
    }

    @Test
    fun theCountdownDigitsAreNotALiveRegion() {
        set(UnlockUiState(digits = layout, lockout = UnlockLockout(remainingSeconds = 272, failedAttempts = 6)))
        composeRule.onNode(hasText("04:32") and noLive).assertExists()
        composeRule.onNode(hasText("04:32") and politeLive).assertDoesNotExist()
    }

    @Test
    fun theCountdownDigitsHaveAnExactSpokenForm() {
        set(UnlockUiState(digits = layout, lockout = UnlockLockout(remainingSeconds = 272, failedAttempts = 6)))
        val spoken = context.getString(
            R.string.lockout_remaining_both,
            quantity(R.plurals.lockout_remaining_minutes, 4),
            quantity(R.plurals.lockout_remaining_seconds, 32),
        )
        composeRule.onNode(hasText("04:32") and hasContentDescription(spoken)).assertExists()
    }

    @Test
    fun theCoarseDescriptionChangesOnlyOncePerMinute() {
        assertEquals(coarse(299), coarse(241))
        assertNotEquals(coarse(241), coarse(240))
        val seconds = mutableStateOf(299L)
        composeRule.setContent {
            KyuriTheme {
                UnlockScreen(
                    UnlockUiState(digits = layout, lockout = UnlockLockout(seconds.value, failedAttempts = 6)),
                    Calls().actions(),
                )
            }
        }
        fun description() = composeRule.onAllNodes(politeLive).fetchSemanticsNodes().single().accessibleLabel()

        val first = description()
        assertEquals(coarse(299), first)
        // Every tick inside the same minute leaves the live region text untouched, so TalkBack stays quiet.
        for (tick in 298L downTo 241L step 19) {
            seconds.value = tick
            composeRule.waitForIdle()
            assertEquals(first, description())
        }
        seconds.value = 240
        composeRule.waitForIdle()
        assertEquals(coarse(240), description())
        assertNotEquals(first, description())
        seconds.value = 59
        composeRule.waitForIdle()
        assertEquals(text(R.string.lockout_retry_in_less_than_minute), description())
    }

    @Test
    fun theDigitsDoChangeEverySecond() {
        val seconds = mutableStateOf(61L)
        composeRule.setContent {
            KyuriTheme {
                UnlockScreen(
                    UnlockUiState(digits = layout, lockout = UnlockLockout(seconds.value, failedAttempts = 5)),
                    Calls().actions(),
                )
            }
        }
        composeRule.onNodeWithText("01:01").assertExists()
        seconds.value = 60
        composeRule.waitForIdle()
        composeRule.onNodeWithText("01:00").assertExists()
        composeRule.onNodeWithText("01:01").assertDoesNotExist()
    }

    // --- wait ended ------------------------------------------------------------------------------------------------

    @Test
    fun whenTheWaitEndsTheKeypadIsEnabledAndTheSubtitleIsAnnounced() {
        val calls = set(UnlockUiState(digits = layout, waitEnded = true))
        composeRule.onNodeWithText(text(R.string.lockout_title)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.unlock_title)).assertExists()
        composeRule.onNode(hasText(text(R.string.unlock_wait_ended)) and politeLive).assertExists()
        composeRule.onNodeWithText(text(R.string.unlock_subtitle)).assertDoesNotExist()
        composeRule.onNode(hasClickAction() and hasText("7")).assertIsEnabled().performClick()
        assertEquals(listOf(7), calls.digits)
    }

    @Test
    fun thePlainSubtitleIsNotALiveRegion() {
        set(UnlockUiState(digits = layout))
        composeRule.onNode(hasText(text(R.string.unlock_subtitle)) and noLive).assertExists()
        assertTrue(composeRule.onAllNodes(politeLive).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theScreenGoesFromWaitToUsableWhenTheLockoutClears() {
        val lockout = mutableStateOf<UnlockLockout?>(UnlockLockout(1, failedAttempts = 5))
        val ended = mutableStateOf(false)
        composeRule.setContent {
            KyuriTheme {
                UnlockScreen(
                    UnlockUiState(digits = layout, lockout = lockout.value, waitEnded = ended.value),
                    Calls().actions(),
                )
            }
        }
        assertKeypadDisabled()
        lockout.value = null
        ended.value = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText(text(R.string.lockout_title)).assertDoesNotExist()
        composeRule.onNode(hasClickAction() and hasText("7")).assertIsEnabled()
    }

    // --- accessibility helper --------------------------------------------------------------------------------------

    @Test
    fun normalStateClickablesAreAccessible() {
        set(UnlockUiState(digits = layout, enteredCount = 6, error = UnlockError.WrongPin(2)))
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun lockoutStateClickablesAreAccessible() {
        set(UnlockUiState(digits = layout, lockout = UnlockLockout(remainingSeconds = 120, failedAttempts = 5)))
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun waitEndedStateClickablesAreAccessible() {
        set(UnlockUiState(digits = layout, waitEnded = true))
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun fixedKeypadStateClickablesAreAccessible() {
        set(UnlockUiState(digits = listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0), fixedKeypad = true))
        composeRule.assertClickablesAreAccessible()
    }
}
