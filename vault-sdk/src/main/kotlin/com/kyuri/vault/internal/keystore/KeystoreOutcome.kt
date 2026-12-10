package com.kyuri.vault.internal.keystore

import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult

/**
 * Result of using a Keystore key. It is a [VaultResult] with one extra case, [DeviceLocked], because the unlock
 * flow (design D5) must tell the Keystore's refusal for a locked device apart from every other failure: only that
 * refusal proves that no PIN was checked, so only it may give the attempt back.
 *
 * [DeviceLocked] is produced only by [classifyKeystoreFailure] when the platform reports exactly that refusal.
 * Everything else, including `UserNotAuthenticatedException`, is a [Failure].
 */
internal sealed interface KeystoreOutcome<out T> {
    /** The operation succeeded. The caller owns [value] and zeroes it when it is a secret. */
    class Success<out T>(val value: T) : KeystoreOutcome<T> {
        override fun toString(): String = "Success(***)"
    }

    /** The Keystore refused the key because the device is locked (and for no other reason). */
    data object DeviceLocked : KeystoreOutcome<Nothing>

    /** Any other failure, already mapped to a typed error. */
    data class Failure(val error: VaultError) : KeystoreOutcome<Nothing>
}

/** The public view of an outcome: [KeystoreOutcome.DeviceLocked] becomes [VaultError.Locked]. */
internal fun <T> KeystoreOutcome<T>.toVaultResult(): VaultResult<T> =
    when (this) {
        is KeystoreOutcome.Success -> VaultResult.Success(value)
        KeystoreOutcome.DeviceLocked -> VaultResult.Failure(VaultError.Locked)
        is KeystoreOutcome.Failure -> VaultResult.Failure(error)
    }
