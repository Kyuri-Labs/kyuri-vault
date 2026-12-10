package com.kyuri.vault.internal.keys

import java.io.IOException
import java.io.InputStream

/**
 * Reads [input] to its end but never more than [maxBytes] bytes into memory. Returns `null` when the stream holds
 * more than [maxBytes] bytes (at most `maxBytes + 1` bytes were read to find out), so a hostile huge file is never
 * loaded whole. An I/O error propagates as [IOException].
 */
internal fun readBounded(input: InputStream, maxBytes: Int): ByteArray? {
    val buffer = ByteArray(maxBytes + 1)
    var total = 0
    while (total < buffer.size) {
        val read = input.read(buffer, total, buffer.size - total)
        if (read < 0) break
        total += read
    }
    return if (total > maxBytes) null else buffer.copyOf(total)
}
