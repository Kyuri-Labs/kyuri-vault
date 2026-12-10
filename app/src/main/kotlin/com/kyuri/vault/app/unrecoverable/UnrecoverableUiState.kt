package com.kyuri.vault.app.unrecoverable

import androidx.compose.runtime.Immutable

/**
 * The phrase the user types to confirm the erase. It is the SDK's own phrase (`setup.resetUnrecoverable` compares
 * it exactly); the app only uses it to enable the button, and the SDK still rejects anything else.
 */
internal const val ERASE_PHRASE = "BORRAR"

/**
 * Immutable state of the erase destination. [confirmation] is what the user typed; it is not a secret.
 * [failed] is true after `resetUnrecoverable` returned a failure, until the user edits the text or retries.
 */
@Immutable
internal data class UnrecoverableEraseUiState(
    val confirmation: String = "",
    val busy: Boolean = false,
    val failed: Boolean = false,
) {
    /** The erase button is enabled only on an exact match: no trimming and no case folding. */
    val canErase: Boolean get() = confirmation == ERASE_PHRASE && !busy
}
