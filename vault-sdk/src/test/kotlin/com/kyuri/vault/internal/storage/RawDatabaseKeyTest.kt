package com.kyuri.vault.internal.storage

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RawDatabaseKeyTest {
    /** Input bytes written by hand: 00 01 .. 0f, then f0 e1 d2 .. (every nibble value appears). */
    private fun input() = byteArrayOf(
        0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0a, 0x0b, 0x0c, 0x0d, 0x0e, 0x0f,
        0xf0.toByte(), 0xe1.toByte(), 0xd2.toByte(), 0xc3.toByte(), 0xb4.toByte(), 0xa5.toByte(), 0x96.toByte(),
        0x87.toByte(), 0x78, 0x69, 0x5a, 0x4b, 0x3c, 0x2d, 0x1e, 0xff.toByte(),
    )

    /** The expected 67 bytes, typed by hand: x' + 64 lowercase hex digits + '. */
    private val expected =
        "x'000102030405060708090a0b0c0d0e0ff0e1d2c3b4a5968778695a4b3c2d1eff'".toByteArray(Charsets.US_ASCII)

    @Test
    fun `the layout is x, quote, 64 lowercase hex digits, quote - 67 bytes`() {
        val encoded = RawDatabaseKey.from(input())
        assertEquals(67, encoded.size)
        assertArrayEquals(expected, encoded)
    }

    @Test
    fun `the digits are lowercase`() {
        val digits = RawDatabaseKey.from(input()).copyOfRange(2, 66)
        val allowed = "0123456789abcdef".toByteArray(Charsets.US_ASCII).toSet()
        assertTrue(digits.all { it in allowed })
    }

    @Test
    fun `the source array is zeroed`() {
        val source = input()
        RawDatabaseKey.from(source)
        assertTrue(source.all { it == 0.toByte() })
    }

    @Test
    fun `an all-zero and an all-ff key encode correctly`() {
        assertArrayEquals("x'${"00".repeat(32)}'".toByteArray(Charsets.US_ASCII), RawDatabaseKey.from(ByteArray(32)))
        assertArrayEquals(
            "x'${"ff".repeat(32)}'".toByteArray(Charsets.US_ASCII),
            RawDatabaseKey.from(ByteArray(32) { 0xff.toByte() }),
        )
    }

    @Test
    fun `a key that is not 32 bytes is a programming error and is left untouched`() {
        val short = ByteArray(31) { 7 }
        assertThrows(IllegalArgumentException::class.java) { RawDatabaseKey.from(short) }
        assertTrue(short.all { it == 7.toByte() })
        assertThrows(IllegalArgumentException::class.java) { RawDatabaseKey.from(ByteArray(33)) }
        assertThrows(IllegalArgumentException::class.java) { RawDatabaseKey.from(ByteArray(0)) }
    }
}
