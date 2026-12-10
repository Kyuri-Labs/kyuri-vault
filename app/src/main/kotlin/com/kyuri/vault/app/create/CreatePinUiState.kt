package com.kyuri.vault.app.create

import androidx.compose.runtime.Immutable

/** The steps of the creation flow, one per navigation key (`CreateEnterPin`, `CreateConfirmPin`, `CreateWarning`). */
internal enum class CreateStep { ENTER, CONFIRM, WARNING }

/** What the creation screens can report; the UI maps each one to a string resource. */
internal enum class CreatePinError {
    /** The PIN is trivial ("PIN muy fácil de adivinar"). */
    TRIVIAL,

    /** The confirmation differs from the PIN ("El pin no coincide"). */
    MISMATCH,

    /** The device is locked and the Keystore refused. */
    DEVICE_LOCKED,

    /** Argon2id could not allocate its memory. */
    OUT_OF_MEMORY,

    /** Any other failure of `setup.create`. */
    FAILED,
}

/** One-shot navigation requests; the route turns them into `RootViewModel.navigate` and `back`. */
internal enum class CreatePinEvent { TO_CONFIRM, TO_WARNING, TO_START }

/**
 * Immutable state of the creation flow. It never holds digits: only how many are entered and the keypad layout
 * (which is not secret). [digits] is empty until the first keypad appearance has built a layout.
 */
@Immutable
internal data class CreatePinUiState(
    val step: CreateStep = CreateStep.ENTER,
    val digits: List<Int> = emptyList(),
    val enteredCount: Int = 0,
    val error: CreatePinError? = null,
    val acknowledged: Boolean = false,
    val busy: Boolean = false,
    val fixedKeypad: Boolean = false,
)
