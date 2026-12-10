package com.kyuri.vault.setup

import com.kyuri.vault.VaultResult
import com.kyuri.vault.keypad.PinInput

/** Vault creation. Obtained from `KyuriVault.setup`; only the SDK implements it. */
public interface VaultSetup {
    /**
     * Checks [pin] against the length and the trivial-PIN rules. Pure and cheap: safe on the main thread.
     * The SDK borrows [pin]; the caller keeps ownership and closes it.
     */
    public fun validatePin(pin: PinInput): PinValidation

    /**
     * Creates the vault: generates the keys, records the policy KDF parameters, creates the Keystore keys and writes
     * the key file. Main-safe. The SDK borrows [pin] and [confirmation]; the caller closes them.
     *
     * Errors: `WeakPin`, `PinMismatch`, `UnrecoverableNotAcknowledged`, `AlreadyCreated`, `InvalidState`,
     * `InsufficientMemory`, `KeyInvalidated`, `Locked` (the device is locked and the Keystore refused), `Storage`.
     */
    public suspend fun create(
        pin: PinInput,
        confirmation: PinInput,
        acknowledgedUnrecoverable: Boolean,
    ): VaultResult<Unit>

    /**
     * DESTRUCTIVE. Valid only in `VaultState.Unrecoverable`: permanently deletes the database, the key file and
     * the Keystore keys, then moves to `VaultState.NotCreated`. [confirmation] must equal the typed phrase
     * exactly (no trimming, no case folding). Not cancellable once started. Main-safe.
     *
     * Errors: `ConfirmationMismatch`, `InvalidState` (any other state), `Storage`.
     */
    public suspend fun resetUnrecoverable(confirmation: String): VaultResult<Unit>
}

/** Result of [VaultSetup.validatePin]. */
public sealed interface PinValidation {
    /** The PIN is complete and matches no trivial pattern. */
    public data object Valid : PinValidation

    /** The PIN has fewer digits than the policy requires. */
    public data object Incomplete : PinValidation

    /** The PIN is complete but matches the trivial pattern [reason]. */
    public data class Trivial(val reason: TrivialPinReason) : PinValidation
}

/** Why a complete PIN is rejected as trivial. */
public enum class TrivialPinReason {
    /** One distinct digit, such as 111111. */
    ALL_SAME,

    /** Each digit is the previous one plus or minus one, such as 123456 or 654321. */
    SEQUENCE,

    /** A repeating block of two or three digits, such as 121212 or 123123. */
    REPETITION,

    /** A commonly chosen PIN. */
    COMMON,
}
