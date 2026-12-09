package com.kyuri.vault.internal.crypto

import java.security.SecureRandom

/** Decodes a hexadecimal literal (no separators); the empty string gives an empty array. */
internal fun hex(text: String): ByteArray {
    require(text.length % 2 == 0) { "odd hex length" }
    return ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

/** A `SecureRandom` that replays [values] in order, so a test can fix the IV of an encryption. */
internal class ReplayRandom(vararg values: ByteArray) : SecureRandom() {
    private val queue = ArrayDeque(values.map { it.copyOf() })

    override fun nextBytes(bytes: ByteArray) {
        val next = queue.removeFirst()
        require(next.size == bytes.size) { "unexpected request size" }
        next.copyInto(bytes)
    }
}

/** A fixed 32-byte key for tests that only need some key. */
internal fun testKey(seed: Int): ByteArray = ByteArray(32) { (seed + it).toByte() }

internal fun resourceBytes(path: String): ByteArray {
    val stream = checkNotNull(object {}.javaClass.classLoader!!.getResourceAsStream(path)) { "missing resource $path" }
    return stream.use { it.readBytes() }
}
