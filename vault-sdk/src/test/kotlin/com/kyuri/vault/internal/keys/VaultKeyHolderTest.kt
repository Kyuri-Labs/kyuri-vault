package com.kyuri.vault.internal.keys

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class VaultKeyHolderTest {
    private fun key() = ByteArray(32) { (it + 1).toByte() }

    @Test
    fun `use lends the key bytes`() {
        val holder = VaultKeyHolder(key())
        assertArrayEquals(key(), holder.use { it.copyOf() })
    }

    @Test
    fun `use returns the value of the block`() {
        assertEquals(42, VaultKeyHolder(key()).use { 42 })
    }

    @Test
    fun `release zeroes the buffer it owns`() {
        val owned = key()
        val holder = VaultKeyHolder(owned)
        holder.release()
        assertTrue(owned.all { it == 0.toByte() })
    }

    @Test
    fun `use after release is a programming error`() {
        val holder = VaultKeyHolder(key())
        holder.release()
        assertThrows(IllegalStateException::class.java) { holder.use { } }
    }

    @Test
    fun `release is idempotent`() {
        val owned = key()
        val holder = VaultKeyHolder(owned)
        holder.release()
        holder.release()
        assertTrue(owned.all { it == 0.toByte() })
        assertThrows(IllegalStateException::class.java) { holder.use { } }
    }

    @Test
    fun `the block's exception propagates and the key stays usable`() {
        val holder = VaultKeyHolder(key())
        assertThrows(IllegalArgumentException::class.java) { holder.use { throw IllegalArgumentException("boom") } }
        assertArrayEquals(key(), holder.use { it.copyOf() })
    }

    @Test
    fun `a key that is not 32 bytes is rejected`() {
        assertThrows(IllegalArgumentException::class.java) { VaultKeyHolder(ByteArray(31)) }
        assertThrows(IllegalArgumentException::class.java) { VaultKeyHolder(ByteArray(33)) }
    }

    @Test
    fun `toString never shows key material`() {
        val text = VaultKeyHolder(key()).toString()
        assertEquals("VaultKeyHolder(***)", text)
        assertFalse(text.contains("1, 2"))
    }

    @Test
    fun `release waits for a running use and never zeroes a key that is in use`() {
        val owned = key()
        val holder = VaultKeyHolder(owned)
        val inside = CountDownLatch(1)
        val letGo = CountDownLatch(1)
        val released = AtomicBoolean(false)
        val seenDuringUse = arrayOfNulls<ByteArray>(1)
        val user = Thread {
            holder.use { bytes ->
                inside.countDown()
                letGo.await(10, TimeUnit.SECONDS)
                seenDuringUse[0] = bytes.copyOf()
            }
        }
        val releaser = Thread {
            holder.release()
            released.set(true)
        }
        user.start()
        assertTrue(inside.await(10, TimeUnit.SECONDS))
        releaser.start()
        // Wait until the releaser is blocked on the lock; it cannot finish while the block runs.
        while (releaser.state == Thread.State.RUNNABLE || releaser.state == Thread.State.NEW) Thread.onSpinWait()
        assertFalse(released.get())
        letGo.countDown()
        user.join(10_000)
        releaser.join(10_000)
        assertTrue(released.get())
        assertArrayEquals(key(), seenDuringUse[0])
        assertTrue(owned.all { it == 0.toByte() })
    }

    @Test
    fun `the holder lends the very array it owns, not a copy`() {
        val owned = key()
        assertSame(owned, VaultKeyHolder(owned).use { it })
    }
}
