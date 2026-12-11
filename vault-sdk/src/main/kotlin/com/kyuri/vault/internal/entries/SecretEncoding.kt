package com.kyuri.vault.internal.entries

import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

// Plaintext of a secret on its way to `FieldCipher.encrypt` (design D5). No function here builds a `String`. Every
// function that returns a plaintext `ByteArray` hands its ownership to the caller, who zeroes it in `finally`; the
// functions keep no other plaintext buffer.

// UTF-8 sizes: code points below 0x80 take one byte, below 0x800 two, the rest of the BMP three, and a surrogate pair
// (a code point above the BMP) four.
private const val ASCII_LIMIT = 0x80
private const val TWO_BYTE_LIMIT = 0x800
private const val THREE_BYTES = 3
private const val FOUR_BYTES = 4

/**
 * Malformed text met while encoding or decoding (design D12). It carries no message, no content and no position: the
 * caller knows the field and reports only that.
 */
internal class MalformedTextException : Exception()

/**
 * The number of bytes [encodeUtf8] produces for well-formed [chars]: 1 to 3 bytes per UTF-16 unit, 4 for a surrogate
 * pair. An unpaired surrogate counts as one byte, but it is never encoded: validation rejects it first and
 * [encodeUtf8] refuses it. Counts without building any buffer.
 */
internal fun utf8Length(chars: CharArray): Int {
    var bytes = 0
    var index = 0
    while (index < chars.size) {
        val c = chars[index]
        when {
            c.code < ASCII_LIMIT -> bytes += 1
            c.code < TWO_BYTE_LIMIT -> bytes += 2
            Character.isHighSurrogate(c) && index + 1 < chars.size && Character.isLowSurrogate(chars[index + 1]) -> {
                bytes += FOUR_BYTES
                index++
            }
            Character.isSurrogate(c) -> bytes += 1
            else -> bytes += THREE_BYTES
        }
        index++
    }
    return bytes
}

/** Whether [chars] holds an unpaired surrogate. Reads in place; keeps nothing. */
internal fun hasUnpairedSurrogate(chars: CharArray): Boolean = unpairedSurrogateIn(chars.size) { chars[it] }

/** Whether [text] holds an unpaired surrogate. */
internal fun hasUnpairedSurrogate(text: String): Boolean = unpairedSurrogateIn(text.length) { text[it] }

private inline fun unpairedSurrogateIn(length: Int, charAt: (Int) -> Char): Boolean {
    var index = 0
    var unpaired = false
    while (index < length && !unpaired) {
        val c = charAt(index)
        if (Character.isHighSurrogate(c) && index + 1 < length && Character.isLowSurrogate(charAt(index + 1))) {
            index++
        } else if (Character.isSurrogate(c)) {
            unpaired = true
        }
        index++
    }
    return unpaired
}

/**
 * Encodes [chars] as UTF-8 into a new `ByteArray` of exactly [utf8Length] bytes, through a `CharsetEncoder` that reads
 * the characters in place (`CharBuffer.wrap` copies nothing) and reports malformed input (`CodingErrorAction.REPORT`),
 * never replacing it. The returned array is the only plaintext buffer; the caller zeroes it. On any failure the
 * array is zeroed here before the exception leaves. [allocate] is the test seam that lets a test hold the buffer.
 *
 * @throws MalformedTextException if [chars] holds an unpaired surrogate.
 */
internal fun encodeUtf8(chars: CharArray, allocate: (Int) -> ByteArray = ::ByteArray): ByteArray {
    val bytes = allocate(utf8Length(chars))
    var encoded = false
    try {
        val encoder =
            Charsets.UTF_8.newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
        val output = ByteBuffer.wrap(bytes)
        val input = CharBuffer.wrap(chars)
        val result = encoder.encode(input, output, true)
        if (result.isError) throw MalformedTextException()
        check(result.isUnderflow && !input.hasRemaining() && !output.hasRemaining()) { "unexpected UTF-8 size" }
        check(encoder.flush(output).isUnderflow) { "unexpected UTF-8 flush" }
        encoded = true
    } finally {
        if (!encoded) bytes.fill(0)
    }
    return bytes
}

/**
 * Decodes the UTF-8 [bytes] of a decrypted secret into a new `CharArray` of exactly its length, with a `CharsetDecoder`
 * that reports malformed input (`CodingErrorAction.REPORT`): the text is never changed to `?` or U+FFFD. A blob that
 * does not decode is `Failure(Storage(DATABASE))`, with nothing about its content or position.
 *
 * Buffers: the intermediate `CharArray` that the decoder fills (at most one char per byte) is zeroed on every path,
 * success included. On success the caller owns the returned array and zeroes it; on failure nothing is returned.
 * [bytes] belongs to the caller. [allocate] is the test seam that lets a test hold the intermediate buffer. Unused in
 * production in change 4a; reveal and edit use it from change 4b.
 */
internal fun decodeUtf8(bytes: ByteArray, allocate: (Int) -> CharArray = ::CharArray): VaultResult<CharArray> {
    val scratch = allocate(bytes.size)
    var decoded: CharArray? = null
    try {
        val decoder =
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
        val output = CharBuffer.wrap(scratch)
        val input = ByteBuffer.wrap(bytes)
        var result = decoder.decode(input, output, true)
        if (result.isUnderflow) result = decoder.flush(output)
        if (result.isUnderflow) decoded = scratch.copyOf(output.position())
    } finally {
        scratch.fill('\u0000')
    }
    return decoded?.let { VaultResult.Success(it) } ?: VaultResult.Failure(VaultError.Storage(StorageProblem.DATABASE))
}

/**
 * The ASCII digits of [chars], skipping the spaces and hyphens of a card number, into a new `ByteArray`. Digits are
 * one byte each, so the result is already UTF-8. The caller has validated [chars] (see
 * `EntryValidator.isValidCardNumber`) and zeroes the result.
 */
internal fun cardDigits(chars: CharArray): ByteArray {
    var count = 0
    for (c in chars) if (c in '0'..'9') count++
    val digits = ByteArray(count)
    var next = 0
    for (c in chars) if (c in '0'..'9') digits[next++] = c.code.toByte()
    return digits
}
