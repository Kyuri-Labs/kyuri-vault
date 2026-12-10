package com.kyuri.vault.internal.crypto

import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult

/**
 * Wraps the Vault Key with the key-encryption key (KEK) in the format of design D3:
 * `0x01 ‖ IV (12) ‖ AES-256-GCM_KEK(VK, AAD = "kyuri/vk-wrap/v1") ‖ tag (16)`, 61 bytes.
 *
 * Every wrap draws a new random IV inside [AesGcm]. The caller owns and zeroes the KEK and the Vault Key,
 * including the array returned by [unwrap]. The class, [wrap] and [unwrap] are `open` only so that a unit test can
 * observe the KEK that creation and unlock pass in and the Vault Key that unlock gets out, and check that they are
 * zeroed.
 */
internal open class VaultKeyWrapper(
    private val aesGcm: AesGcm = AesGcm(),
) {
    /** Returns the [WRAPPED_LENGTH]-byte wrapped form of [vaultKey]. */
    open fun wrap(kek: ByteArray, vaultKey: ByteArray): ByteArray {
        require(vaultKey.size == VAULT_KEY_LENGTH) { "Vault Key must be 32 bytes" }
        val sealed = aesGcm.encrypt(kek, vaultKey, AAD)
        return byteArrayOf(VERSION) + sealed
    }

    /**
     * Unwraps [wrapped] with [kek].
     *
     * Returns [VaultError.IntegrityFailure] when the length is not [WRAPPED_LENGTH], the version is not `0x01`,
     * or the tag does not verify (wrong KEK or any altered byte). Nothing is decrypted in the first two cases.
     */
    open fun unwrap(kek: ByteArray, wrapped: ByteArray): VaultResult<ByteArray> {
        if (wrapped.size != WRAPPED_LENGTH || wrapped[0] != VERSION) {
            return VaultResult.Failure(VaultError.IntegrityFailure)
        }
        val sealed = wrapped.copyOfRange(1, wrapped.size)
        // The length check above fixes the plaintext length at 32 bytes (GCM adds exactly 28 bytes).
        return aesGcm.decrypt(kek, sealed, AAD)
    }

    internal companion object {
        const val VERSION: Byte = 0x01
        const val VAULT_KEY_LENGTH: Int = 32
        const val WRAPPED_LENGTH: Int = 1 + AesGcm.IV_LENGTH + VAULT_KEY_LENGTH + AesGcm.TAG_LENGTH

        /** Associated data that binds the wrapped value to its purpose and format version. */
        private val AAD: ByteArray = "kyuri/vk-wrap/v1".toByteArray(Charsets.US_ASCII)
    }
}
