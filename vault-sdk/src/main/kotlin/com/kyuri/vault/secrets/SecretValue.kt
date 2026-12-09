package com.kyuri.vault.secrets

import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * A sensitive value held as a `CharArray` that is zeroed on [close]. It never exposes its content through
 * `toString()`.
 *
 * Thread-safe: [useChars] holds a read lock, so [close] waits for every running read to finish and then zeroes
 * the array. Closing twice does nothing; [useChars] after [close] throws `IllegalStateException`, a programming
 * error. Do not call [close] from inside the [useChars] block of the same thread: it would wait for itself, so
 * it throws `IllegalStateException` instead.
 *
 * Ownership: the SDK borrows `SecretValue` arguments and never closes them; the caller closes them.
 */
public class SecretValue private constructor(private val chars: CharArray) : AutoCloseable {
    private val lock = ReentrantReadWriteLock()

    // Guarded by `lock`: written under the write lock, read under the read lock.
    private var closed = false

    /** Number of characters. It stays available after [close] and reveals no content. */
    public val length: Int = chars.size

    /**
     * Runs [block] with the characters and returns its result. Not `inline`, so the lock is held for the whole
     * block. Do not keep a reference to the array: it is zeroed when the value closes.
     *
     * @throws IllegalStateException if the value is closed.
     */
    public fun <R> useChars(block: (CharArray) -> R): R =
        lock.read {
            check(!closed) { "SecretValue is closed" }
            block(chars)
        }

    /** Waits for running reads, zeroes the characters and marks the value closed. Idempotent. */
    override fun close() {
        check(lock.readHoldCount == 0) { "SecretValue cannot be closed from inside useChars" }
        lock.write {
            if (!closed) {
                chars.fill('\u0000')
                closed = true
            }
        }
    }

    /** Always `SecretValue(***)`. */
    override fun toString(): String = "SecretValue(***)"

    public companion object {
        /** Copies [chars] into a new value and zeroes the original array. */
        public fun wrap(chars: CharArray): SecretValue {
            val copy = chars.copyOf()
            chars.fill('\u0000')
            return SecretValue(copy)
        }
    }
}
