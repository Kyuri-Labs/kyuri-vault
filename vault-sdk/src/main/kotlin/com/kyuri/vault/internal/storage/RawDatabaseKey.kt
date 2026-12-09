package com.kyuri.vault.internal.storage

/**
 * Builds the SQLCipher raw key form (design D8, `oss-local-database.md` section 2.2): the ASCII bytes of
 * `x'`, 64 lowercase hexadecimal digits and `'`, 67 bytes in total. SQLCipher then applies no passphrase
 * derivation. No `String` is ever created: the digits come from a lookup table into the output array.
 */
internal object RawDatabaseKey {
    const val KEY_LENGTH: Int = 32
    private const val PREFIX_LENGTH = 2 // x and the opening quote
    const val ENCODED_LENGTH: Int = PREFIX_LENGTH + KEY_LENGTH * 2 + 1

    private val HEX_DIGITS: ByteArray = "0123456789abcdef".toByteArray(Charsets.US_ASCII)
    private const val PREFIX_X: Byte = 'x'.code.toByte()
    private const val QUOTE: Byte = '\''.code.toByte()
    private const val BYTE_MASK = 0xFF
    private const val NIBBLE_MASK = 0x0F
    private const val NIBBLE_BITS = 4

    /**
     * Returns the 67-byte raw key for [dbKey] and zeroes [dbKey]. The caller zeroes the returned array after
     * the database is closed.
     *
     * @throws IllegalArgumentException if [dbKey] is not 32 bytes (it is left untouched then).
     */
    fun from(dbKey: ByteArray): ByteArray {
        require(dbKey.size == KEY_LENGTH) { "database key must be 32 bytes" }
        val encoded = ByteArray(ENCODED_LENGTH)
        try {
            encoded[0] = PREFIX_X
            encoded[1] = QUOTE
            var out = PREFIX_LENGTH
            for (byte in dbKey) {
                val value = byte.toInt() and BYTE_MASK
                encoded[out++] = HEX_DIGITS[value shr NIBBLE_BITS]
                encoded[out++] = HEX_DIGITS[value and NIBBLE_MASK]
            }
            encoded[ENCODED_LENGTH - 1] = QUOTE
            return encoded
        } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
            encoded.fill(0)
            throw e
        } finally {
            dbKey.fill(0)
        }
    }
}
