package com.kyuri.vault.internal.crypto

import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.keys.VaultKeyHolder

/**
 * Encrypts and decrypts one sensitive field in the blob format of `docs/architecture/oss-local-database.md`
 * section 3: `ver (1) ‖ IV (12) ‖ ciphertext ‖ tag (16)` with `ver = 0x01`.
 *
 * The AAD is `entry_id ‖ ":" ‖ column ‖ ":" ‖ ver` (UTF-8 text around the single version byte `0x01`), so a blob
 * copied to another entry or column fails verification. The key is the field key, lent by [fieldKey] for the
 * duration of one call. Zeroing the plaintext arrays is the caller's job (ownership rules of the SDK API).
 */
internal class FieldCipher(
    private val fieldKey: VaultKeyHolder,
    private val aesGcm: AesGcm = AesGcm(),
) {
    /**
     * Returns the blob for [plaintext], with a new random IV on every call.
     *
     * @throws IllegalArgumentException if [entryId] or [column] is empty or contains `:`.
     * @throws IllegalStateException if the field key has been released.
     */
    fun encrypt(entryId: String, column: String, plaintext: ByteArray): ByteArray {
        val aad = aad(entryId, column)
        val sealed = fieldKey.use { key -> aesGcm.encrypt(key, plaintext, aad) }
        return byteArrayOf(VERSION) + sealed
    }

    /**
     * Decrypts [blob] written for [entryId] and [column].
     *
     * Returns [VaultError.IntegrityFailure], without attempting decryption, when the blob is shorter than
     * [MIN_BLOB_LENGTH] or its version is not `0x01`; and when the tag does not verify.
     *
     * @throws IllegalArgumentException if [entryId] or [column] is empty or contains `:`.
     * @throws IllegalStateException if the field key has been released.
     */
    fun decrypt(entryId: String, column: String, blob: ByteArray): VaultResult<ByteArray> {
        val aad = aad(entryId, column)
        if (blob.size < MIN_BLOB_LENGTH || blob[0] != VERSION) {
            return VaultResult.Failure(VaultError.IntegrityFailure)
        }
        val sealed = blob.copyOfRange(1, blob.size)
        return fieldKey.use { key -> aesGcm.decrypt(key, sealed, aad) }
    }

    private fun aad(entryId: String, column: String): ByteArray {
        // ':' separates the parts, so it must not appear inside them: ("a:b", "c") and ("a", "b:c") would
        // otherwise produce the same AAD.
        require(entryId.isNotEmpty() && ':' !in entryId) { "entryId must be non-empty and contain no ':'" }
        require(column.isNotEmpty() && ':' !in column) { "column must be non-empty and contain no ':'" }
        return entryId.toByteArray(Charsets.UTF_8) + SEPARATOR + column.toByteArray(Charsets.UTF_8) +
            SEPARATOR + VERSION
    }

    internal companion object {
        const val VERSION: Byte = 0x01

        /** `ver` plus the shortest sealed value: an empty field is exactly this long. */
        const val MIN_BLOB_LENGTH: Int = 1 + AesGcm.MIN_SEALED_LENGTH

        private const val SEPARATOR: Byte = ':'.code.toByte()
    }
}
