package com.kyuri.vault.session

import com.kyuri.vault.VaultError
import com.kyuri.vault.keypad.PinInput
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Duration

/** Unlock and lock. Obtained from `KyuriVault.session`; only the SDK implements it. */
public interface VaultSession {
    /**
     * Verifies [pin] and unlocks. Main-safe and serialized with every other PIN verification; the attempt is
     * counted before the PIN is checked. The SDK borrows [pin]; the caller closes it.
     */
    public suspend fun unlockWithPin(pin: PinInput): UnlockResult

    /** Synchronous: zeroes keys and cancels key-using operations. No-op unless `Unlocked`. */
    public fun lock(reason: LockReason = LockReason.MANUAL)

    /** The app calls it on every touch and on text input; cheap, resets the idle timer. */
    public fun onUserInteraction()

    /** Remaining wait, measured with a monotonic clock. Emits `null` when there is no active wait. */
    public val lockoutCountdown: StateFlow<Duration?>
}

/** Result of [VaultSession.unlockWithPin]. */
public sealed interface UnlockResult {
    /** The vault is unlocked. */
    public data object Success : UnlockResult

    /**
     * The PIN is wrong. [attemptsBeforeLockout] free attempts remain before the next wait; [attemptsBeforeWipe]
     * attempts remain before the wipe, or `null` when the wipe is off.
     */
    public data class WrongPin(val attemptsBeforeLockout: Int, val attemptsBeforeWipe: Int?) : UnlockResult

    /** Attempts are rejected for another [remaining] time. */
    public data class LockedOut(val remaining: Duration) : UnlockResult

    /** The wipe attempt was reached: the vault was destroyed and the state is `NotCreated`. */
    public data object VaultWiped : UnlockResult

    /** The operation failed for [error], for example `InvalidState` outside `Locked`. */
    public data class Failure(val error: VaultError) : UnlockResult
}

/** Why the vault locked. */
public enum class LockReason {
    /** The user asked for it. */
    MANUAL,

    /** No interaction for the auto-lock time. */
    IDLE_TIMEOUT,

    /** The app stayed in the background longer than allowed. */
    BACKGROUND_TIMEOUT,

    /** The failed-attempts limit was reached. */
    TOO_MANY_ATTEMPTS,

    /** The vault was wiped. */
    WIPED,
}
