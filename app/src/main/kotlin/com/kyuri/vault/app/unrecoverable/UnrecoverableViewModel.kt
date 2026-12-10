package com.kyuri.vault.app.unrecoverable

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kyuri.vault.VaultResult
import com.kyuri.vault.setup.VaultSetup
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * State and glue of the erase destination (design D13). The SDK owns the rule: `setup.resetUnrecoverable` compares
 * the phrase exactly and deletes the files and keys. This class only holds the typed text, enables the button on an
 * exact match and reports a busy state and a failure.
 *
 * On success it does not navigate: the vault state becomes `NotCreated` and the root replaces the stack. The state
 * stays busy until then, so a second tap cannot start a second reset.
 *
 * The explanation screen and the restore destination have no state of their own: they only navigate.
 */
@HiltViewModel
internal class UnrecoverableViewModel @Inject constructor(
    private val setup: VaultSetup,
) : ViewModel() {
    private val _state = MutableStateFlow(UnrecoverableEraseUiState())
    val state: StateFlow<UnrecoverableEraseUiState> = _state.asStateFlow()

    fun onConfirmationChange(text: String) {
        _state.update { if (it.busy) it else it.copy(confirmation = text, failed = false) }
    }

    /** The erase button. A no-op unless the text matches exactly and no reset is running. */
    fun onErase() {
        val current = _state.value
        if (!current.canErase) return
        _state.value = current.copy(busy = true, failed = false)
        viewModelScope.launch {
            when (setup.resetUnrecoverable(current.confirmation)) {
                // The state flow moves to NotCreated and the root stack replaces this screen; stay busy until then.
                is VaultResult.Success -> Unit
                is VaultResult.Failure -> _state.update { it.copy(busy = false, failed = true) }
            }
        }
    }
}
