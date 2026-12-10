package com.kyuri.vault.internal.crypto

import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.keystore.DeviceSecretProvider
import com.kyuri.vault.internal.keystore.KeystoreOutcome
import com.kyuri.vault.policy.KdfParams
import java.security.SecureRandom

/**
 * The key hierarchy of design D3:
 *
 * | Value | Construction |
 * |---|---|
 * | `pin_secret` | Argon2id over the PIN, [SALT_LENGTH]-byte salt and the policy `kdf`, 32 bytes |
 * | `device_secret` | Keystore HMAC over `salt ‖ "kyuri/device/v1"` |
 * | KEK | HKDF-SHA256(IKM = `pin_secret ‖ device_secret`, salt = `salt`, info = `kyuri/kek-pin/v1`, 32 bytes) |
 * | Vault Key | 32 random bytes |
 * | DB key | HKDF-SHA256(IKM = VK, salt = empty, info = `kyuri/db/v1`, 32 bytes) |
 * | Field key | HKDF-SHA256(IKM = VK, salt = empty, info = `kyuri/field/v1`, 32 bytes) |
 *
 * Both secrets enter the KEK, so neither the PIN alone nor the Keystore key alone produces it.
 * Every array this class returns belongs to the caller, who zeroes it; every intermediate array is zeroed here.
 * [random] only exists so tests can inject a source; production uses the default [SecureRandom].
 */
internal class KeyHierarchy(
    private val argon2Kdf: Argon2Kdf,
    private val deviceSecret: DeviceSecretProvider,
    private val random: SecureRandom = SecureRandom(),
) {
    /** A new random [SALT_LENGTH]-byte salt, one per vault. */
    fun newSalt(): ByteArray = randomBytes(SALT_LENGTH)

    /** A new random 32-byte Vault Key. */
    fun newVaultKey(): ByteArray = randomBytes(KEY_LENGTH)

    /**
     * PIN -> Argon2id -> Keystore -> KEK. Returns the 32-byte KEK, or the typed failure of the first step
     * that fails (`KeyInvalidated`, `Locked`, `Storage`, `InsufficientMemory`). The Keystore is asked first, so
     * a locked device or a missing key fails before any 64 MiB derivation.
     *
     * `Failure(Locked)` from this function means exactly one thing: the Keystore refused the device secret
     * because the device is locked ([KeystoreOutcome.DeviceLocked]). No other step returns `Locked`, so the unlock
     * flow (design D5) can rely on it to give the attempt back; a test pins this.
     *
     * The caller owns [pin] and zeroes it.
     */
    suspend fun deriveKek(pin: CharArray, salt: ByteArray, params: KdfParams): VaultResult<ByteArray> {
        requireSalt(salt)
        return when (val device = deviceSecret.compute(salt)) {
            KeystoreOutcome.DeviceLocked -> VaultResult.Failure(VaultError.Locked)
            is KeystoreOutcome.Failure -> VaultResult.Failure(device.error)
            is KeystoreOutcome.Success ->
                try {
                    kekWithDeviceSecret(pin, salt, params, device.value)
                } finally {
                    device.value.fill(0)
                }
        }
    }

    private suspend fun kekWithDeviceSecret(
        pin: CharArray,
        salt: ByteArray,
        params: KdfParams,
        device: ByteArray,
    ): VaultResult<ByteArray> =
        when (val pinSecret = argon2Kdf.derive(pin, salt, params)) {
            is VaultResult.Failure -> pinSecret
            is VaultResult.Success ->
                try {
                    VaultResult.Success(kekFromSecrets(pinSecret.value, device, salt))
                } finally {
                    pinSecret.value.fill(0)
                }
        }

    /** The KEK from the two secrets. Either one different gives a different KEK. */
    fun kekFromSecrets(pinSecret: ByteArray, deviceSecret: ByteArray, salt: ByteArray): ByteArray {
        requireSalt(salt)
        val ikm = pinSecret + deviceSecret
        try {
            return Hkdf.derive(ikm, salt, KEK_INFO, KEY_LENGTH)
        } finally {
            ikm.fill(0)
        }
    }

    /** The SQLCipher key (before [com.kyuri.vault.internal.storage.RawDatabaseKey] encodes it). */
    fun deriveDbKey(vaultKey: ByteArray): ByteArray = Hkdf.derive(vaultKey, NO_SALT, DB_INFO, KEY_LENGTH)

    /** The AES-256-GCM key for sensitive fields. */
    fun deriveFieldKey(vaultKey: ByteArray): ByteArray = Hkdf.derive(vaultKey, NO_SALT, FIELD_INFO, KEY_LENGTH)

    private fun randomBytes(length: Int): ByteArray = ByteArray(length).also(random::nextBytes)

    private fun requireSalt(salt: ByteArray) = require(salt.size == SALT_LENGTH) { "salt must be 16 bytes" }

    internal companion object {
        const val SALT_LENGTH: Int = 16
        const val KEY_LENGTH: Int = 32

        private val NO_SALT = ByteArray(0)
        private val KEK_INFO = "kyuri/kek-pin/v1".toByteArray(Charsets.US_ASCII)
        private val DB_INFO = "kyuri/db/v1".toByteArray(Charsets.US_ASCII)
        private val FIELD_INFO = "kyuri/field/v1".toByteArray(Charsets.US_ASCII)
    }
}
