package com.kyuri.vault.internal

import com.kyuri.vault.KyuriVault
import com.kyuri.vault.VaultState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// Walking skeleton: no collaborator is needed yet. The application Context is added to the
// constructor by the change that introduces the first component that uses it.
internal class DefaultKyuriVault : KyuriVault {
    private val mutableState = MutableStateFlow<VaultState>(VaultState.NotCreated)

    override val state: StateFlow<VaultState> = mutableState.asStateFlow()
}
