package com.kyuri.vault.internal.keys

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

class BoundedReadTest {
    /** An endless stream that counts the bytes handed out, to prove the read is bounded. */
    private class Endless : InputStream() {
        var served = 0L

        override fun read(): Int {
            served++
            return 0
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            served += len
            return len
        }
    }

    @Test
    fun `an endless stream is refused after reading at most the limit plus one byte`() {
        val stream = Endless()
        assertNull(readBounded(stream, 512))
        assertEquals(513, stream.served)
    }

    @Test
    fun `a stream of exactly the limit is returned whole`() {
        val data = ByteArray(512) { it.toByte() }
        assertArrayEquals(data, readBounded(ByteArrayInputStream(data), 512))
    }

    @Test
    fun `a stream one byte over the limit is refused`() {
        assertNull(readBounded(ByteArrayInputStream(ByteArray(513)), 512))
    }

    @Test
    fun `an empty stream and a short stream are returned as they are`() {
        assertArrayEquals(ByteArray(0), readBounded(ByteArrayInputStream(ByteArray(0)), 512))
        assertArrayEquals(byteArrayOf(1, 2, 3), readBounded(ByteArrayInputStream(byteArrayOf(1, 2, 3)), 512))
    }

    @Test
    fun `a stream that returns a few bytes at a time is read completely`() {
        val data = ByteArray(300) { it.toByte() }
        val slow = object : InputStream() {
            private var position = 0

            override fun read(): Int = if (position < data.size) data[position++].toInt() and 0xFF else -1

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (position >= data.size) return -1
                val count = minOf(len, 7, data.size - position)
                data.copyInto(b, off, position, position + count)
                position += count
                return count
            }
        }
        assertArrayEquals(data, readBounded(slow, 512))
    }

    @Test
    fun `an I-O error propagates`() {
        val failing = object : InputStream() {
            override fun read(): Int = throw IOException("disk")
        }
        assertThrows(IOException::class.java) { readBounded(failing, 512) }
    }
}
