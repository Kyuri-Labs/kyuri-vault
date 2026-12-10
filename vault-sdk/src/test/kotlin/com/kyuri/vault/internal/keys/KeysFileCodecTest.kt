package com.kyuri.vault.internal.keys

import com.kyuri.vault.policy.AutoLockTimeout
import com.kyuri.vault.policy.ClipboardTimeout
import com.kyuri.vault.policy.KdfParams
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.util.Random

/** The `vault.keys` binary format (design D2) and the parser's totality (spec "Robust key file parsing"). */
class KeysFileCodecTest {
    private val limits = testLimits

    private fun valid(biometric: Boolean = false): ByteArray = KeysFileCodec.serialize(sampleRecord(biometric), limits)

    private fun parse(bytes: ByteArray) = KeysFileCodec.parse(bytes, limits)

    /** The expected bytes of [sampleRecord] written by hand, independent of the codec. */
    private fun handWritten(): ByteArray {
        val b = ByteBuffer.allocate(156)
        b.put("KYVK".toByteArray()).put(1).putShort(149)
        b.put(1) // Argon2id
        b.put(16).put(ByteArray(16) { (it + 1).toByte() })
        b.putInt(65_536).putInt(3).putInt(1)
        b.put(61).put(ByteArray(61) { (0x40 + it).toByte() })
        b.put(0) // no biometric
        b.putInt(7).putLong(120_000).put(2).put(1)
        b.put(3).put(3) // MINUTES_5, SECONDS_60
        b.putLong(1_700_000_000_123)
        b.put(ByteArray(32) { (0xA0 + it).toByte() })
        return b.array()
    }

    // Offsets in a file without biometrics.
    private companion object {
        const val OFFSET_VERSION = 4
        const val OFFSET_KDF_ALGORITHM = 7
        const val OFFSET_SALT_PREFIX = 8
        const val OFFSET_KDF_MEMORY = 25
        const val OFFSET_KDF_ITERATIONS = 29
        const val OFFSET_KDF_PARALLELISM = 33
        const val OFFSET_PIN_PREFIX = 37
        const val OFFSET_BIOMETRIC_PREFIX = 99
        const val OFFSET_FAILED = 100
        const val OFFSET_REMAINING = 104
        const val OFFSET_STEP = 112
        const val OFFSET_WIPE = 113
        const val OFFSET_AUTO_LOCK = 114
        const val OFFSET_CLIPBOARD = 115
        const val OFFSET_CREATED = 116
        const val OFFSET_MAC = 124
    }

    private fun with(bytes: ByteArray = valid(), edit: (ByteArray) -> Unit): ByteArray = bytes.copyOf().also(edit)

    private fun ByteArray.putInt(offset: Int, value: Int): ByteArray {
        ByteBuffer.wrap(this).putInt(offset, value)
        return this
    }

    private fun ByteArray.putLong(offset: Int, value: Long): ByteArray {
        ByteBuffer.wrap(this).putLong(offset, value)
        return this
    }

    // --- Layout and round trip ---

    @Test
    fun `the serialized record matches the hand-written byte layout`() {
        assertArrayEquals(handWritten(), valid())
    }

    @Test
    fun `a file without biometrics is 156 bytes and one with a 61-byte biometric key is 217`() {
        assertEquals(156, valid().size)
        assertEquals(217, valid(biometric = true).size)
    }

    @Test
    fun `the offsets used by these tests match the layout`() {
        val bytes = valid()
        assertEquals(1, bytes[OFFSET_VERSION].toInt())
        assertEquals(1, bytes[OFFSET_KDF_ALGORITHM].toInt())
        assertEquals(16, bytes[OFFSET_SALT_PREFIX].toInt())
        assertEquals(65_536, ByteBuffer.wrap(bytes).getInt(OFFSET_KDF_MEMORY))
        assertEquals(3, ByteBuffer.wrap(bytes).getInt(OFFSET_KDF_ITERATIONS))
        assertEquals(1, ByteBuffer.wrap(bytes).getInt(OFFSET_KDF_PARALLELISM))
        assertEquals(61, bytes[OFFSET_PIN_PREFIX].toInt())
        assertEquals(0, bytes[OFFSET_BIOMETRIC_PREFIX].toInt())
        assertEquals(7, ByteBuffer.wrap(bytes).getInt(OFFSET_FAILED))
        assertEquals(120_000L, ByteBuffer.wrap(bytes).getLong(OFFSET_REMAINING))
        assertEquals(2, bytes[OFFSET_STEP].toInt())
        assertEquals(1, bytes[OFFSET_WIPE].toInt())
        assertEquals(3, bytes[OFFSET_AUTO_LOCK].toInt())
        assertEquals(3, bytes[OFFSET_CLIPBOARD].toInt())
        assertEquals(1_700_000_000_123L, ByteBuffer.wrap(bytes).getLong(OFFSET_CREATED))
        assertEquals(0xA0.toByte(), bytes[OFFSET_MAC])
        assertEquals(156, OFFSET_MAC + 32)
    }

    @Test
    fun `serialize then parse returns an equal record, with and without biometrics`() {
        listOf(false, true).forEach { biometric ->
            val record = sampleRecord(biometric)
            assertEquals(record, parse(KeysFileCodec.serialize(record, limits)))
        }
    }

    @Test
    fun `every auto-lock and clipboard value survives a round trip`() {
        AutoLockTimeout.entries.forEach { auto ->
            ClipboardTimeout.entries.forEach { clip ->
                val record = sampleRecord().copy(autoLock = auto, clipboardTimeout = clip)
                assertEquals(record, parse(KeysFileCodec.serialize(record, limits)))
            }
        }
    }

    @Test
    fun `the explicit codes are fixed, not ordinals`() {
        val codes = AutoLockTimeout.entries.map { auto ->
            KeysFileCodec.serialize(sampleRecord().copy(autoLock = auto), limits)[OFFSET_AUTO_LOCK].toInt()
        }
        assertEquals(listOf(1, 2, 3, 4), codes)
        val clipboard = ClipboardTimeout.entries.map { clip ->
            KeysFileCodec.serialize(sampleRecord().copy(clipboardTimeout = clip), limits)[OFFSET_CLIPBOARD].toInt()
        }
        assertEquals(listOf(1, 2, 3), clipboard)
    }

    @Test
    fun `serializing does not change the record`() {
        val record = sampleRecord(biometric = true)
        KeysFileCodec.serialize(record, limits)
        assertEquals(sampleRecord(biometric = true), record)
    }

    // --- Each malformed case is unreadable ---

    @Test
    fun `a wrong magic byte is unreadable`() {
        (0 until 4).forEach { index -> assertNull(parse(with { it[index] = (it[index] + 1).toByte() })) }
    }

    @Test
    fun `an unknown format version is unreadable`() {
        listOf(0, 2, 3, 127, 128, 255).forEach { version ->
            assertNull(parse(with { it[OFFSET_VERSION] = version.toByte() }), "version $version")
        }
    }

    @Test
    fun `a body length that disagrees with the file is unreadable`() {
        listOf(0, 1, 148, 150, 255, 256, 0xFFFF).forEach { length ->
            val bytes = with {
                it[5] = (length shr 8).toByte()
                it[6] = length.toByte()
            }
            assertNull(parse(bytes), "body length $length")
        }
    }

    @Test
    fun `an unknown KDF algorithm code is unreadable`() {
        listOf(0, 2, 3, 255).forEach { code ->
            assertNull(parse(with { it[OFFSET_KDF_ALGORITHM] = code.toByte() }), "algorithm $code")
        }
    }

    @Test
    fun `an unknown auto-lock or clipboard code is unreadable`() {
        listOf(0, 5, 6, 255).forEach { code ->
            assertNull(parse(with { it[OFFSET_AUTO_LOCK] = code.toByte() }), "auto-lock $code")
        }
        listOf(0, 4, 5, 255).forEach { code ->
            assertNull(parse(with { it[OFFSET_CLIPBOARD] = code.toByte() }), "clipboard $code")
        }
    }

    @Test
    fun `a wipe flag other than 0 or 1 is unreadable`() {
        listOf(2, 3, 255).forEach { value -> assertNull(parse(with { it[OFFSET_WIPE] = value.toByte() })) }
    }

    @Test
    fun `a step outside the schedule is unreadable`() {
        listOf(5, 6, 128, 255).forEach { step ->
            assertNull(parse(with { it[OFFSET_STEP] = step.toByte() }), "step $step")
        }
        listOf(0, 4).forEach { step ->
            assertNotNull(parse(with { it[OFFSET_STEP] = step.toByte() }), "step $step")
        }
    }

    @Test
    fun `a negative or too large counter is unreadable and the limits are accepted`() {
        listOf(-1, Int.MIN_VALUE, 10_001, Int.MAX_VALUE).forEach { value ->
            assertNull(parse(with { it.putInt(OFFSET_FAILED, value) }), "counter $value")
        }
        listOf(0, 1, 10_000).forEach { value ->
            assertNotNull(parse(with { it.putInt(OFFSET_FAILED, value) }), "counter $value")
        }
    }

    @Test
    fun `a negative wait or one above the schedule maximum is unreadable and the limits are accepted`() {
        listOf(-1L, Long.MIN_VALUE, 3_600_001L, Long.MAX_VALUE).forEach { value ->
            assertNull(parse(with { it.putLong(OFFSET_REMAINING, value) }), "wait $value")
        }
        listOf(0L, 1L, 3_600_000L).forEach { value ->
            assertNotNull(parse(with { it.putLong(OFFSET_REMAINING, value) }), "wait $value")
        }
    }

    @Test
    fun `a negative creation time is unreadable`() {
        assertNull(parse(with { it.putLong(OFFSET_CREATED, -1) }))
        assertNull(parse(with { it.putLong(OFFSET_CREATED, Long.MIN_VALUE) }))
        assertNotNull(parse(with { it.putLong(OFFSET_CREATED, 0) }))
    }

    @Test
    fun `KDF parameters outside the sanity range are unreadable`() {
        listOf(0, -1, 1_048_577, Int.MAX_VALUE).forEach { value ->
            assertNull(parse(with { it.putInt(OFFSET_KDF_MEMORY, value) }), "memory $value")
        }
        listOf(0, -1, 65, Int.MAX_VALUE).forEach { value ->
            assertNull(parse(with { it.putInt(OFFSET_KDF_ITERATIONS, value) }), "iterations $value")
        }
        listOf(0, -1, 17, Int.MAX_VALUE).forEach { value ->
            assertNull(parse(with { it.putInt(OFFSET_KDF_PARALLELISM, value) }), "parallelism $value")
        }
        assertNotNull(parse(with { it.putInt(OFFSET_KDF_MEMORY, 1_048_576) }))
        assertNotNull(parse(with { it.putInt(OFFSET_KDF_ITERATIONS, 64) }))
        assertNotNull(parse(with { it.putInt(OFFSET_KDF_PARALLELISM, 16) }))
    }

    @Test
    fun `trailing bytes are unreadable, with the body length fixed up or not`() {
        val bytes = valid()
        assertNull(parse(bytes + 0))
        val fixed = (bytes + 0).also {
            it[5] = 0
            it[6] = 150.toByte()
        }
        assertNull(parse(fixed))
    }

    @Test
    fun `an empty array and every too-short header are unreadable`() {
        assertNull(parse(ByteArray(0)))
        (1 until 7).forEach { assertNull(parse(valid().copyOf(it))) }
    }

    // --- Length prefixes ---

    @Test
    fun `the salt and wrapped-key prefixes must be exact`() {
        listOf(0, 15, 17, 255).forEach { value ->
            assertNull(parse(with { it[OFFSET_SALT_PREFIX] = value.toByte() }), "salt prefix $value")
        }
        listOf(0, 60, 62, 255).forEach { value ->
            assertNull(parse(with { it[OFFSET_PIN_PREFIX] = value.toByte() }), "pin prefix $value")
        }
    }

    @Test
    fun `the biometric prefix above its limit or not matching the body is unreadable`() {
        val withBiometric = valid(biometric = true)
        listOf(0, 129, 255).forEach { value ->
            val changed = with(withBiometric) { it[OFFSET_BIOMETRIC_PREFIX] = value.toByte() }
            assertNull(parse(changed), "biometric prefix $value")
        }
        // A prefix that is in range but does not match the bytes present.
        assertNull(parse(with { it[OFFSET_BIOMETRIC_PREFIX] = 1 }))
    }

    @Test
    fun `a biometric key of 1 and of 128 bytes is accepted and 129 is refused on write`() {
        listOf(1, 61, 128).forEach { size ->
            val record = sampleRecord().copy(vkWrappedByBiometric = ByteArray(size) { 9 })
            assertEquals(record, parse(KeysFileCodec.serialize(record, limits)))
        }
        val tooBig = sampleRecord().copy(vkWrappedByBiometric = ByteArray(129))
        assertThrows(IllegalArgumentException::class.java) { KeysFileCodec.serialize(tooBig, limits) }
    }

    // --- Size limit ---

    @Test
    fun `a file above 512 bytes is unreadable without looking at its content`() {
        assertNull(parse(ByteArray(513)))
        assertNull(parse(ByteArray(10_000)))
        assertNull(parse(valid().copyOf(513)))
        assertEquals(512, KeysFileCodec.MAX_FILE_SIZE)
    }

    // --- Serialize refuses an invalid record ---

    @Test
    fun `serialize refuses a record that would not read back, without echoing values`() {
        val invalid = listOf(
            sampleRecord().copy(failedAttempts = -1),
            sampleRecord().copy(failedAttempts = 10_001),
            sampleRecord().copy(lockoutRemainingMs = 3_600_001),
            sampleRecord().copy(lockoutStep = 5),
            sampleRecord().copy(kdf = KdfParams(0, 3, 1)),
            sampleRecord().copy(vkWrappedByPin = ByteArray(60)),
            sampleRecord().copy(attemptsMac = ByteArray(31)),
            sampleRecord().copy(vkWrappedByBiometric = ByteArray(0)),
            KeysFileRecord(
                ByteArray(15), KdfParams.DEFAULT, ByteArray(61), null, 0, 0, 0, false,
                AutoLockTimeout.MINUTE_1, ClipboardTimeout.SECONDS_30, 0, ByteArray(32),
            ),
        )
        invalid.forEach { record ->
            val error = assertThrows(IllegalArgumentException::class.java) { KeysFileCodec.serialize(record, limits) }
            assertEquals("record is not valid for vault.keys", error.message)
        }
    }

    // --- Fuzz: spec "Robust key file parsing" ---

    /** Parsing must not throw, and a valid result must re-serialize to exactly the input (canonical encoding). */
    private fun assertTotal(bytes: ByteArray) {
        val record = parse(bytes)
        if (record != null) assertArrayEquals(bytes, KeysFileCodec.serialize(record, limits))
    }

    @Test
    fun `random arrays of 0 to 1024 bytes never throw`() {
        val random = Random(20_261_209)
        repeat(30_000) {
            val bytes = ByteArray(random.nextInt(1_025)).also(random::nextBytes)
            assertTotal(bytes)
        }
    }

    @Test
    fun `random bodies behind a correct header never throw and are not valid`() {
        val random = Random(7)
        var accepted = 0
        repeat(30_000) {
            val body = ByteArray(random.nextInt(400)).also(random::nextBytes)
            val bytes = ByteBuffer.allocate(7 + body.size).put("KYVK".toByteArray()).put(1)
                .putShort(body.size.toShort()).put(body).array()
            assertTotal(bytes)
            if (parse(bytes) != null) accepted++
        }
        assertEquals(0, accepted, "a random body should not form a valid file")
    }

    @Test
    fun `every truncation of a valid file is unreadable`() {
        listOf(valid(), valid(biometric = true)).forEach { bytes ->
            bytes.indices.forEach { length -> assertNull(parse(bytes.copyOf(length)), "length $length") }
        }
    }

    @Test
    fun `every single-byte change of a valid file never throws and stays canonical`() {
        listOf(valid(), valid(biometric = true)).forEach { original ->
            for (index in original.indices) {
                for (value in 0..255) {
                    if (original[index] == value.toByte()) continue
                    assertTotal(original.copyOf().also { it[index] = value.toByte() })
                }
            }
        }
    }

    @Test
    fun `every single-byte change of the header or a length field is unreadable`() {
        val original = valid()
        val structural = (0..8) + OFFSET_PIN_PREFIX + OFFSET_BIOMETRIC_PREFIX
        structural.forEach { index ->
            for (value in 0..255) {
                if (original[index] == value.toByte()) continue
                val changed = original.copyOf().also { it[index] = value.toByte() }
                assertNull(parse(changed), "index $index value $value")
            }
        }
    }

    @Test
    fun `every length prefix set to 0, its limit plus one and 255 never throws and is refused`() {
        val prefixes = mapOf(OFFSET_SALT_PREFIX to 16, OFFSET_PIN_PREFIX to 61, OFFSET_BIOMETRIC_PREFIX to 128)
        listOf(valid(), valid(biometric = true)).forEach { original ->
            prefixes.forEach { (offset, limit) ->
                listOf(0, limit + 1, 255).forEach { value ->
                    val changed = original.copyOf().also { it[offset] = value.toByte() }
                    assertTotal(changed)
                    if (value != (original[offset].toInt() and 0xFF)) {
                        assertNull(parse(changed), "offset $offset value $value")
                    }
                }
            }
        }
    }

    @Test
    fun `a parsed record is independent of the input array`() {
        val bytes = valid()
        val record = checkNotNull(parse(bytes))
        bytes.fill(0)
        assertEquals(sampleRecord(), record)
        assertTrue(record.kdfSalt.any { it != 0.toByte() })
        assertFalse(record.attemptsMac.all { it == 0.toByte() })
    }
}
