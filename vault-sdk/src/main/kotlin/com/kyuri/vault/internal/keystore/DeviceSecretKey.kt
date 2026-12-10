package com.kyuri.vault.internal.keystore

import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultDispatchers

/**
 * Source of the device secret. It exists so that unit tests can give `KeyHierarchy` a fake secret without a
 * Keystore (the only other implementation is [DeviceSecretKey]).
 */
internal interface DeviceSecretProvider {
    /**
     * Returns the 32-byte device secret for [salt]. The caller zeroes the returned array. A locked device is
     * [KeystoreOutcome.DeviceLocked], distinct from every other failure.
     */
    suspend fun compute(salt: ByteArray): KeystoreOutcome<ByteArray>
}

/**
 * The device-bound HMAC-SHA256 key `kyuri_vault_pin_v1` and the device secret it produces:
 * `HMAC(salt ‖ "kyuri/device/v1")` (design D3, D5).
 *
 * It is a [KeystoreHmacKey] that is usable only while the device is unlocked (design D12), so a hooked process
 * cannot ask for the secret while the phone is locked. The Keystore's refusal for a locked device is reported as
 * [KeystoreOutcome.DeviceLocked]; a missing or permanently invalidated key as `KeyInvalidated`; any other Keystore
 * failure as `Storage(IO)`.
 */
internal class DeviceSecretKey(
    dispatchers: VaultDispatchers,
    simulateStrongBoxUnavailable: Boolean = false,
) : DeviceSecretProvider, KeystoreKey {
    private val key = KeystoreHmacKey(
        alias = ALIAS,
        unlockedDeviceRequired = true,
        dispatchers = dispatchers,
        simulateStrongBoxUnavailable = simulateStrongBoxUnavailable,
    )

    /** True when the last [create] had to fall back from StrongBox to the TEE. For tests. */
    internal val usedTeeFallback: Boolean get() = key.usedTeeFallback

    /** Generates the key; `AlreadyCreated` if the alias is in use. */
    override suspend fun create(): VaultResult<Unit> = key.create()

    /** Whether the key exists. */
    override suspend fun exists(): VaultResult<Boolean> = key.exists()

    override suspend fun compute(salt: ByteArray): KeystoreOutcome<ByteArray> {
        val input = salt + LABEL
        return key.compute(input)
    }

    /** Removes the key. Used by tests and by creation rollback. Deleting a missing key succeeds. */
    override suspend fun delete(): VaultResult<Unit> = key.delete()

    internal companion object {
        const val ALIAS: String = KeystoreHmacKey.PIN_ALIAS
        const val KEYSTORE: String = KeystoreHmacKey.KEYSTORE

        /** Domain separation label of the device secret (design D3). */
        private val LABEL: ByteArray = "kyuri/device/v1".toByteArray(Charsets.US_ASCII)
    }
}
