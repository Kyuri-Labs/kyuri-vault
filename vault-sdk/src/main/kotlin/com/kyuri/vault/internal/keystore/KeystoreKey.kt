package com.kyuri.vault.internal.keystore

import com.kyuri.vault.VaultResult

/**
 * Lifecycle of one Keystore key, by alias. Test seam: the Android Keystore cannot run on the JVM, so unit tests of the
 * state machine, the loader and the eraser use a fake; the only production implementations are [KeystoreHmacKey] and
 * [DeviceSecretKey].
 */
internal interface KeystoreKey {
    /** Generates the key; `AlreadyCreated` if the alias is in use. */
    suspend fun create(): VaultResult<Unit>

    /** Whether the key exists. A missing key is `Success(false)`, not an error. */
    suspend fun exists(): VaultResult<Boolean>

    /** Removes the key. Deleting a missing key succeeds. */
    suspend fun delete(): VaultResult<Unit>
}

/**
 * A [KeystoreKey] that also computes an HMAC (the attempts key). Test seam: the only production implementation is
 * [KeystoreHmacKey].
 */
internal interface MacKeystoreKey : KeystoreKey, MacComputer
