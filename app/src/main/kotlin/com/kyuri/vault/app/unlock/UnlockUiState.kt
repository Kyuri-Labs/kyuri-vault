package com.kyuri.vault.app.unlock

import androidx.compose.runtime.Immutable

/** What the unlock screen can report under the dots; the UI maps each one to a string resource. */
internal sealed interface UnlockError {
    /** The PIN is wrong; [attemptsLeft] free attempts remain before the next wait (0 when none). */
    data class WrongPin(val attemptsLeft: Int) : UnlockError

    /** The device is locked and the Keystore refused; nothing was checked and the attempt was not counted. */
    data object DeviceLocked : UnlockError

    /** Argon2id could not allocate its memory. */
    data object OutOfMemory : UnlockError

    /** Any other failure of `session.unlockWithPin`. */
    data object Failed : UnlockError
}

/**
 * An active wait. [remainingSeconds] is the SDK countdown rounded up to whole seconds, so the screen never shows
 * zero while a wait still runs. [failedAttempts] is 0 when the SDK did not report it.
 */
@Immutable
internal data class UnlockLockout(val remainingSeconds: Long, val failedAttempts: Int)

/**
 * Immutable state of the unlock screen. It never holds digits: only how many are entered and the keypad layout
 * (which is not secret). [digits] is empty until the first appearance has built a layout.
 *
 * [waitEnded] is true from the end of a wait until the user types, so the screen can announce that the keypad is
 * usable again.
 */
@Immutable
internal data class UnlockUiState(
    val digits: List<Int> = emptyList(),
    val enteredCount: Int = 0,
    val error: UnlockError? = null,
    val busy: Boolean = false,
    val fixedKeypad: Boolean = false,
    val lockout: UnlockLockout? = null,
    val waitEnded: Boolean = false,
)
