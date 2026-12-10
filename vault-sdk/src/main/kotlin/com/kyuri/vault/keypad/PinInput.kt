package com.kyuri.vault.keypad

import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

private const val MAX_DIGIT = 9

/**
 * PIN buffer: digits kept in a fixed `CharArray` that is zeroed on [clear] and [close]. It never exposes its
 * content through `toString()`.
 *
 * Only digits `0..9` are accepted; anything else throws `IllegalArgumentException` (a programming error).
 * [append] beyond the PIN length is ignored, so extra key presses cannot grow the PIN.
 *
 * Ownership: the app owns the instance obtained from `PinKeypad.newInput` and closes it; the SDK only borrows it
 * and never closes it.
 *
 * Threading: meant for one writer (the UI thread) while the SDK reads it. A reader borrowed by the SDK holds a
 * read lock, so [append], [removeLast], [clear] and [close] wait for it to finish; [close] never zeroes the
 * buffer under a running read. Calling a mutator from inside an SDK read of the same thread throws
 * `IllegalStateException` instead of deadlocking. After [close], [append] and [removeLast] throw
 * `IllegalStateException` (without digits in the message); [clear] and a second [close] do nothing, and
 * [length] is 0.
 */
public class PinInput internal constructor(private val pinLength: Int) : AutoCloseable {
    private val lock = ReentrantReadWriteLock()
    private val chars = CharArray(pinLength.also { require(it > 0) { "pinLength must be positive" } })

    // Guarded by `lock`: written under the write lock, read under the read lock.
    private var count = 0
    private var closed = false

    /** Number of digits entered so far; 0 after [clear] or [close]. */
    public val length: Int get() = lock.read { count }

    /** True when [length] has reached the PIN length. */
    public val isComplete: Boolean get() = lock.read { count == pinLength }

    /**
     * Adds [digit] at the end. Ignored when the PIN is already complete.
     *
     * @throws IllegalArgumentException if [digit] is not in `0..9`.
     * @throws IllegalStateException if the input is closed.
     */
    public fun append(digit: Int) {
        require(digit in 0..MAX_DIGIT) { "digit must be in 0..9" }
        mutate {
            check(!closed) { "PinInput is closed" }
            if (count < pinLength) {
                chars[count] = '0' + digit
                count++
            }
        }
    }

    /**
     * Removes the last digit and zeroes its slot. Does nothing when empty.
     *
     * @throws IllegalStateException if the input is closed.
     */
    public fun removeLast() {
        mutate {
            check(!closed) { "PinInput is closed" }
            if (count > 0) {
                count--
                chars[count] = '\u0000'
            }
        }
    }

    /** Zeroes every digit and returns to empty. Does nothing after [close]. */
    public fun clear() {
        mutate { wipe() }
    }

    /** Waits for running SDK reads, zeroes the digits and marks the input closed. Idempotent. */
    override fun close() {
        mutate {
            wipe()
            closed = true
        }
    }

    /** Always `PinInput(***)`. */
    override fun toString(): String = "PinInput(***)"

    /**
     * Runs [block] with the buffer and the number of digits in it. For the SDK only: the array is zeroed when the
     * input is cleared or closed, so the block must not keep a reference to it.
     *
     * @throws IllegalStateException if the input is closed.
     */
    internal fun <R> useChars(block: (chars: CharArray, length: Int) -> R): R =
        lock.read {
            check(!closed) { "PinInput is closed" }
            block(chars, count)
        }

    private fun wipe() {
        chars.fill('\u0000')
        count = 0
    }

    private inline fun mutate(block: () -> Unit) {
        check(lock.readHoldCount == 0) { "PinInput cannot be modified from inside useChars" }
        lock.write(block)
    }
}
