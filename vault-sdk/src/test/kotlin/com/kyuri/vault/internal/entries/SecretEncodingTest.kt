package com.kyuri.vault.internal.entries

import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** UTF-8 encoding and decoding of secrets without a `String`, reporting malformed text instead of replacing it. */
class SecretEncodingTest {
    private val samples =
        listOf(
            "",
            "plain ascii",
            "ñandú café",
            "日本語のパスワード",
            "emoji 😀 pair 🧑‍💻",
            "mixed 1 ñ 日 😀 ~",
            "\u0000\u007F\u0080߿ࠀ￿",
        )
    private val malformed = listOf("a\uD83Db", "a\uDE00b", "a\uD83D", "\uDE00\uD83D")

    @Test
    fun `the encoding matches String toByteArray and the count matches the length`() {
        samples.forEach { text ->
            val chars = text.toCharArray()

            val encoded = encodeUtf8(chars)

            assertArrayEquals(text.toByteArray(Charsets.UTF_8), encoded, text)
            assertEquals(encoded.size, utf8Length(chars), text)
        }
    }

    @Test
    fun `an unpaired surrogate is refused, never replaced, and the buffer is zeroed`() {
        malformed.forEach { text ->
            var held = ByteArray(0)

            val failure =
                assertThrows(MalformedTextException::class.java) {
                    encodeUtf8(text.toCharArray()) { size -> ByteArray(size) { 0x55 }.also { held = it } }
                }

            assertTrue(held.isNotEmpty() && held.all { it == 0.toByte() }, "the output buffer is zeroed")
            assertEquals(null, failure.message)
            assertEquals(null, failure.cause)
            assertFalse(failure.toString().contains("D83D", ignoreCase = true))
        }
    }

    @Test
    fun `the encoder leaves the characters untouched`() {
        val chars = "ñandú".toCharArray()

        encodeUtf8(chars)

        assertArrayEquals("ñandú".toCharArray(), chars)
    }

    @Test
    fun `unpaired surrogates are found anywhere and pairs are not`() {
        malformed.forEach {
            assertTrue(hasUnpairedSurrogate(it), it)
            assertTrue(hasUnpairedSurrogate(it.toCharArray()), it)
        }
        samples.forEach {
            assertFalse(hasUnpairedSurrogate(it), it)
            assertFalse(hasUnpairedSurrogate(it.toCharArray()), it)
        }
    }

    @Test
    fun `card digits drop spaces and hyphens and keep only the digits as ASCII bytes`() {
        assertArrayEquals("4111111111111111".toByteArray(), cardDigits("4111 1111-1111 1111".toCharArray()))
        assertArrayEquals(ByteArray(0), cardDigits(" - ".toCharArray()))
    }

    // --- decodeUtf8 ---

    @Test
    fun `decoding returns exactly the text that was encoded and zeroes its scratch buffer`() {
        samples.forEach { text ->
            var scratch: CharArray? = null

            val result =
                decodeUtf8(text.toByteArray(Charsets.UTF_8)) { size -> CharArray(size) { 'x' }.also { scratch = it } }

            assertArrayEquals(text.toCharArray(), (result as VaultResult.Success).value, text)
            assertTrue(scratch!!.all { it == '\u0000' }, "the intermediate buffer is zeroed on success")
        }
    }

    @Test
    fun `a blob that is not valid UTF-8 is a database error with no text, and the scratch buffer is zeroed`() {
        val broken =
            listOf(
                byteArrayOf(0xC3.toByte()), // truncated two-byte sequence
                byteArrayOf(0xFF.toByte(), 0x41),
                byteArrayOf(0xC0.toByte(), 0x80.toByte()), // overlong NUL
                byteArrayOf(0xED.toByte(), 0xA0.toByte(), 0x80.toByte()), // an encoded surrogate
                byteArrayOf(0x41, 0x80.toByte()),
            )
        broken.forEach { bytes ->
            var scratch: CharArray? = null

            val result = decodeUtf8(bytes) { size -> CharArray(size) { 'x' }.also { scratch = it } }

            assertEquals(VaultResult.Failure(VaultError.Storage(StorageProblem.DATABASE)), result)
            assertTrue(scratch!!.all { it == '\u0000' }, "the intermediate buffer is zeroed on failure")
            assertFalse(result.toString().contains("FFFD", ignoreCase = true))
        }
    }

    @Test
    fun `decoding an empty blob is an empty text`() {
        assertEquals(0, ((decodeUtf8(ByteArray(0))) as VaultResult.Success).value.size)
    }

    @Test
    fun `the decoder leaves the input bytes untouched`() {
        val bytes = "ñandú".toByteArray()

        decodeUtf8(bytes)

        assertArrayEquals("ñandú".toByteArray(), bytes)
    }
}
