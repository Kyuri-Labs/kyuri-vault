package com.kyuri.vault

/** Lifecycle state of the vault as observed through [KyuriVault.state]. */
public sealed interface VaultState {
    /** Initial value while the SDK inspects the device; no operation is available yet. */
    public data object Initializing : VaultState

    /** No vault has been created on this device yet. */
    public data object NotCreated : VaultState

    /**
     * A vault exists and its keys are not in memory; the app shows the unlock screen.
     *
     * [biometricEnabled] and [biometricInvalidated] are always `false` until biometric unlock arrives; they exist
     * now so adding it does not change this type. [lockout] is `null` when no failed attempt is pending.
     */
    public data class Locked(
        val biometricEnabled: Boolean,
        val biometricInvalidated: Boolean,
        val lockout: Lockout?,
    ) : VaultState

    /** The vault is open: its keys are in memory. */
    public data object Unlocked : VaultState

    /**
     * No PIN can ever open this vault. The only exit is `VaultSetup.resetUnrecoverable`, which destroys the data
     * on this device.
     */
    public data class Unrecoverable(val reason: UnrecoverableReason) : VaultState
}

/**
 * Failed-attempt bookkeeping shown while [VaultState.Locked].
 *
 * @property failedAttempts consecutive failed PIN attempts so far.
 * @property waiting true while attempts are rejected; the remaining time is in
 * `VaultSession.lockoutCountdown`.
 * @property attemptsBeforeLockout free attempts left before the next wait starts.
 * @property wipeAtAttempt attempt number at which the vault is wiped, or `null` when the wipe is off.
 */
public data class Lockout(
    val failedAttempts: Int,
    val waiting: Boolean,
    val attemptsBeforeLockout: Int,
    val wipeAtAttempt: Int?,
)

/** Why a vault is [VaultState.Unrecoverable]. */
public enum class UnrecoverableReason {
    /** `vault.keys` and its recovery copy are both unreadable. */
    KEYS_FILE_CORRUPTED,

    /** The device-bound Keystore key is missing or permanently invalidated. */
    KEY_INVALIDATED,

    /** The failed-attempts counter cannot be verified, so no attempt can be counted safely. */
    ATTEMPTS_MAC_UNVERIFIABLE,
}
