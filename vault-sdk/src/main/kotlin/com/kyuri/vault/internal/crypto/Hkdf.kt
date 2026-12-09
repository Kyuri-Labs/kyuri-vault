package com.kyuri.vault.internal.crypto

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * HKDF-SHA256 as specified by RFC 5869, over `javax.crypto.Mac("HmacSHA256")`. The SDK implements it itself
 * (about 30 lines) so that no third-party crypto library is needed.
 *
 * Every intermediate array (PRK, expansion blocks) is zeroed before the function returns. The caller owns
 * and zeroes the input key material and the returned key.
 */
internal object Hkdf {
    const val HASH_LENGTH: Int = 32
    const val MAX_OUTPUT_LENGTH: Int = 255 * HASH_LENGTH

    private const val ALGORITHM = "HmacSHA256"

    /**
     * Derives [length] bytes from [ikm], [salt] and [info]. An empty [salt] is replaced by [HASH_LENGTH]
     * zero bytes, as RFC 5869 section 2.2 prescribes.
     *
     * @throws IllegalArgumentException if [length] is not in `1..MAX_OUTPUT_LENGTH`.
     */
    fun derive(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..MAX_OUTPUT_LENGTH) { "HKDF output length out of range" }
        val prk = extract(salt, ikm)
        try {
            return expand(prk, info, length)
        } finally {
            prk.fill(0)
        }
    }

    /** RFC 5869 section 2.2: `PRK = HMAC-Hash(salt, IKM)`. */
    private fun extract(salt: ByteArray, ikm: ByteArray): ByteArray {
        val effectiveSalt = if (salt.isEmpty()) ByteArray(HASH_LENGTH) else salt.copyOf()
        try {
            val mac = Mac.getInstance(ALGORITHM)
            mac.init(SecretKeySpec(effectiveSalt, ALGORITHM))
            return mac.doFinal(ikm)
        } finally {
            effectiveSalt.fill(0)
        }
    }

    /** RFC 5869 section 2.3: `T(i) = HMAC-Hash(PRK, T(i-1) | info | i)`, output is the first [length] bytes. */
    private fun expand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance(ALGORITHM)
        mac.init(SecretKeySpec(prk, ALGORITHM))
        val output = ByteArray(length)
        var block = ByteArray(0)
        try {
            var written = 0
            var counter = 1
            while (written < length) {
                mac.update(block)
                mac.update(info)
                mac.update(counter.toByte())
                block.fill(0)
                block = mac.doFinal()
                val take = minOf(HASH_LENGTH, length - written)
                block.copyInto(output, destinationOffset = written, startIndex = 0, endIndex = take)
                written += take
                counter++
            }
            return output
        } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
            output.fill(0)
            throw e
        } finally {
            block.fill(0)
        }
    }
}
