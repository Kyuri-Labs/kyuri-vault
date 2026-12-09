package com.kyuri.vault.internal.keys

import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Owns one 32-byte session key (the Vault Key, or a key derived from it) and lends it to blocks of code.
 *
 * - [use] lends the array to a block. The block must not keep a reference to it after it returns.
 * - [release] overwrites the array with zeros. It is idempotent.
 * - [use] after [release] throws [IllegalStateException], a programming error.
 *
 * Unlike a bare reference swap, a read-write lock makes [release] wait for blocks that are running inside
 * [use] (so an operation can never run on a half-zeroed key) and makes every later [use] fail. A block must
 * not call [release] on its own holder: that would deadlock.
 *
 * [toString] never shows key material.
 */
internal class VaultKeyHolder(key: ByteArray) {
    private val lock = ReentrantReadWriteLock()
    private var key: ByteArray? = key

    init {
        require(key.size == KEY_LENGTH) { "key must be 32 bytes" }
    }

    /** Runs [block] with the key. Throws [IllegalStateException] if the key has been released. */
    fun <T> use(block: (ByteArray) -> T): T =
        lock.read {
            val current = checkNotNull(key) { "key has been released" }
            block(current)
        }

    /** Zeroes the key and makes later [use] calls fail. Calling it again does nothing. */
    fun release() {
        lock.write {
            key?.fill(0)
            key = null
        }
    }

    override fun toString(): String = "VaultKeyHolder(***)"

    internal companion object {
        const val KEY_LENGTH: Int = 32
    }
}
