package com.kyuri.vault.internal.state

import com.kyuri.vault.Lockout
import com.kyuri.vault.UnrecoverableReason
import com.kyuri.vault.VaultState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Sole writer of the vault state (spec "Vault state machine"). Each allowed transition is one function; a call that
 * is invalid in the current state changes nothing and returns `false`. The biometric flags of [VaultState.Locked]
 * are always `false` until biometric unlock exists.
 *
 * The transitions:
 *
 * | From | To | Function |
 * |---|---|---|
 * | `Initializing` | `NotCreated` | [markNotCreated] |
 * | `Initializing` | `Locked` | [resolveLocked] |
 * | `Initializing` | `Unrecoverable` | [resolveUnrecoverable] |
 * | `NotCreated` | `Unlocked` | [markUnlockedByCreation] |
 * | `Locked` | `Unlocked` | [markUnlocked] |
 * | `Unlocked` | `Locked` | [markLocked] |
 * | `Locked` | `Locked` with another [Lockout] | [updateLockout], [endWait] |
 * | `Locked`, `Unlocked` | `NotCreated` | [markWiped] |
 * | `Locked` | `Unrecoverable` | [markUnrecoverableFromLocked] |
 * | `Unrecoverable` | `NotCreated` | [markReset] |
 */
// One function per allowed transition is the contract of the spec, so the function count is the point.
@Suppress("TooManyFunctions")
internal class VaultStateMachine {
    private val mutableState = MutableStateFlow<VaultState>(VaultState.Initializing)

    val state: StateFlow<VaultState> = mutableState.asStateFlow()

    /** `Initializing` to `NotCreated`: the device holds no vault. */
    fun markNotCreated(): Boolean = transition(from = VaultState.Initializing, to = VaultState.NotCreated)

    /** `Initializing` to `Locked`: a vault exists, [lockout] is `null` when no failed attempt is pending. */
    fun resolveLocked(lockout: Lockout?): Boolean = transition(VaultState.Initializing, locked(lockout))

    /** `Initializing` to `Unrecoverable`. */
    fun resolveUnrecoverable(reason: UnrecoverableReason): Boolean =
        transition(VaultState.Initializing, VaultState.Unrecoverable(reason))

    /** `NotCreated` to `Unlocked`: creation succeeded. */
    fun markUnlockedByCreation(): Boolean = transition(VaultState.NotCreated, VaultState.Unlocked)

    /** `Locked` to `Unlocked`: a correct PIN. */
    fun markUnlocked(): Boolean = transitionFromLocked { VaultState.Unlocked }

    /** `Unlocked` to `Locked`: lock, with the [lockout] to show afterwards. */
    fun markLocked(lockout: Lockout?): Boolean = transition(VaultState.Unlocked, locked(lockout))

    /** `Locked` to `Locked` with a new [lockout] (failure count, wait start). */
    fun updateLockout(lockout: Lockout?): Boolean = transitionFromLocked { locked(lockout) }

    /** `Locked` to `Locked` with `waiting = false`: an active wait ended. A no-op without a lockout. */
    fun endWait(): Boolean =
        transitionFromLocked { current ->
            val lockout = current.lockout
            if (lockout == null) current else current.copy(lockout = lockout.copy(waiting = false))
        }

    /** `Locked` or `Unlocked` to `NotCreated`: the vault was wiped. */
    fun markWiped(): Boolean = transitionIf({ it is VaultState.Locked || it == VaultState.Unlocked }) {
        VaultState.NotCreated
    }

    /** `Locked` to `Unrecoverable`: an unlock found that no PIN can open the vault. */
    fun markUnrecoverableFromLocked(reason: UnrecoverableReason): Boolean =
        transitionFromLocked { VaultState.Unrecoverable(reason) }

    /** `Unrecoverable` to `NotCreated`: the reset destroyed the vault. */
    fun markReset(): Boolean =
        transitionIf({ it is VaultState.Unrecoverable }) { VaultState.NotCreated }

    private fun locked(lockout: Lockout?): VaultState.Locked =
        VaultState.Locked(biometricEnabled = false, biometricInvalidated = false, lockout = lockout)

    private fun transition(from: VaultState, to: VaultState): Boolean = transitionIf({ it == from }) { to }

    private fun transitionFromLocked(next: (VaultState.Locked) -> VaultState): Boolean =
        transitionIf({ it is VaultState.Locked }) { next(it as VaultState.Locked) }

    private fun transitionIf(allowed: (VaultState) -> Boolean, next: (VaultState) -> VaultState): Boolean {
        var changed = false
        mutableState.update { current ->
            changed = allowed(current)
            if (changed) next(current) else current
        }
        return changed
    }
}
