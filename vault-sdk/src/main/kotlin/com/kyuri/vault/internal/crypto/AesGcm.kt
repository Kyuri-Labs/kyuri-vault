package com.kyuri.vault.internal.crypto

import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import java.security.SecureRandom
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM over `Cipher("AES/GCM/NoPadding")` with a 128-bit tag.
 *
 * The sealed form is `IV (12) ‖ ciphertext ‖ tag (16)`. Every [encrypt] call draws a new 96-bit IV from
 * [random] at the moment of encryption; no function of this class takes an IV from its caller, so an IV can
 * never be supplied or reused through the API. [random] is a constructor parameter only so that unit tests
 * can replay the published IVs of the test vectors; production code uses the default.
 *
 * The key is copied into a short-lived `SecretKeySpec` for one operation. The provider keeps its own copy,
 * which the SDK cannot clear (accepted residual risk, design D6). The caller owns and zeroes the key.
 */
internal class AesGcm(
    private val random: SecureRandom = SecureRandom(),
) {
    /**
     * Encrypts [plaintext] under [key] with [aad] and returns `IV ‖ ciphertext ‖ tag`.
     *
     * @throws IllegalArgumentException if [key] is not 32 bytes.
     */
    fun encrypt(key: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray {
        require(key.size == KEY_LENGTH) { "AES-256 key must be 32 bytes" }
        val iv = ByteArray(IV_LENGTH)
        random.nextBytes(iv)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad)
        val ciphertextAndTag = cipher.doFinal(plaintext)
        val sealed = iv + ciphertextAndTag
        ciphertextAndTag.fill(0)
        return sealed
    }

    /**
     * Decrypts a value in the form `IV ‖ ciphertext ‖ tag`.
     *
     * Returns [VaultError.IntegrityFailure] when [sealed] is shorter than [MIN_SEALED_LENGTH] (nothing is
     * decrypted) or when the tag does not verify (wrong key, wrong [aad] or altered bytes). No plaintext is
     * exposed on failure.
     *
     * @throws IllegalArgumentException if [key] is not 32 bytes.
     */
    fun decrypt(key: ByteArray, sealed: ByteArray, aad: ByteArray): VaultResult<ByteArray> {
        require(key.size == KEY_LENGTH) { "AES-256 key must be 32 bytes" }
        if (sealed.size < MIN_SEALED_LENGTH) return VaultResult.Failure(VaultError.IntegrityFailure)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val iv = sealed.copyOfRange(0, IV_LENGTH)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad)
        return try {
            VaultResult.Success(cipher.doFinal(sealed, IV_LENGTH, sealed.size - IV_LENGTH))
        } catch (_: BadPaddingException) {
            // AEADBadTagException is a BadPaddingException: tag, AAD or ciphertext does not match.
            VaultResult.Failure(VaultError.IntegrityFailure)
        }
    }

    internal companion object {
        const val KEY_LENGTH: Int = 32
        const val IV_LENGTH: Int = 12
        const val TAG_LENGTH: Int = 16

        /** The shortest valid sealed value: an IV and a tag around an empty ciphertext. */
        const val MIN_SEALED_LENGTH: Int = IV_LENGTH + TAG_LENGTH

        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = TAG_LENGTH * 8
    }
}
