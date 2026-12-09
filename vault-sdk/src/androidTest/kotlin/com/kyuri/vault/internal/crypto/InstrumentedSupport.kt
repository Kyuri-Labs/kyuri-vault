package com.kyuri.vault.internal.crypto

import java.nio.ByteBuffer

internal fun hex(text: String): ByteArray {
    require(text.length % 2 == 0) { "odd hex length" }
    return ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

internal fun bytesOf(buffer: ByteBuffer): ByteArray = ByteArray(buffer.capacity()) { buffer.get(it) }

internal fun isZeroed(buffer: ByteBuffer): Boolean = bytesOf(buffer).all { it == 0.toByte() }
