package com.kyuri.vault

import com.kyuri.vault.entries.ValidationReport
import com.kyuri.vault.setup.TrivialPinReason

/**
 * Expected failures of SDK operations. No entry carries key material, PIN digits, plaintext or internal
 * details such as paths or Keystore aliases: its text form is its name plus its public fields.
 */
public sealed interface VaultError {
    /** The vault is locked, or locked while the operation was running. */
    public data object Locked : VaultError

    /** A vault already exists on this device. */
    public data object AlreadyCreated : VaultError

    /** An `AuthToken` is expired, already used, or issued for another purpose. */
    public data object AuthTokenInvalid : VaultError

    /** The PIN and its confirmation differ. */
    public data object PinMismatch : VaultError

    /**
     * The PIN is not acceptable: [reason] names the trivial pattern it matches, or is `null` when the PIN is
     * incomplete (shorter than the policy's `pinLength`).
     */
    public data class WeakPin(val reason: TrivialPinReason?) : VaultError

    /** The user has not acknowledged that the vault cannot be recovered. */
    public data object UnrecoverableNotAcknowledged : VaultError

    /** A draft is not valid; [report] lists every problem. It carries no secret value. */
    public data class Validation(val report: ValidationReport) : VaultError

    /** The requested item does not exist. */
    public data object NotFound : VaultError

    /** The device-bound Keystore key is missing or permanently invalidated. */
    public data object KeyInvalidated : VaultError

    /** An integrity check failed: GCM tag, associated data or attempts MAC. */
    public data object IntegrityFailure : VaultError

    /** Storage failed for the reason in [problem]. */
    public data class Storage(val problem: StorageProblem) : VaultError

    /** The backup password is wrong. */
    public data object BackupWrongPassword : VaultError

    /** The backup file is damaged or is not a backup. */
    public data object BackupCorrupted : VaultError

    /** The backup was written with a format [version] this SDK does not read. */
    public data class BackupUnsupportedVersion(val version: Int) : VaultError

    /** A confirmation phrase does not match. */
    public data object ConfirmationMismatch : VaultError

    /** The memory for a key derivation could not be allocated; KDF parameters are never lowered. */
    public data object InsufficientMemory : VaultError

    /** The operation is not valid in the current `VaultState`, for example unlocking while `NotCreated`. */
    public data object InvalidState : VaultError
}

/** Why a storage operation failed, without paths or driver messages. */
public enum class StorageProblem {
    /** There is no space left on the device. */
    DISK_FULL,

    /** A file could not be read or written. */
    IO,

    /** The database could not be opened or used, for example with a wrong key. */
    DATABASE,
}
