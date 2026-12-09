package com.kyuri.vault.secrets

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class SecretValueTest {
    private val secret = "Zq9#Xk7!".toCharArray()

    @Test
    fun `toString never prints the content`() {
        val value = SecretValue.wrap(secret.copyOf())

        assertEquals("SecretValue(***)", value.toString())
        assertFalse("Zq9" in "$value")
        value.close()
        assertEquals("SecretValue(***)", value.toString())
    }

    @Test
    fun `wrap copies the characters and zeroes the source`() {
        val source = secret.copyOf()

        val value = SecretValue.wrap(source)

        assertTrue(source.all { it == '\u0000' })
        assertEquals(secret.size, source.size)
        assertEquals(secret.size, value.length)
        assertEquals(String(secret), value.useChars { String(it) })
    }

    @Test
    fun `wrap of an empty array gives an empty value`() {
        val value = SecretValue.wrap(CharArray(0))

        assertEquals(0, value.length)
        assertEquals(0, value.useChars { it.size })
    }

    @Test
    fun `useChars returns the block result`() {
        val value = SecretValue.wrap(secret.copyOf())

        assertEquals(secret.size, value.useChars { it.size })
    }

    @Test
    fun `close zeroes the held array`() {
        val value = SecretValue.wrap(secret.copyOf())
        val held = AtomicReference<CharArray>()
        value.useChars { held.set(it) }

        value.close()

        assertArrayEquals(CharArray(secret.size), held.get())
    }

    @Test
    fun `closing twice does nothing`() {
        val value = SecretValue.wrap(secret.copyOf())

        value.close()
        value.close()

        assertThrows(IllegalStateException::class.java) { value.useChars { } }
    }

    @Test
    fun `useChars after close throws without secret characters in message or cause`() {
        val value = SecretValue.wrap(secret.copyOf())
        value.close()

        val error = assertThrows(IllegalStateException::class.java) { value.useChars { } }

        val text = "${error.message} ${error.cause}"
        // The secret uses characters that the fixed message does not contain, so any occurrence is a leak.
        secret.forEach { char -> assertFalse(text.contains(char), "message leaks a secret character") }
        assertNull(error.cause)
    }

    @Test
    fun `length is available after close`() {
        val value = SecretValue.wrap(secret.copyOf())
        value.close()

        assertEquals(secret.size, value.length)
    }

    @Test
    fun `close from inside useChars is a programming error and does not deadlock`() {
        val value = SecretValue.wrap(secret.copyOf())

        assertThrows(IllegalStateException::class.java) { value.useChars { value.close() } }

        // The value is still open and usable.
        assertEquals(secret.size, value.useChars { it.size })
    }

    @Test
    fun `an exception in the block releases the read lock`() {
        val value = SecretValue.wrap(secret.copyOf())

        assertThrows(IllegalArgumentException::class.java) { value.useChars { throw IllegalArgumentException() } }

        value.close()
    }

    @Test
    fun `close waits for a running read and leaves zeros`() {
        val value = SecretValue.wrap(secret.copyOf())
        val readerInside = CountDownLatch(1)
        val letReaderFinish = CountDownLatch(1)
        val held = AtomicReference<CharArray>()
        val charsSeenByReader = AtomicReference<String>()
        val closeReturned = AtomicBoolean(false)

        val reader =
            thread {
                value.useChars { chars ->
                    held.set(chars)
                    readerInside.countDown()
                    assertTrue(letReaderFinish.await(WAIT_SECONDS, TimeUnit.SECONDS))
                    charsSeenByReader.set(String(chars))
                }
            }
        assertTrue(readerInside.await(WAIT_SECONDS, TimeUnit.SECONDS))

        val closer =
            thread {
                value.close()
                closeReturned.set(true)
            }
        // Deterministic: wait until the closer is parked on the write lock, without sleeping.
        while (closer.state != Thread.State.WAITING) Thread.onSpinWait()

        assertFalse(closeReturned.get(), "close returned while a read was running")
        letReaderFinish.countDown()
        reader.join(WAIT_MILLIS)
        closer.join(WAIT_MILLIS)

        assertTrue(closeReturned.get())
        assertEquals(String(secret), charsSeenByReader.get(), "the reader saw intact characters")
        assertArrayEquals(CharArray(secret.size), held.get())
    }

    @Test
    fun `a read started after close throws and never sees the characters`() {
        val value = SecretValue.wrap(secret.copyOf())
        val outcome = AtomicReference<Throwable>()
        value.close()

        thread { runCatching { value.useChars { it.size } }.onFailure(outcome::set) }.join(WAIT_MILLIS)

        assertTrue(outcome.get() is IllegalStateException)
    }

    @Test
    fun `concurrent readers and one close never observe a partially zeroed array`() {
        repeat(ITERATIONS) {
            val value = SecretValue.wrap(secret.copyOf())
            val start = CountDownLatch(1)
            val torn = AtomicBoolean(false)
            val readers =
                List(READERS) {
                    thread {
                        start.await()
                        runCatching {
                            value.useChars { chars ->
                                val zeros = chars.count { it == '\u0000' }
                                if (zeros != 0) torn.set(true)
                            }
                        }
                    }
                }
            val closer = thread { start.await(); value.close() }
            start.countDown()
            (readers + closer).forEach { worker -> worker.join(WAIT_MILLIS) }

            assertFalse(torn.get(), "a reader saw a partially zeroed array")
        }
    }

    private companion object {
        const val WAIT_SECONDS = 10L
        const val WAIT_MILLIS = 10_000L
        const val ITERATIONS = 50
        const val READERS = 4
    }
}
