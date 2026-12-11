package com.kyuri.vault.app.navigation

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kyuri.vault.VaultState
import com.kyuri.vault.app.messages.UserMessages
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Owns the app back stack and keeps it in step with the vault state (design D1).
 *
 * The top-level screen is a pure function of [VaultState]: when the top-level state changes the
 * whole stack is replaced, so a lock while deep inside a flow drops every entry (and with them the
 * entries' ViewModels). A change inside the same top-level state, such as `Locked` with a new
 * lockout, leaves the stack alone. In-flow navigation goes through [navigate] and [back]; screens
 * never mutate the stack.
 *
 * A pending [UserMessages] notice is dropped whenever the vault is not `Unlocked`. This is the one place that already
 * reacts to every state change and has a scope that its owner cancels, whereas the holder is a singleton with no
 * scope of its own; the notice belongs to an unlocked session, so it must not outlive it.
 */
@HiltViewModel
internal class RootViewModel @Inject constructor(
    vaultState: @JvmSuppressWildcards StateFlow<VaultState>,
    private val userMessages: UserMessages,
) : ViewModel() {
    private val stack = mutableStateListOf<AppKey>()

    private var currentRoot: AppKey

    /** Read-only, observable view of the stack; the last element is the visible entry. */
    val backStack: List<AppKey> get() = stack

    init {
        val initial = vaultState.value
        currentRoot = rootKeyFor(initial)
        stack.addAll(backStackFor(initial))
        viewModelScope.launch { vaultState.collect(::onVaultState) }
    }

    /** Pushes [key] when it belongs to the visible top-level screen and is not already the top. */
    fun navigate(key: AppKey) {
        if (key.topLevel != currentRoot.topLevel || stack.lastOrNull() == key) return
        stack.add(key)
    }

    /**
     * Handles back inside a flow. On the root entry it does nothing (the system then finishes the
     * activity). Inside the creation flow it returns straight to the first step, because the entered
     * PINs are discarded; elsewhere it pops one entry.
     */
    fun back() {
        if (stack.size <= 1) return
        Snapshot.withMutableSnapshot {
            if (currentRoot.topLevel == TopLevel.CREATE) {
                stack.removeRange(1, stack.size)
            } else {
                stack.removeAt(stack.lastIndex)
            }
        }
    }

    private fun onVaultState(state: VaultState) {
        if (state !is VaultState.Unlocked) userMessages.clear()
        val root = rootKeyFor(state)
        if (root == currentRoot) return
        currentRoot = root
        Snapshot.withMutableSnapshot {
            stack.clear()
            stack.addAll(backStackFor(state))
        }
    }
}
