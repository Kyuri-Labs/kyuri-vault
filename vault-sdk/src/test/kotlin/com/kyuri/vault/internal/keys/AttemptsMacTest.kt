package com.kyuri.vault.internal.keys

import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.internal.keystore.KeystoreOutcome
import com.kyuri.vault.internal.keystore.MacComputer
import com.kyuri.vault.policy.AutoLockTimeout
import com.kyuri.vault.policy.ClipboardTimeout
import com.kyuri.vault.policy.KdfParams
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** The MAC input encoding and the verification of the attempts MAC (design D2, D3). */
class AttemptsMacTest {
    private val keyBytes = ByteArray(32) { (it * 3).toByte() }

    /** A stand-in for the Keystore key: plain HMAC-SHA256 with a fixed key; remembers its last output. */
    private inner class FakeKey : MacComputer {
        var lastOutput: ByteArray? = null

        override suspend fun compute(input: ByteArray): KeystoreOutcome<ByteArray> {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(keyBytes, "HmacSHA256"))
            return KeystoreOutcome.Success(mac.doFinal(input).also { lastOutput = it })
        }
    }

    private fun input(record: KeysFileRecord): ByteArray = KeysFileCodec.macInput(record)

    private fun success(outcome: KeystoreOutcome<KeysFileRecord>): KeysFileRecord =
        (outcome as KeystoreOutcome.Success).value

    private fun verified(outcome: KeystoreOutcome<Boolean>): Boolean = (outcome as KeystoreOutcome.Success).value

    // --- Encoding ---

    @Test
    fun `the MAC input is the label, the salt and the fixed-width fields`() {
        val expected = "kyuri/attempts/v1".toByteArray() +
            ByteArray(16) { (it + 1).toByte() } +
            byteArrayOf(0, 0, 0, 7) +
            byteArrayOf(0, 0, 0, 0, 0, 1, 0xD4.toByte(), 0xC0.toByte()) + // 120_000
            byteArrayOf(2, 1, 3, 3)
        assertArrayEquals(expected, input(sampleRecord()))
        assertEquals(49, input(sampleRecord()).size)
    }

    @Test
    fun `each covered field changes the MAC input and no two single edits collide`() {
        val base = sampleRecord()
        val variants = listOf(
            base.copy(failedAttempts = 8),
            base.copy(lockoutRemainingMs = 120_001),
            base.copy(lockoutStep = 3),
            base.copy(wipeAfterFailures = false),
            base.copy(autoLock = AutoLockTimeout.MINUTE_1),
            base.copy(clipboardTimeout = ClipboardTimeout.SECONDS_15),
        )
        variants.forEach { assertFalse(input(base).contentEquals(input(it))) }
        val encodings = variants.map { input(it).toList() }
        assertEquals(encodings.size, encodings.toSet().size)
    }

    @Test
    fun `a different salt changes the MAC input`() {
        val other = KeysFileRecord(
            ByteArray(16) { 99 }, sampleRecord().kdf, ByteArray(61), null, 7, 120_000, 2, true,
            AutoLockTimeout.MINUTES_5, ClipboardTimeout.SECONDS_60, 0, ByteArray(32),
        )
        assertFalse(input(sampleRecord()).contentEquals(input(other)))
    }

    @Test
    fun `fields that the MAC does not cover do not change its input`() {
        val base = sampleRecord()
        val same = listOf(
            base.copy(createdAtMs = 5),
            base.copy(attemptsMac = ByteArray(32)),
            base.copy(vkWrappedByPin = ByteArray(61)),
            base.copy(vkWrappedByBiometric = ByteArray(61)),
            base.copy(kdf = KdfParams(131_072, 4, 1)),
        )
        same.forEach { assertArrayEquals(input(base), input(it)) }
    }

    @Test
    fun `field boundaries cannot be shifted because every width is fixed`() {
        val a = sampleRecord().copy(failedAttempts = 1, lockoutRemainingMs = 0)
        val b = sampleRecord().copy(failedAttempts = 0, lockoutRemainingMs = 1L shl 32)
        assertFalse(input(a).contentEquals(input(b)))
    }

    // --- Seal and verify ---

    @Test
    fun `a sealed record verifies`() = runTest {
        val mac = AttemptsMac(FakeKey())
        val sealed = success(mac.seal(sampleRecord().copy(attemptsMac = ByteArray(32))))
        assertTrue(verified(mac.verify(sealed)))
    }

    @Test
    fun `a record read back from the file verifies`() = runTest {
        val mac = AttemptsMac(FakeKey())
        val sealed = success(mac.seal(sampleRecord()))
        val reloaded = checkNotNull(KeysFileCodec.parse(KeysFileCodec.serialize(sealed, testLimits), testLimits))
        assertTrue(verified(mac.verify(reloaded)))
    }

    @Test
    fun `each covered field edited after sealing fails verification`() = runTest {
        val mac = AttemptsMac(FakeKey())
        val sealed = success(mac.seal(sampleRecord()))
        val edited = listOf(
            sealed.copy(failedAttempts = 0),
            sealed.copy(lockoutRemainingMs = 0),
            sealed.copy(lockoutStep = 0),
            sealed.copy(wipeAfterFailures = false),
            sealed.copy(autoLock = AutoLockTimeout.MINUTES_15),
            sealed.copy(clipboardTimeout = ClipboardTimeout.SECONDS_15),
        )
        edited.forEach { assertFalse(verified(mac.verify(it))) }
    }

    @Test
    fun `a flipped bit in the stored MAC fails verification`() = runTest {
        val mac = AttemptsMac(FakeKey())
        val sealed = success(mac.seal(sampleRecord()))
        for (index in 0 until 32) {
            val flipped = sealed.attemptsMac.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }
            assertFalse(verified(mac.verify(sealed.copy(attemptsMac = flipped))))
        }
    }

    @Test
    fun `the MAC is bound to the vault salt`() = runTest {
        val mac = AttemptsMac(FakeKey())
        val sealed = success(mac.seal(sampleRecord()))
        val otherVault = KeysFileRecord(
            ByteArray(16) { 42 }, sealed.kdf, sealed.vkWrappedByPin, null, sealed.failedAttempts,
            sealed.lockoutRemainingMs, sealed.lockoutStep, sealed.wipeAfterFailures, sealed.autoLock,
            sealed.clipboardTimeout, sealed.createdAtMs, sealed.attemptsMac,
        )
        assertFalse(verified(mac.verify(otherVault)))
    }

    @Test
    fun `verify and seal zero the MAC they computed`() = runTest {
        val key = FakeKey()
        val mac = AttemptsMac(key)
        val sealed = success(mac.seal(sampleRecord()))
        assertTrue(checkNotNull(key.lastOutput).all { it == 0.toByte() })
        mac.verify(sealed)
        assertTrue(checkNotNull(key.lastOutput).all { it == 0.toByte() })
        assertTrue(sealed.attemptsMac.any { it != 0.toByte() })
    }

    @Test
    fun `a Keystore failure is passed on and never reported as a mismatch`() = runTest {
        val failures = listOf<KeystoreOutcome<ByteArray>>(
            KeystoreOutcome.DeviceLocked,
            KeystoreOutcome.Failure(VaultError.KeyInvalidated),
            KeystoreOutcome.Failure(VaultError.Storage(StorageProblem.IO)),
        )
        failures.forEach { outcome ->
            val mac = AttemptsMac { outcome }
            assertEquals(outcome, mac.verify(sampleRecord()))
            assertEquals(outcome, mac.sign(sampleRecord()))
            assertEquals(outcome, mac.seal(sampleRecord()))
        }
    }
}
