package com.kyuri.vault.app.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.app.messages.UserMessage
import com.kyuri.vault.app.messages.UserMessages
import com.kyuri.vault.entries.EntryDetail
import com.kyuri.vault.entries.EntryId
import com.kyuri.vault.entries.EntryRepository
import com.kyuri.vault.session.VaultSession
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * State and glue of the Detail screen (design D9). It loads the entry with `getDetail`, which returns `SecretRef`s
 * and decrypts nothing, and deletes it; the SDK owns every rule. No secret is read, held or shown here: reveal, copy
 * and edit belong to change 4b.
 *
 * Gone entry. `NotFound`, on load or on delete, ends the screen silently: the entry was removed elsewhere, so the
 * Vault below simply shows the current list. The vault being locked also ends silently (the navigation drops this
 * screen as the lock arrives), so it is not a failure state.
 *
 * Deleted. After a successful delete the "Entrada eliminada" notice is left in [UserMessages] and the screen finishes;
 * the Vault screen consumes it once. It is posted only while the vault is still `Unlocked`, so a lock that races the
 * delete cannot leave a notice that would show after the next unlock (`RootViewModel` clears it on every lock too).
 *
 * The entry id is an assisted argument because Navigation 3 has no `SavedStateHandle` arguments; it is not a secret.
 */
@HiltViewModel(assistedFactory = EntryDetailViewModel.Factory::class)
internal class EntryDetailViewModel @AssistedInject constructor(
    @Assisted private val entryId: String,
    private val session: VaultSession,
    private val entries: EntryRepository,
    private val userMessages: UserMessages,
    private val vaultState: @JvmSuppressWildcards StateFlow<VaultState>,
) : ViewModel() {
    /** Creates the ViewModel for one entry; used by the navigation entry. */
    @AssistedFactory
    interface Factory {
        fun create(entryId: String): EntryDetailViewModel
    }

    private val _state = MutableStateFlow(EntryDetailUiState())
    val state: StateFlow<EntryDetailUiState> = _state.asStateFlow()

    init {
        load()
    }

    /** "Reintentar" after a failed read. */
    fun onRetry() {
        if (_state.value.content !is DetailContent.LoadFailed) return
        _state.update { it.copy(content = DetailContent.Loading) }
        load()
    }

    /** The user confirmed the deletion dialog. Ignored while loading, while a delete runs and after it finished. */
    fun onDelete() {
        val current = _state.value
        if (current.content !is DetailContent.Loaded || current.deleting || current.finished) return
        session.onUserInteraction()
        _state.update { it.copy(deleting = true, deleteError = null) }
        viewModelScope.launch { finishDelete(entries.delete(EntryId(entryId))) }
    }

    private fun load() {
        viewModelScope.launch { finishLoad(entries.getDetail(EntryId(entryId))) }
    }

    private fun finishLoad(result: VaultResult<EntryDetail>) {
        when (result) {
            is VaultResult.Success -> _state.update { it.copy(content = DetailContent.Loaded(result.value)) }
            is VaultResult.Failure -> when (result.error) {
                VaultError.NotFound -> _state.update { it.copy(finished = true) }
                // The lock is dropping this screen right now; showing an error for it would only flash.
                VaultError.Locked -> Unit
                else -> _state.update { it.copy(content = DetailContent.LoadFailed) }
            }
        }
    }

    private fun finishDelete(result: VaultResult<Unit>) {
        when (result) {
            is VaultResult.Success -> {
                if (vaultState.value is VaultState.Unlocked) userMessages.post(UserMessage.ENTRY_DELETED)
                _state.update { it.copy(deleting = false, finished = true) }
            }
            is VaultResult.Failure -> when (result.error) {
                VaultError.NotFound -> _state.update { it.copy(deleting = false, finished = true) }
                VaultError.Locked -> _state.update { it.copy(deleting = false, deleteError = DeleteError.LOCKED) }
                else -> _state.update { it.copy(deleting = false, deleteError = DeleteError.FAILED) }
            }
        }
    }
}
