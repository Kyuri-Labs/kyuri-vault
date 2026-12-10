package com.kyuri.vault.internal.keys

import com.kyuri.vault.policy.AutoLockTimeout
import com.kyuri.vault.policy.ClipboardTimeout
import com.kyuri.vault.policy.KdfParams
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The binary format of `vault.keys`, format version 1 (design D2). Big-endian, no serialization library.
 *
 * | # | Field | Size | Encoding |
 * |---|---|---|---|
 * | 1 | magic | 4 | `KYVK` |
 * | 2 | format version | 1 | `1` |
 * | 3 | body length | 2 | u16, bytes after this header |
 * | 4 | `kdf_algorithm` | 1 | `1` = Argon2id |
 * | 5 | `kdf_salt` | 1 + 16 | length prefix (exactly 16) + bytes |
 * | 6 | `kdf_memory_kib`, `kdf_iterations`, `kdf_parallelism` | 12 | 3 × i32 |
 * | 7 | `vk_wrapped_by_pin` | 1 + 61 | length prefix (exactly 61) + bytes |
 * | 8 | `vk_wrapped_by_biometric` | 1 + 0 or 1 + n | length prefix (0 = absent, at most 128) + bytes |
 * | 9 | `failed_attempts` | 4 | i32, 0 to 10 000 |
 * | 10 | `lockout_remaining_ms` | 8 | i64, 0 to the schedule's longest wait |
 * | 11 | `lockout_step` | 1 | u8, index into the schedule |
 * | 12 | `wipe_after_failures` | 1 | 0 or 1 |
 * | 13 | `auto_lock`, `clipboard_timeout` | 2 | u8 explicit codes (not ordinals) |
 * | 14 | `created_at` | 8 | i64 epoch milliseconds, at least 0 |
 * | 15 | `attempts_mac` | 32 | HMAC-SHA256, no length prefix |
 *
 * A file without biometrics is 156 bytes; the limit is [MAX_FILE_SIZE]. Aliases are not stored: they are constants
 * of version 1.
 *
 * [parse] is total: it never throws and returns `null` for anything that is not exactly a valid version-1 file.
 * Every read goes through a cursor that checks the bytes left, there is no recursion and no allocation sized by
 * the input beyond the 255 bytes a one-byte prefix can ask for.
 */
internal object KeysFileCodec {
    /** The largest accepted file; a bigger file is rejected without being read whole. */
    const val MAX_FILE_SIZE: Int = 512

    /** Header: magic, version, body length. */
    const val HEADER_SIZE: Int = 7
    const val SALT_LENGTH: Int = 16
    const val WRAPPED_BY_PIN_LENGTH: Int = 61
    const val MAX_WRAPPED_BY_BIOMETRIC_LENGTH: Int = 128
    const val MAC_LENGTH: Int = 32

    /** Highest stored failure count; anything above is damage. */
    const val MAX_FAILED_ATTEMPTS: Int = 10_000

    // Sanity caps for the Argon2id parameters, which the MAC does not cover.
    const val MAX_KDF_MEMORY_KIB: Int = 1_048_576
    const val MAX_KDF_ITERATIONS: Int = 64
    const val MAX_KDF_PARALLELISM: Int = 16

    private const val FORMAT_VERSION = 1
    private const val KDF_ARGON2ID = 1
    private const val BYTE_MASK = 0xFF
    private const val BITS_PER_BYTE = 8
    private const val AUTO_LOCK_CODE_MINUTES_5 = 3
    private const val AUTO_LOCK_CODE_MINUTES_15 = 4
    private const val CLIPBOARD_CODE_SECONDS_60 = 3
    private const val LOW_INT_BYTE_SHIFT_BYTES = 4
    private const val LOW_INT_MASK = 0xFFFF_FFFFL
    private const val BODY_FIXED_SIZE = 149
    private const val MAC_LABEL_AND_FIELDS_SIZE = 49

    private val MAGIC: ByteArray = "KYVK".toByteArray(Charsets.US_ASCII)
    private val MAC_LABEL: ByteArray = "kyuri/attempts/v1".toByteArray(Charsets.US_ASCII)

    // --- Parse ---

    /**
     * Parses [bytes]. Returns the record, or `null` when the file is unreadable: wrong magic, unknown version or
     * code, a body length or length prefix that disagrees with the file, a value out of range for [limits],
     * trailing bytes or a size above [MAX_FILE_SIZE].
     */
    @Suppress("ReturnCount") // total parser: each rejection is an early exit before any further read
    fun parse(bytes: ByteArray, limits: KeysFileLimits): KeysFileRecord? {
        if (bytes.size < HEADER_SIZE || bytes.size > MAX_FILE_SIZE) return null
        val cursor = Cursor(bytes)
        val magicMatches = cursor.bytes(MAGIC.size).contentEquals(MAGIC)
        val versionMatches = cursor.u8() == FORMAT_VERSION
        val bodyLengthMatches = cursor.u16() == bytes.size - HEADER_SIZE
        if (!magicMatches || !versionMatches || !bodyLengthMatches) return null
        val record = readBody(cursor)
        val consumedExactly = cursor.ok && cursor.remaining == 0
        return if (record != null && consumedExactly && isValid(record, limits)) record else null
    }

    @Suppress("ReturnCount") // flat early exits keep each field check next to its read
    private fun readBody(cursor: Cursor): KeysFileRecord? {
        if (cursor.u8() != KDF_ARGON2ID) return null
        if (cursor.u8() != SALT_LENGTH) return null
        val salt = cursor.bytes(SALT_LENGTH)
        val kdf = KdfParams(memoryKiB = cursor.i32(), iterations = cursor.i32(), parallelism = cursor.i32())
        if (cursor.u8() != WRAPPED_BY_PIN_LENGTH) return null
        val wrappedByPin = cursor.bytes(WRAPPED_BY_PIN_LENGTH)
        val biometricLength = cursor.u8()
        if (biometricLength > MAX_WRAPPED_BY_BIOMETRIC_LENGTH) return null
        val wrappedByBiometric = if (biometricLength == 0) null else cursor.bytes(biometricLength)
        val failedAttempts = cursor.i32()
        val lockoutRemainingMs = cursor.i64()
        val lockoutStep = cursor.u8()
        val wipe = when (cursor.u8()) {
            0 -> false
            1 -> true
            else -> return null
        }
        val autoLock = autoLockOf(cursor.u8()) ?: return null
        val clipboard = clipboardOf(cursor.u8()) ?: return null
        val createdAtMs = cursor.i64()
        val mac = cursor.bytes(MAC_LENGTH)
        if (!cursor.ok) return null
        return KeysFileRecord(
            kdfSalt = salt,
            kdf = kdf,
            vkWrappedByPin = wrappedByPin,
            vkWrappedByBiometric = wrappedByBiometric,
            failedAttempts = failedAttempts,
            lockoutRemainingMs = lockoutRemainingMs,
            lockoutStep = lockoutStep,
            wipeAfterFailures = wipe,
            autoLock = autoLock,
            clipboardTimeout = clipboard,
            createdAtMs = createdAtMs,
            attemptsMac = mac,
        )
    }

    // --- Validity: the single definition of an acceptable record, used by parse and serialize ---

    /** True when [record] can be written and read back: sizes, ranges and the bounds of [limits]. */
    fun isValid(record: KeysFileRecord, limits: KeysFileLimits): Boolean =
        record.kdfSalt.size == SALT_LENGTH &&
            record.vkWrappedByPin.size == WRAPPED_BY_PIN_LENGTH &&
            (record.vkWrappedByBiometric?.size ?: 1) in 1..MAX_WRAPPED_BY_BIOMETRIC_LENGTH &&
            record.attemptsMac.size == MAC_LENGTH &&
            record.kdf.memoryKiB in 1..MAX_KDF_MEMORY_KIB &&
            record.kdf.iterations in 1..MAX_KDF_ITERATIONS &&
            record.kdf.parallelism in 1..MAX_KDF_PARALLELISM &&
            record.failedAttempts in 0..MAX_FAILED_ATTEMPTS &&
            record.lockoutRemainingMs in 0..limits.maxLockoutWaitMs &&
            record.lockoutStep in 0 until limits.stepCount &&
            record.createdAtMs >= 0

    // --- Serialize ---

    /**
     * The bytes of [record]. A record that [isValid] rejects is a programming error
     * (`IllegalArgumentException` without values), because the file would not read back.
     */
    fun serialize(record: KeysFileRecord, limits: KeysFileLimits): ByteArray {
        require(isValid(record, limits)) { "record is not valid for vault.keys" }
        val biometric = record.vkWrappedByBiometric
        val bodyLength = BODY_FIXED_SIZE + (biometric?.size ?: 0)
        val buffer = ByteBuffer.allocate(HEADER_SIZE + bodyLength).order(ByteOrder.BIG_ENDIAN)
        buffer.put(MAGIC)
        buffer.put(FORMAT_VERSION.toByte())
        buffer.putShort(bodyLength.toShort())
        buffer.put(KDF_ARGON2ID.toByte())
        buffer.put(SALT_LENGTH.toByte()).put(record.kdfSalt)
        buffer.putInt(record.kdf.memoryKiB).putInt(record.kdf.iterations).putInt(record.kdf.parallelism)
        buffer.put(WRAPPED_BY_PIN_LENGTH.toByte()).put(record.vkWrappedByPin)
        buffer.put((biometric?.size ?: 0).toByte())
        if (biometric != null) buffer.put(biometric)
        buffer.putInt(record.failedAttempts)
        buffer.putLong(record.lockoutRemainingMs)
        buffer.put(record.lockoutStep.toByte())
        buffer.put(if (record.wipeAfterFailures) 1 else 0)
        buffer.put(codeOf(record.autoLock).toByte())
        buffer.put(codeOf(record.clipboardTimeout).toByte())
        buffer.putLong(record.createdAtMs)
        buffer.put(record.attemptsMac)
        return buffer.array()
    }

    // --- MAC input ---

    /**
     * The bytes the attempts MAC covers, in fixed widths so the encoding is injective:
     *
     * `"kyuri/attempts/v1"` (17) ‖ `kdf_salt` (16) ‖ `failed_attempts` (i32) ‖ `lockout_remaining_ms` (i64) ‖
     * `lockout_step` (u8) ‖ `wipe_after_failures` (u8) ‖ `auto_lock` (u8 code) ‖ `clipboard_timeout` (u8 code)
     *
     * 49 bytes. The salt binds the MAC to this vault. `attempts_mac` itself, the KDF parameters, the wrapped
     * keys and `created_at` are not covered. Nothing in it is secret.
     */
    fun macInput(record: KeysFileRecord): ByteArray {
        val buffer = ByteBuffer.allocate(MAC_LABEL_AND_FIELDS_SIZE).order(ByteOrder.BIG_ENDIAN)
        buffer.put(MAC_LABEL)
        buffer.put(record.kdfSalt)
        buffer.putInt(record.failedAttempts)
        buffer.putLong(record.lockoutRemainingMs)
        buffer.put(record.lockoutStep.toByte())
        buffer.put(if (record.wipeAfterFailures) 1 else 0)
        buffer.put(codeOf(record.autoLock).toByte())
        buffer.put(codeOf(record.clipboardTimeout).toByte())
        return buffer.array()
    }

    // --- Explicit codes (never ordinals) ---

    private fun codeOf(value: AutoLockTimeout): Int =
        when (value) {
            AutoLockTimeout.SECONDS_30 -> 1
            AutoLockTimeout.MINUTE_1 -> 2
            AutoLockTimeout.MINUTES_5 -> AUTO_LOCK_CODE_MINUTES_5
            AutoLockTimeout.MINUTES_15 -> AUTO_LOCK_CODE_MINUTES_15
        }

    private fun autoLockOf(code: Int): AutoLockTimeout? = AutoLockTimeout.entries.firstOrNull { codeOf(it) == code }

    private fun codeOf(value: ClipboardTimeout): Int =
        when (value) {
            ClipboardTimeout.SECONDS_15 -> 1
            ClipboardTimeout.SECONDS_30 -> 2
            ClipboardTimeout.SECONDS_60 -> CLIPBOARD_CODE_SECONDS_60
        }

    private fun clipboardOf(code: Int): ClipboardTimeout? = ClipboardTimeout.entries.firstOrNull { codeOf(it) == code }

    /**
     * Forward-only reader that checks every read against the bytes left. After a read that does not fit, [ok] is
     * `false`, every later read returns zero (or an empty array) and nothing throws.
     */
    private class Cursor(private val data: ByteArray) {
        private var position = 0

        var ok = true
            private set

        val remaining: Int get() = data.size - position

        fun u8(): Int = if (take(1)) data[position - 1].toInt() and BYTE_MASK else 0

        fun u16(): Int = (u8() shl BITS_PER_BYTE) or u8()

        fun i32(): Int = (u16() shl (2 * BITS_PER_BYTE)) or u16()

        fun i64(): Long =
            (i32().toLong() shl (LOW_INT_BYTE_SHIFT_BYTES * BITS_PER_BYTE)) or (i32().toLong() and LOW_INT_MASK)

        fun bytes(count: Int): ByteArray =
            if (take(count)) data.copyOfRange(position - count, position) else ByteArray(0)

        /** Advances by [count] if that many bytes are left; otherwise marks the cursor failed. */
        private fun take(count: Int): Boolean {
            if (!ok || count < 0 || count > remaining) {
                ok = false
                return false
            }
            position += count
            return true
        }
    }
}
