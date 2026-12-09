package com.kyuri.vault.internal.crypto

import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.keys.VaultKeyHolder
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Modifier

class FieldCipherTest {
    private val key = testKey(7)
    private val holder = VaultKeyHolder(key.copyOf())
    private val cipher = FieldCipher(holder)
    private val plaintext = "correct horse battery staple".toByteArray()
    private val integrityFailure = VaultResult.Failure(VaultError.IntegrityFailure)

    private fun decrypted(entry: String, column: String, blob: ByteArray) =
        (cipher.decrypt(entry, column, blob) as VaultResult.Success).value

    private fun ivOf(blob: ByteArray): List<Byte> = blob.copyOfRange(1, 13).toList()

    // --- Field encryption format ---

    @Test
    fun `the blob is ver, IV, ciphertext and tag`() {
        val blob = cipher.encrypt("entry-1", "password_enc", plaintext)
        assertEquals(0x01, blob[0].toInt())
        assertEquals(1 + 12 + plaintext.size + 16, blob.size)
        assertArrayEquals(plaintext, decrypted("entry-1", "password_enc", blob))
    }

    @Test
    fun `the AAD is entry_id, colon, column, colon, ver byte`() {
        // Encrypt with the primitive and a hand-written AAD, then read it through the field cipher.
        val aad = "entry-1".toByteArray() + ':'.code.toByte() + "password_enc".toByteArray() +
            ':'.code.toByte() + 0x01.toByte()
        val sealed = AesGcm().encrypt(key, plaintext, aad)
        val blob = byteArrayOf(0x01) + sealed
        assertArrayEquals(plaintext, decrypted("entry-1", "password_enc", blob))
    }

    @Test
    fun `an empty value gives a 29-byte blob that decrypts to an empty value`() {
        val blob = cipher.encrypt("e", "c", ByteArray(0))
        assertEquals(29, blob.size)
        assertEquals(0, decrypted("e", "c", blob).size)
    }

    @Test
    fun `a blob moved to another entry fails`() {
        val blob = cipher.encrypt("entry-1", "password_enc", plaintext)
        assertEquals(integrityFailure, cipher.decrypt("entry-2", "password_enc", blob))
    }

    @Test
    fun `a blob moved to another column fails`() {
        val blob = cipher.encrypt("entry-1", "password_enc", plaintext)
        assertEquals(integrityFailure, cipher.decrypt("entry-1", "notes_enc", blob))
    }

    @Test
    fun `a blob of 28 bytes fails before decryption`() {
        assertEquals(integrityFailure, cipher.decrypt("e", "c", ByteArray(28).also { it[0] = 0x01 }))
    }

    @Test
    fun `an empty blob fails`() {
        assertEquals(integrityFailure, cipher.decrypt("e", "c", ByteArray(0)))
    }

    @Test
    fun `an unknown version fails even when the rest is valid`() {
        for (version in listOf(0x00, 0x02, 0x7F, 0xFF)) {
            val blob = cipher.encrypt("e", "c", plaintext)
            blob[0] = version.toByte()
            assertEquals(integrityFailure, cipher.decrypt("e", "c", blob), "version $version")
        }
    }

    @Test
    fun `a different field key fails`() {
        val blob = cipher.encrypt("e", "c", plaintext)
        val other = FieldCipher(VaultKeyHolder(testKey(8)))
        assertEquals(integrityFailure, other.decrypt("e", "c", blob))
    }

    @Test
    fun `every single-byte change of the blob fails`() {
        val blob = cipher.encrypt("e", "c", plaintext)
        for (i in blob.indices) {
            val changed = blob.copyOf().also { it[i] = (it[i].toInt() xor 0x01).toByte() }
            assertEquals(integrityFailure, cipher.decrypt("e", "c", changed), "byte $i")
        }
    }

    @Test
    fun `entry id and column that would make the AAD ambiguous are programming errors`() {
        assertThrows(IllegalArgumentException::class.java) { cipher.encrypt("a:b", "c", plaintext) }
        assertThrows(IllegalArgumentException::class.java) { cipher.encrypt("a", "b:c", plaintext) }
        assertThrows(IllegalArgumentException::class.java) { cipher.encrypt("", "c", plaintext) }
        assertThrows(IllegalArgumentException::class.java) { cipher.decrypt("a", "", ByteArray(40)) }
    }

    @Test
    fun `a released field key fails as a programming error`() {
        holder.release()
        assertThrows(IllegalStateException::class.java) { cipher.encrypt("e", "c", plaintext) }
        assertThrows(IllegalStateException::class.java) { cipher.decrypt("e", "c", ByteArray(40).also { it[0] = 1 }) }
    }

    // --- Random IV on every encryption ---

    @Test
    fun `the same plaintext twice gives different IVs and ciphertexts and both decrypt`() {
        val first = cipher.encrypt("e", "c", plaintext)
        val second = cipher.encrypt("e", "c", plaintext)
        assertNotEquals(ivOf(first), ivOf(second))
        assertNotEquals(first.copyOfRange(13, first.size).toList(), second.copyOfRange(13, second.size).toList())
        assertArrayEquals(plaintext, decrypted("e", "c", first))
        assertArrayEquals(plaintext, decrypted("e", "c", second))
    }

    @Test
    fun `rewriting a stored value gives a new IV`() {
        val stored = cipher.encrypt("e", "c", plaintext)
        val storedIv = ivOf(stored)
        val rewritten = cipher.encrypt("e", "c", decrypted("e", "c", stored))
        assertNotEquals(storedIv, ivOf(rewritten))
    }

    @Test
    fun `100000 encryptions with one key give 100000 distinct 12-byte IVs`() {
        val ivs = HashSet<List<Byte>>()
        val value = ByteArray(8)
        repeat(100_000) {
            val iv = ivOf(cipher.encrypt("e", "c", value))
            assertEquals(12, iv.size)
            ivs += iv
        }
        assertEquals(100_000, ivs.size)
    }

    @Test
    fun `no encryption function accepts an IV`() {
        // The IV is drawn inside AesGcm.encrypt: the primitive takes exactly key, plaintext and AAD; the field
        // cipher takes entry, column and plaintext; the wrapper takes KEK and Vault Key.
        assertEquals(listOf(listOf("[B", "[B", "[B")), publicSignatures(AesGcm::class.java, "encrypt"))
        assertEquals(
            listOf(listOf("java.lang.String", "java.lang.String", "[B")),
            publicSignatures(FieldCipher::class.java, "encrypt"),
        )
        assertEquals(listOf(listOf("[B", "[B")), publicSignatures(VaultKeyWrapper::class.java, "wrap"))
        // Nothing else is public, so there is no other path to sealed data.
        assertEquals(setOf("encrypt", "decrypt"), publicNames(AesGcm::class.java))
        assertEquals(setOf("encrypt", "decrypt"), publicNames(FieldCipher::class.java))
        assertEquals(setOf("wrap", "unwrap"), publicNames(VaultKeyWrapper::class.java))
    }

    @Test
    fun `an AAD altered in any byte position fails`() {
        val aesGcm = AesGcm()
        val aad = "entry-1".toByteArray() + ':'.code.toByte() + "password_enc".toByteArray() +
            ':'.code.toByte() + 0x01.toByte()
        val sealed = aesGcm.encrypt(key, plaintext, aad)
        assertTrue(aesGcm.decrypt(key, sealed, aad) is VaultResult.Success)
        for (i in aad.indices) {
            val altered = aad.copyOf().also { it[i] = (it[i].toInt() xor 0x01).toByte() }
            assertEquals(integrityFailure, aesGcm.decrypt(key, sealed, altered), "AAD byte $i")
        }
        assertEquals(integrityFailure, aesGcm.decrypt(key, sealed, aad.copyOf(aad.size - 1)), "AAD shorter")
        assertEquals(integrityFailure, aesGcm.decrypt(key, sealed, aad + 0), "AAD longer")
    }

    @Test
    fun `an entry id or column altered in any character fails`() {
        val blob = cipher.encrypt("entry-1", "password_enc", plaintext)
        for (i in "entry-1".indices) {
            val altered = "entry-1".toCharArray().also { it[i] = if (it[i] == 'z') 'y' else 'z' }.concatToString()
            assertEquals(integrityFailure, cipher.decrypt(altered, "password_enc", blob), "entry char $i")
        }
        for (i in "password_enc".indices) {
            val altered = "password_enc".toCharArray().also { it[i] = if (it[i] == 'z') 'y' else 'z' }.concatToString()
            assertEquals(integrityFailure, cipher.decrypt("entry-1", altered, blob), "column char $i")
        }
    }

    @Test
    fun `a blob truncated at any length fails, including by 1, 16 and all but 28 bytes`() {
        val blob = cipher.encrypt("e", "c", plaintext)
        for (removed in listOf(1, 16, blob.size - 28)) {
            val truncated = blob.copyOf(blob.size - removed)
            assertEquals(integrityFailure, cipher.decrypt("e", "c", truncated), "removed $removed")
        }
        for (length in 0 until blob.size) {
            assertEquals(integrityFailure, cipher.decrypt("e", "c", blob.copyOf(length)), "length $length")
        }
    }

    @Test
    fun `a blob with extra bytes appended fails`() {
        val blob = cipher.encrypt("e", "c", plaintext)
        assertEquals(integrityFailure, cipher.decrypt("e", "c", blob + 0))
    }

    @Test
    fun `plaintext is not exposed on failure`() {
        val blob = cipher.encrypt("e", "c", plaintext)
        val result = cipher.decrypt("e", "other", blob)
        assertFalse(result is VaultResult.Success)
    }

    private fun publicSignatures(type: Class<*>, name: String): List<List<String>> =
        type.declaredMethods
            .filter { Modifier.isPublic(it.modifiers) && it.name == name }
            .map { method -> method.parameterTypes.map { it.name } }

    private fun publicNames(type: Class<*>): Set<String> =
        type.declaredMethods.filter { Modifier.isPublic(it.modifiers) }.map { it.name }.toSet()
}
