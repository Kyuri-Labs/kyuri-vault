package com.kyuri.vault.internal.crypto

import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.TestDispatchers
import com.kyuri.vault.internal.keystore.DeviceSecretProvider
import com.kyuri.vault.internal.keystore.KeystoreOutcome
import com.kyuri.vault.policy.KdfParams
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The key hierarchy of design D3 with a fake device secret and a fake native Argon2.
 *
 * Expected KEK, DB key and field key are recomputed in this file with `javax.crypto.Mac` only (RFC 5869 with a
 * single expansion block, L = 32), never with the SDK's HKDF.
 */
class KeyHierarchyTest {
    private val salt = ByteArray(16) { (it + 1).toByte() }
    private val pinSecret = ByteArray(32) { (it + 10).toByte() }
    private val deviceSecret = ByteArray(32) { (it + 50).toByte() }

    private class FakeDevice(private val result: () -> KeystoreOutcome<ByteArray>) : DeviceSecretProvider {
        var calls = 0
        var lastSalt: ByteArray? = null
        var handedOut: ByteArray? = null

        override suspend fun compute(salt: ByteArray): KeystoreOutcome<ByteArray> {
            calls++
            lastSalt = salt.copyOf()
            return result().also { if (it is KeystoreOutcome.Success) handedOut = it.value }
        }
    }

    private class FakeArgon2(private val pinSecret: ByteArray) : Argon2Engine {
        var calls = 0
        val raw: ByteBuffer = ByteBuffer.allocateDirect(32)

        override fun hash(password: ByteBuffer, salt: ByteBuffer, params: KdfParams, hashLength: Int): ByteBuffer {
            calls++
            for (i in 0 until 32) raw.put(i, pinSecret[i])
            return raw
        }
    }

    private fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach(mac::update)
        return mac.doFinal()
    }

    /** RFC 5869 for L = 32: OKM = HMAC(HMAC(salt, ikm), info | 0x01). */
    private fun hkdf32(ikm: ByteArray, salt: ByteArray, info: String): ByteArray {
        val prk = hmac(if (salt.isEmpty()) ByteArray(32) else salt, ikm)
        return hmac(prk, info.toByteArray(), byteArrayOf(1))
    }

    private fun TestScope.hierarchy(device: DeviceSecretProvider, argon2: Argon2Engine = FakeArgon2(pinSecret)) =
        KeyHierarchy(Argon2Kdf(TestDispatchers(StandardTestDispatcher(testScheduler)), argon2), device)

    private fun noKeystore() = FakeDevice { error("device secret must not be requested") }

    /** For the pure derivations: neither the Keystore nor Argon2 is ever called through it. */
    private val unusedHierarchy = KeyHierarchy(
        Argon2Kdf(TestDispatchers(StandardTestDispatcher()), FakeArgon2(pinSecret)),
        FakeDevice { error("unused") },
    )

    // --- Key derivation labels ---

    @Test
    fun `the KEK is HKDF of pin secret then device secret, salt, and the kek-pin label`() {
        val expected = hkdf32(pinSecret + deviceSecret, salt, "kyuri/kek-pin/v1")
        assertArrayEquals(expected, unusedHierarchy.kekFromSecrets(pinSecret, deviceSecret, salt))
    }

    @Test
    fun `the DB key is HKDF of the Vault Key with an empty salt and the db label`() {
        val vk = testKey(40)
        assertArrayEquals(hkdf32(vk, ByteArray(0), "kyuri/db/v1"), unusedHierarchy.deriveDbKey(vk))
    }

    @Test
    fun `the field key is HKDF of the Vault Key with an empty salt and the field label`() {
        val vk = testKey(40)
        assertArrayEquals(hkdf32(vk, ByteArray(0), "kyuri/field/v1"), unusedHierarchy.deriveFieldKey(vk))
    }

    @Test
    fun `DB key, field key and Vault Key all differ and are 32 bytes`() {
        val vk = testKey(40)
        val db = unusedHierarchy.deriveDbKey(vk)
        val field = unusedHierarchy.deriveFieldKey(vk)
        assertEquals(32, db.size)
        assertEquals(32, field.size)
        assertFalse(db.contentEquals(field))
        assertFalse(db.contentEquals(vk))
        assertFalse(field.contentEquals(vk))
    }

    @Test
    fun `the KEK differs from the DB key and the field key built from the same bytes`() {
        val kek = unusedHierarchy.kekFromSecrets(pinSecret, deviceSecret, salt)
        assertFalse(kek.contentEquals(unusedHierarchy.deriveDbKey(kek)))
        assertFalse(kek.contentEquals(unusedHierarchy.deriveFieldKey(kek)))
    }

    @Test
    fun `a different device secret gives a different KEK`() {
        val other = deviceSecret.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertFalse(
            unusedHierarchy.kekFromSecrets(pinSecret, deviceSecret, salt)
                .contentEquals(unusedHierarchy.kekFromSecrets(pinSecret, other, salt)),
        )
    }

    @Test
    fun `a different PIN secret gives a different KEK`() {
        val other = pinSecret.copyOf().also { it[31] = (it[31].toInt() xor 1).toByte() }
        assertFalse(
            unusedHierarchy.kekFromSecrets(pinSecret, deviceSecret, salt)
                .contentEquals(unusedHierarchy.kekFromSecrets(other, deviceSecret, salt)),
        )
    }

    @Test
    fun `a different salt gives a different KEK`() {
        val other = salt.copyOf().also { it[0] = 99 }
        assertFalse(
            unusedHierarchy.kekFromSecrets(pinSecret, deviceSecret, salt)
                .contentEquals(unusedHierarchy.kekFromSecrets(pinSecret, deviceSecret, other)),
        )
    }

    @Test
    fun `the two secrets are not interchangeable in the KEK input`() {
        assertFalse(
            unusedHierarchy.kekFromSecrets(pinSecret, deviceSecret, salt)
                .contentEquals(unusedHierarchy.kekFromSecrets(deviceSecret, pinSecret, salt)),
        )
    }

    // --- Vault Key wrapping through the hierarchy ---

    @Test
    fun `wrong PIN secret or wrong device secret gives an integrity failure on unwrap`() {
        val wrapper = VaultKeyWrapper()
        val vk = testKey(60)
        val kek = unusedHierarchy.kekFromSecrets(pinSecret, deviceSecret, salt)
        val wrapped = wrapper.wrap(kek, vk)
        assertArrayEquals(vk, (wrapper.unwrap(kek, wrapped) as VaultResult.Success).value)

        val wrongPin = unusedHierarchy.kekFromSecrets(pinSecret.copyOf().also { it[0] = 0 }, deviceSecret, salt)
        val wrongDevice = unusedHierarchy.kekFromSecrets(pinSecret, deviceSecret.copyOf().also { it[0] = 0 }, salt)
        assertEquals(VaultResult.Failure(VaultError.IntegrityFailure), wrapper.unwrap(wrongPin, wrapped))
        assertEquals(VaultResult.Failure(VaultError.IntegrityFailure), wrapper.unwrap(wrongDevice, wrapped))
    }

    // --- PIN -> Argon2id -> device secret -> KEK ---

    @Test
    fun `deriveKek combines both secrets, asks the Keystore with the salt, and zeroes its copies`() = runTest {
        val device = FakeDevice { KeystoreOutcome.Success(deviceSecret.copyOf()) }
        val argon2 = FakeArgon2(pinSecret)
        val result = hierarchy(device, argon2).deriveKek("123456".toCharArray(), salt, KdfParams.DEFAULT)
        val expected = hkdf32(pinSecret + deviceSecret, salt, "kyuri/kek-pin/v1")
        assertArrayEquals(expected, (result as VaultResult.Success).value)
        assertArrayEquals(salt, device.lastSalt)
        assertTrue(device.handedOut!!.all { it == 0.toByte() }, "device secret copy not zeroed")
        assertTrue((0 until 32).all { argon2.raw.get(it) == 0.toByte() }, "raw Argon2 hash not zeroed")
    }

    @Test
    fun `a locked device returns Locked before any derivation`() = runTest {
        val argon2 = FakeArgon2(pinSecret)
        val result = hierarchy(FakeDevice { KeystoreOutcome.DeviceLocked }, argon2)
            .deriveKek("123456".toCharArray(), salt, KdfParams.DEFAULT)
        assertEquals(VaultResult.Failure(VaultError.Locked), result)
        assertEquals(0, argon2.calls)
    }

    @Test
    fun `a missing Keystore key returns KeyInvalidated before any derivation`() = runTest {
        val argon2 = FakeArgon2(pinSecret)
        val result = hierarchy(FakeDevice { KeystoreOutcome.Failure(VaultError.KeyInvalidated) }, argon2)
            .deriveKek("123456".toCharArray(), salt, KdfParams.DEFAULT)
        assertEquals(VaultResult.Failure(VaultError.KeyInvalidated), result)
        assertEquals(0, argon2.calls)
    }

    @Test
    fun `Locked comes only from the device-locked refusal, never from another Keystore failure`() = runTest {
        val others = listOf(
            VaultError.KeyInvalidated,
            VaultError.Storage(StorageProblem.IO),
            VaultError.Storage(StorageProblem.DATABASE),
            VaultError.IntegrityFailure,
        )
        others.forEach { error ->
            val argon2 = FakeArgon2(pinSecret)
            val result = hierarchy(FakeDevice { KeystoreOutcome.Failure(error) }, argon2)
                .deriveKek("123456".toCharArray(), salt, KdfParams.DEFAULT)
            assertEquals(VaultResult.Failure(error), result)
            assertEquals(0, argon2.calls)
        }
    }

    @Test
    fun `insufficient memory returns the typed error and zeroes the device secret`() = runTest {
        val device = FakeDevice { KeystoreOutcome.Success(deviceSecret.copyOf()) }
        val failing = object : Argon2Engine {
            override fun hash(password: ByteBuffer, salt: ByteBuffer, params: KdfParams, hashLength: Int): ByteBuffer =
                throw com.lambdapioneer.argon2kt.Argon2Exception.fromErrorCode(-22)
        }
        val result = hierarchy(device, failing).deriveKek("123456".toCharArray(), salt, KdfParams.DEFAULT)
        assertEquals(VaultResult.Failure(VaultError.InsufficientMemory), result)
        assertTrue(device.handedOut!!.all { it == 0.toByte() })
    }

    @Test
    fun `a salt that is not 16 bytes is a programming error`() = runTest {
        val hierarchy = hierarchy(noKeystore())
        try {
            hierarchy.deriveKek("123456".toCharArray(), ByteArray(15), KdfParams.DEFAULT)
            throw AssertionError("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        assertThrows(IllegalArgumentException::class.java) {
            unusedHierarchy.kekFromSecrets(pinSecret, deviceSecret, ByteArray(17))
        }
    }

    // --- Randomness ---

    @Test
    fun `salts are 16 bytes and Vault Keys 32 bytes, never repeated in a sample`() {
        val salts = HashSet<List<Byte>>()
        val keys = HashSet<List<Byte>>()
        repeat(1_000) {
            val newSalt = unusedHierarchy.newSalt()
            val newKey = unusedHierarchy.newVaultKey()
            assertEquals(16, newSalt.size)
            assertEquals(32, newKey.size)
            assertNotEquals(ByteArray(32).toList(), newKey.toList())
            salts += newSalt.toList()
            keys += newKey.toList()
        }
        assertEquals(1_000, salts.size)
        assertEquals(1_000, keys.size)
    }
}
