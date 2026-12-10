package com.kyuri.vault.internal

import com.kyuri.vault.VaultState
import com.kyuri.vault.internal.lockout.LockoutPolicy
import com.kyuri.vault.internal.lockout.LockoutTimer
import com.kyuri.vault.internal.state.VaultStateMachine
import com.kyuri.vault.policy.SecurityPolicy
import com.kyuri.vault.session.LockReason

/**
 * The one lock path (design D7), shared by the manual lock, the idle timer and the background check, so the three
 * behave the same.
 *
 * Synchronous, never waits for the vault `Mutex`, and a no-op unless `Unlocked`. The session epoch is bumped
 * either way, so an unlock in flight cannot commit after the user locked.
 *
 * Memory cleared (spec "Memory cleared"). When the lock moves `Unlocked` to `Locked` it:
 * 1. zeroes the Vault Key (through [SessionHost], which also cancels the session's coroutines);
 * 2. closes every `PinInput` the keypad issued that is still open ([OpenInputs]), after the session critical
 *    section ends so waiting for a reader never happens while holding [SessionHost]'s monitor.
 *
 * Revealed secrets and the database key do not exist yet (change 4); they join this path when they do. A lock
 * that is a no-op (for example while `Locked`) does not touch the inputs, so the unlock screen's input survives.
 */
internal class VaultLocker(
    private val machine: VaultStateMachine,
    private val sessions: SessionHost,
    private val timer: LockoutTimer,
    private val policy: SecurityPolicy,
    private val inputs: OpenInputs,
    private val components: () -> SetupComponents,
) {
    private val lockoutPolicy = LockoutPolicy(policy)

    /**
     * Locks. [only] limits the lock to one session (see [SessionHost.lock]); `null` locks whatever runs. [reason]
     * documents the caller; the state does not carry it.
     */
    @Suppress("UNUSED_PARAMETER")
    fun lock(reason: LockReason, only: ActiveSession? = null) {
        var moved = false
        sessions.lock(only) {
            // `Unlocked` implies the runtime exists, so reading the holder here builds nothing on the caller's thread.
            if (machine.state.value == VaultState.Unlocked) {
                val record = components().holder.current
                val lockout = record?.let { lockoutOf(it, timer.isWaiting, policy, lockoutPolicy) }
                machine.markLocked(lockout)
                moved = true
            }
        }
        if (moved) inputs.closeAll()
    }
}
