package com.kyuri.vault

/**
 * Outcome of a fallible SDK operation: a [Success] with a value, or a [Failure] with a [VaultError].
 *
 * Expected failures (integrity, storage, Keystore, memory, state) are returned as [Failure]; exceptions are
 * reserved for programming errors, and cancellation always propagates as `CancellationException`.
 */
public sealed interface VaultResult<out T> {
    /** The operation succeeded with [value]. */
    public data class Success<T>(val value: T) : VaultResult<T>

    /** The operation failed for the reason in [error]. */
    public data class Failure(val error: VaultError) : VaultResult<Nothing>
}
