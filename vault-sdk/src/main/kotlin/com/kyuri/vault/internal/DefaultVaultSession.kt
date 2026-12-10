package com.kyuri.vault.internal

import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.internal.lockout.LockoutTimer
import com.kyuri.vault.internal.state.VaultStateMachine
import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.policy.SecurityPolicy
import com.kyuri.vault.session.LockReason
import com.kyuri.vault.session.UnlockResult
import com.kyuri.vault.session.VaultSession
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration

/**
 * The session behind `KyuriVault.session`. `unlockWithPin` follows design D5 (task 2.7); `lock` and
 * `onUserInteraction` delegate to [VaultLocker] and [AutoLock] (design D7, task 2.8).
 *
 * `unlockWithPin` holds the vault [vaultMutex] for its whole run, in this order:
 * 1. [ensureLoaded], then the state: `Unlocked` returns `Success` without deriving or counting; `NotCreated`,
 *    `Initializing` and `Unrecoverable` return `Failure(InvalidState)` and count nothing;
 * 2. an incomplete PIN (fewer than `pinLength` digits, or an input that is already closed) is an app programming
 *    error, because the keypad only submits a complete PIN: it returns `Failure(InvalidState)` and counts nothing;
 * 3. an active wait returns `LockedOut(remaining)` and counts nothing;
 * 4. [VaultUnlock] counts the attempt, derives, unwraps and applies the lockout, wipe or success.
 *
 * The PIN is borrowed. `PinInput.useChars` holds a thread-bound lock that cannot span a suspension, so the digits
 * are copied into a local `CharArray` that is zeroed in `finally`; no `String` is ever built.
 *
 * `lockoutCountdown` is the timer's countdown.
 */
@Suppress("LongParameterList") // one collaborator per concern of the session; each has its own test seam
internal class DefaultVaultSession(
    private val vaultMutex: Mutex,
    private val ensureLoaded: suspend () -> VaultResult<Unit>,
    private val machine: VaultStateMachine,
    private val policy: SecurityPolicy,
    private val dispatchers: VaultDispatchers,
    private val sessions: SessionHost,
    private val timer: LockoutTimer,
    private val locker: VaultLocker,
    private val autoLock: AutoLock,
    private val components: () -> SetupComponents,
) : VaultSession {

    override val lockoutCountdown: StateFlow<Duration?> = timer.countdown

    override suspend fun unlockWithPin(pin: PinInput): UnlockResult =
        vaultMutex.withLock {
            val loaded = ensureLoaded()
            if (loaded is VaultResult.Failure) {
                UnlockResult.Failure(loaded.error)
            } else {
                when (machine.state.value) {
                    VaultState.Unlocked -> UnlockResult.Success
                    is VaultState.Locked -> unlockLocked(pin)
                    VaultState.NotCreated,
                    VaultState.Initializing,
                    is VaultState.Unrecoverable,
                    -> UnlockResult.Failure(VaultError.InvalidState)
                }
            }
        }

    private suspend fun unlockLocked(pin: PinInput): UnlockResult {
        val digits = copyDigits(pin) ?: return UnlockResult.Failure(VaultError.InvalidState)
        try {
            return rejection(digits) ?: unlock(digits)
        } finally {
            digits.fill('\u0000')
        }
    }

    private suspend fun unlock(digits: CharArray): UnlockResult =
        VaultUnlock(machine, policy, dispatchers, sessions, timer, components()).run(digits)

    /** An incomplete PIN, or an active wait: both end the call before anything is counted. */
    private fun rejection(digits: CharArray): UnlockResult? =
        if (digits.size != policy.pinLength) {
            UnlockResult.Failure(VaultError.InvalidState)
        } else {
            timer.remaining()?.let { UnlockResult.LockedOut(it) }
        }

    /** Copies the digits out of [input], inside the borrow; `null` when the input is closed. */
    private fun copyDigits(input: PinInput): CharArray? =
        try {
            input.useChars { chars, length -> chars.copyOf(length) }
        } catch (@Suppress("SwallowedException") e: IllegalStateException) {
            // Closed input: the message is not inspected.
            null
        }

    /**
     * Synchronous and a no-op unless `Unlocked`; see [VaultLocker]. Does not wait for the vault mutex.
     */
    override fun lock(reason: LockReason) = locker.lock(reason)

    /** Cheap enough for every touch or keystroke; see [AutoLock]. Has no effect unless a session runs. */
    override fun onUserInteraction() = autoLock.onUserInteraction(running = sessions.current != null)
}
