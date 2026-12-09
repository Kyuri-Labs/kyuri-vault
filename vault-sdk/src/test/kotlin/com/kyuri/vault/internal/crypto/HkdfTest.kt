package com.kyuri.vault.internal.crypto

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class HkdfTest {
    // Expected values: RFC 5869 Appendix A (https://www.rfc-editor.org/rfc/rfc5869#appendix-A), HKDF-SHA256.

    @Test
    fun `RFC 5869 A1 basic test case`() {
        val ikm = hex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b") // 22 octets
        val salt = hex("000102030405060708090a0b0c")
        val info = hex("f0f1f2f3f4f5f6f7f8f9")
        // OKM (42 octets)
        val okm = hex(
            "3cb25f25faacd57a90434f64d0362f2a" +
                "2d2d0a90cf1a5a4c5db02d56ecc4c5bf" +
                "34007208d5b887185865",
        )
        assertArrayEquals(okm, Hkdf.derive(ikm, salt, info, 42))
    }

    @Test
    fun `RFC 5869 A2 longer inputs and outputs`() {
        val ikm = hex(
            "000102030405060708090a0b0c0d0e0f" +
                "101112131415161718191a1b1c1d1e1f" +
                "202122232425262728292a2b2c2d2e2f" +
                "303132333435363738393a3b3c3d3e3f" +
                "404142434445464748494a4b4c4d4e4f",
        )
        val salt = hex(
            "606162636465666768696a6b6c6d6e6f" +
                "707172737475767778797a7b7c7d7e7f" +
                "808182838485868788898a8b8c8d8e8f" +
                "909192939495969798999a9b9c9d9e9f" +
                "a0a1a2a3a4a5a6a7a8a9aaabacadaeaf",
        )
        val info = hex(
            "b0b1b2b3b4b5b6b7b8b9babbbcbdbebf" +
                "c0c1c2c3c4c5c6c7c8c9cacbcccdcecf" +
                "d0d1d2d3d4d5d6d7d8d9dadbdcdddedf" +
                "e0e1e2e3e4e5e6e7e8e9eaebecedeeef" +
                "f0f1f2f3f4f5f6f7f8f9fafbfcfdfeff",
        )
        // OKM (82 octets)
        val okm = hex(
            "b11e398dc80327a1c8e7f78c596a4934" +
                "4f012eda2d4efad8a050cc4c19afa97c" +
                "59045a99cac7827271cb41c65e590e09" +
                "da3275600c2f09b8367793a9aca3db71" +
                "cc30c58179ec3e87c14c01d5c1f3434f" +
                "1d87",
        )
        assertArrayEquals(okm, Hkdf.derive(ikm, salt, info, 82))
    }

    @Test
    fun `RFC 5869 A3 zero-length salt and info`() {
        val ikm = hex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b") // 22 octets
        // OKM (42 octets)
        val okm = hex(
            "8da4e775a563c18f715f802a063c5a31" +
                "b8a11f5c5ee1879ec3454e5f3c738d2d" +
                "9d201395faa4b61a96c8",
        )
        assertArrayEquals(okm, Hkdf.derive(ikm, ByteArray(0), ByteArray(0), 42))
    }

    @Test
    fun `an empty salt equals a salt of 32 zero bytes, as RFC 5869 section 2_2 states`() {
        val ikm = testKey(1)
        val info = "x".toByteArray()
        assertArrayEquals(Hkdf.derive(ikm, ByteArray(32), info, 32), Hkdf.derive(ikm, ByteArray(0), info, 32))
    }

    @Test
    fun `an output length of zero is a programming error`() {
        assertThrows(IllegalArgumentException::class.java) { Hkdf.derive(testKey(1), ByteArray(0), ByteArray(0), 0) }
    }

    @Test
    fun `a negative output length is a programming error`() {
        assertThrows(IllegalArgumentException::class.java) { Hkdf.derive(testKey(1), ByteArray(0), ByteArray(0), -1) }
    }

    @Test
    fun `an output longer than 255 times 32 bytes is a programming error`() {
        val tooLong = 255 * 32 + 1
        assertThrows(IllegalArgumentException::class.java) {
            Hkdf.derive(testKey(1), ByteArray(0), ByteArray(0), tooLong)
        }
    }

    @Test
    fun `the maximum output length is accepted`() {
        assertEquals(255 * 32, Hkdf.derive(testKey(1), ByteArray(0), ByteArray(0), 255 * 32).size)
    }

    @Test
    fun `the inputs are left untouched`() {
        val ikm = testKey(5)
        val salt = testKey(9)
        Hkdf.derive(ikm, salt, ByteArray(3), 32)
        assertArrayEquals(testKey(5), ikm)
        assertArrayEquals(testKey(9), salt)
    }
}
