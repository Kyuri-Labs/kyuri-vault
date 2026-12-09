package com.kyuri.vault.internal.state

import com.kyuri.vault.VaultState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Sole writer of the vault state. Each allowed transition is one function; a call that is invalid
 * in the current state changes nothing and returns `false`.
 */
internal class VaultStateMachine {
    private val mutableState = MutableStateFlow<VaultState>(VaultState.Initializing)

    val state: StateFlow<VaultState> = mutableState.asStateFlow()

    /** `Initializing` to `NotCreated`: the device holds no vault files. */
    fun markNotCreated(): Boolean = transition(from = VaultState.Initializing, to = VaultState.NotCreated)

    private fun transition(
        from: VaultState,
        to: VaultState,
    ): Boolean {
        var changed = false
        mutableState.update { current ->
            changed = current == from
            if (changed) to else current
        }
        return changed
    }
}
