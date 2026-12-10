package com.kyuri.vault.keypad

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class PinInputTest {
    private fun filled(vararg digits: Int) = PinInput(PIN_LENGTH).also { input -> digits.forEach(input::append) }

    private fun PinInput.text(): String = useChars { chars, length -> String(chars, 0, length) }

    @Test
    fun `toString never prints the digits, before or after close`() {
        val input = filled(4, 8, 1, 5, 9, 2)

        assertEquals("PinInput(***)", input.toString())
        assertFalse("481592" in "$input")
        input.close()
        assertEquals("PinInput(***)", input.toString())
    }

    @Test
    fun `append stores digits in order and isComplete turns true at the PIN length`() {
        val input = PinInput(PIN_LENGTH)
        assertEquals(0, input.length)
        assertFalse(input.isComplete)

        listOf(3, 0, 7, 9, 1).forEach(input::append)
        assertEquals(5, input.length)
        assertFalse(input.isComplete)

        input.append(2)
        assertEquals(PIN_LENGTH, input.length)
        assertTrue(input.isComplete)
        assertEquals("307912", input.text())
    }

    @Test
    fun `append beyond the PIN length is ignored`() {
        val input = filled(1, 2, 3, 4, 5, 6)

        input.append(7)
        input.append(8)

        assertEquals(PIN_LENGTH, input.length)
        assertEquals("123456", input.text())
    }

    @Test
    fun `digits outside 0 to 9 are rejected without echoing the value or the content`() {
        val input = filled(4, 4)

        listOf(-1, 10, 42, Int.MAX_VALUE, Int.MIN_VALUE).forEach { bad ->
            val error = assertThrows(IllegalArgumentException::class.java) { input.append(bad) }
            assertFalse("$bad" in error.message.orEmpty())
        }

        assertEquals(2, input.length)
        assertEquals("44", input.text())
    }

    @Test
    fun `every digit from 0 to 9 is accepted`() {
        val input = PinInput(10)

        (0..9).forEach(input::append)

        assertEquals("0123456789", input.text())
    }

    @Test
    fun `removeLast drops the last digit, zeroes its slot and does nothing when empty`() {
        val input = filled(1, 2, 3)

        input.removeLast()
        assertEquals(2, input.length)
        assertEquals("12", input.text())
        assertEquals('\u0000', input.useChars { chars, _ -> chars[2] })

        input.removeLast()
        input.removeLast()
        input.removeLast()
        assertEquals(0, input.length)
        assertFalse(input.isComplete)
    }

    @Test
    fun `removeLast on a complete input makes it incomplete`() {
        val input = filled(1, 2, 3, 4, 5, 6)

        input.removeLast()

        assertFalse(input.isComplete)
    }

    @Test
    fun `clear zeroes the whole buffer and the input can be reused`() {
        val input = filled(9, 8, 7, 6, 5, 4)

        input.clear()

        assertEquals(0, input.length)
        assertFalse(input.isComplete)
        input.useChars { chars, length ->
            assertEquals(0, length)
            assertArrayEquals(CharArray(PIN_LENGTH), chars)
        }
        input.append(1)
        assertEquals("1", input.text())
    }

    @Test
    fun `close zeroes the buffer and is idempotent`() {
        val input = filled(1, 3, 5, 7, 9, 0)
        var leaked: CharArray? = null
        input.useChars { chars, _ -> leaked = chars }

        input.close()
        input.close()

        assertArrayEquals(CharArray(PIN_LENGTH), leaked)
        assertEquals(0, input.length)
        assertFalse(input.isComplete)
    }

    @Test
    fun `use after close throws IllegalStateException without digits in the message`() {
        val input = filled(2, 4, 6, 8, 1, 3)
        input.close()

        val errors =
            listOf(
                assertThrows(IllegalStateException::class.java) { input.append(5) },
                assertThrows(IllegalStateException::class.java) { input.removeLast() },
                assertThrows(IllegalStateException::class.java) { check(input.useChars { _, length -> length } >= 0) },
            )

        errors.forEach { error -> assertFalse(error.message.orEmpty().any(Char::isDigit)) }
    }

    @Test
    fun `clear after close does nothing`() {
        val input = filled(1)
        input.close()

        input.clear()

        assertEquals(0, input.length)
    }

    @Test
    fun `a non-positive PIN length is rejected`() {
        assertThrows(IllegalArgumentException::class.java) { PinInput(0) }
        assertThrows(IllegalArgumentException::class.java) { PinInput(-1) }
    }

    @Test
    fun `mutating or closing from inside useChars throws instead of deadlocking`() {
        val input = filled(1, 2)

        input.useChars { _, _ ->
            assertThrows(IllegalStateException::class.java) { input.close() }
            assertThrows(IllegalStateException::class.java) { input.append(3) }
            assertThrows(IllegalStateException::class.java) { input.clear() }
            assertThrows(IllegalStateException::class.java) { input.removeLast() }
        }

        assertEquals("12", input.text())
    }

    @Test
    fun `close waits for a running read before zeroing`() {
        val input = filled(1, 2, 3, 4, 5, 6)
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        val intactDuringRead = AtomicBoolean(false)
        val reader =
            thread {
                input.useChars { chars, length ->
                    reading.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    intactDuringRead.set(String(chars, 0, length) == "123456")
                }
            }
        assertTrue(reading.await(5, TimeUnit.SECONDS))
        val closer = thread { input.close() }

        // The closer is blocked on the read lock, so the digits are still intact.
        closer.join(200)
        assertTrue(closer.isAlive)
        release.countDown()
        reader.join(5_000)
        closer.join(5_000)

        assertTrue(intactDuringRead.get())
        assertFalse(closer.isAlive)
        assertEquals(0, input.length)
    }

    private companion object {
        const val PIN_LENGTH = 6
    }
}
