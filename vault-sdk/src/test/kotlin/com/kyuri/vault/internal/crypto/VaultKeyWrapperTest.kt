package com.kyuri.vault.internal.crypto

import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class VaultKeyWrapperTest {
    private val wrapper = VaultKeyWrapper()
    private val kek = testKey(1)
    private val vaultKey = testKey(100)
    private val integrityFailure = VaultResult.Failure(VaultError.IntegrityFailure)

    private fun unwrapped(wrapped: ByteArray) = (wrapper.unwrap(kek, wrapped) as VaultResult.Success).value

    @Test
    fun `the wrapped value is 61 bytes with version 1 first`() {
        val wrapped = wrapper.wrap(kek, vaultKey)
        assertEquals(61, wrapped.size)
        assertEquals(0x01, wrapped[0].toInt())
    }

    @Test
    fun `round trip returns the original Vault Key`() {
        assertArrayEquals(vaultKey, unwrapped(wrapper.wrap(kek, vaultKey)))
    }

    @Test
    fun `a different KEK fails with an integrity failure`() {
        val wrapped = wrapper.wrap(kek, vaultKey)
        assertEquals(integrityFailure, wrapper.unwrap(testKey(2), wrapped))
    }

    @Test
    fun `each of the 61 bytes changed in turn fails`() {
        val wrapped = wrapper.wrap(kek, vaultKey)
        assertEquals(61, wrapped.size)
        for (i in wrapped.indices) {
            val changed = wrapped.copyOf().also { it[i] = (it[i].toInt() xor 0x01).toByte() }
            assertEquals(integrityFailure, wrapper.unwrap(kek, changed), "byte $i")
        }
    }

    @Test
    fun `a wrapped value of any other length fails, including truncation by 1, 16 and all but 28 bytes`() {
        val wrapped = wrapper.wrap(kek, vaultKey)
        for (removed in listOf(1, 16, wrapped.size - 28)) {
            val truncated = wrapped.copyOf(wrapped.size - removed)
            assertEquals(integrityFailure, wrapper.unwrap(kek, truncated), "removed $removed")
        }
        for (length in 0 until wrapped.size) {
            assertEquals(integrityFailure, wrapper.unwrap(kek, wrapped.copyOf(length)), "length $length")
        }
        assertEquals(integrityFailure, wrapper.unwrap(kek, wrapped + 0))
    }

    @Test
    fun `an unknown version fails`() {
        for (version in listOf(0x00, 0x02, 0xFF)) {
            val wrapped = wrapper.wrap(kek, vaultKey).also { it[0] = version.toByte() }
            assertEquals(integrityFailure, wrapper.unwrap(kek, wrapped), "version $version")
        }
    }

    @Test
    fun `the AAD is kyuri slash vk-wrap slash v1`() {
        // A value sealed with the primitive and the hand-written AAD unwraps; one with another AAD does not.
        val good = byteArrayOf(0x01) + AesGcm().encrypt(kek, vaultKey, "kyuri/vk-wrap/v1".toByteArray())
        assertArrayEquals(vaultKey, unwrapped(good))
        val other = byteArrayOf(0x01) + AesGcm().encrypt(kek, vaultKey, "kyuri/vk-wrap/v2".toByteArray())
        assertEquals(integrityFailure, wrapper.unwrap(kek, other))
    }

    @Test
    fun `an AAD altered in any byte position fails`() {
        val aad = "kyuri/vk-wrap/v1".toByteArray()
        for (i in aad.indices) {
            val altered = aad.copyOf().also { it[i] = (it[i].toInt() xor 0x01).toByte() }
            val wrapped = byteArrayOf(0x01) + AesGcm().encrypt(kek, vaultKey, altered)
            assertEquals(integrityFailure, wrapper.unwrap(kek, wrapped), "AAD byte $i")
        }
    }

    @Test
    fun `wrapping the same Vault Key twice gives different IVs and different values`() {
        val first = wrapper.wrap(kek, vaultKey)
        val second = wrapper.wrap(kek, vaultKey)
        assertNotEquals(first.copyOfRange(1, 13).toList(), second.copyOfRange(1, 13).toList())
        assertNotEquals(first.toList(), second.toList())
        assertArrayEquals(vaultKey, unwrapped(first))
        assertArrayEquals(vaultKey, unwrapped(second))
    }

    @Test
    fun `100000 wraps with one KEK give 100000 distinct 12-byte IVs`() {
        val ivs = HashSet<List<Byte>>()
        repeat(100_000) { ivs += wrapper.wrap(kek, vaultKey).copyOfRange(1, 13).toList() }
        assertEquals(100_000, ivs.size)
    }

    @Test
    fun `a Vault Key that is not 32 bytes is a programming error`() {
        assertThrows(IllegalArgumentException::class.java) {
            wrapper.wrap(kek, ByteArray(31))
        }
    }
}
