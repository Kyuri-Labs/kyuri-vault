package com.kyuri.vault.app.ui.keypad

import androidx.annotation.StringRes

/**
 * What a PIN screen shows. [error] is a string resource; [errorText] is an already resolved message for the cases
 * a plain resource cannot express (a plural with the attempts left) and wins over [error]. [digits] is empty
 * until the layout is ready.
 */
internal data class PinEntryState(
    val digits: List<Int>,
    val enteredCount: Int,
    val pinLength: Int = PIN_LENGTH,
    @StringRes val error: Int? = null,
    val errorText: String? = null,
    val enabled: Boolean = true,
    val fixedKeypad: Boolean = false,
)
