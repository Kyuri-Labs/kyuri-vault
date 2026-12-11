package com.kyuri.vault.app.register

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText

/**
 * The text of every secret field of the Register screen, one [TextFieldState] each, owned by the ViewModel.
 *
 * These states are never saveable: the screen never wraps them in `rememberSaveable` and the ViewModel has no
 * `SavedStateHandle`. Compose holds the text as a `CharSequence` the app cannot zero, so the app keeps the lifetime
 * short: [clearAll] runs on a type change, after a save, on lock and in `onCleared`.
 *
 * `toString()` is fixed: the `TextFieldState` one prints its text.
 */
internal class EntryFormSecrets {
    val loginPassword = TextFieldState()
    val cardNumber = TextFieldState()
    val cardCvv = TextFieldState()
    val wifiPassword = TextFieldState()
    val noteContent = TextFieldState()

    private val all get() = listOf(loginPassword, cardNumber, cardCvv, wifiPassword, noteContent)

    /** True when any field holds text. Reads lengths only. */
    fun anyNotEmpty(): Boolean = all.any { it.text.isNotEmpty() }

    /** Empties every field and forgets its undo history, which would keep the cleared text. */
    fun clearAll() {
        all.forEach { it.clear() }
    }

    /** Empties the Wi-Fi password only (the network became "Abierta"). */
    fun clearWifiPassword() = wifiPassword.clear()

    override fun toString(): String = "EntryFormSecrets(***)"

    @OptIn(ExperimentalFoundationApi::class)
    private fun TextFieldState.clear() {
        clearText()
        undoState.clearHistory()
    }
}
