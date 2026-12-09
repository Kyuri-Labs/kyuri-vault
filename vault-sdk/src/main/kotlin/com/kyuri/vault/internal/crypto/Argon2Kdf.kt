package com.kyuri.vault.internal.crypto

import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.policy.KdfParams
import com.lambdapioneer.argon2kt.Argon2Exception
import com.lambdapioneer.argon2kt.Argon2Kt
import com.lambdapioneer.argon2kt.Argon2Mode
import com.lambdapioneer.argon2kt.Argon2Version
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer

/**
 * The native Argon2id call, behind a seam so unit tests can replace it (error mapping, parameters, buffers).
 * The only production implementation is [Argon2KtEngine].
 */
internal interface Argon2Engine {
    /**
     * Runs Argon2id version 0x13 with no secret and no associated data, and returns the raw hash buffer
     * (`hashLength` bytes). [password] and [salt] are direct buffers owned by the caller. The caller zeroes the
     * returned buffer. May throw [Argon2Exception].
     */
    fun hash(password: ByteBuffer, salt: ByteBuffer, params: KdfParams, hashLength: Int): ByteBuffer
}

/** [Argon2Engine] over the argon2kt `ByteBuffer` overload. */
internal class Argon2KtEngine : Argon2Engine {
    private val argon2: Argon2Kt by lazy { Argon2Kt() }

    override fun hash(password: ByteBuffer, salt: ByteBuffer, params: KdfParams, hashLength: Int): ByteBuffer {
        val result = argon2.hash(
            Argon2Mode.ARGON2_ID,
            password,
            salt,
            params.iterations,
            params.memoryKiB,
            params.parallelism,
            hashLength,
            Argon2Version.V13,
        )
        // The result also carries the encoded form ("$argon2id$...$hash"), which repeats the hash in base64.
        zeroBuffer(result.encodedOutput)
        return result.rawHash
    }
}

/**
 * Derives the PIN secret: Argon2id (version 0x13) over the PIN as ASCII bytes, a salt and the [KdfParams] it is
 * given, with a 32-byte output (design D4).
 *
 * - **Parameters** always arrive from the validated `SecurityPolicy`; no code path here lowers them.
 * - **One at a time.** A process-wide `Semaphore(1)` allows a single derivation (64 MiB or more) in the whole
 *   process. A caller that waits for it can be cancelled.
 * - **Buffers.** The PIN and the salt are copied into direct buffers allocated here, and the raw hash comes
 *   back in a native buffer; all three are zeroed in `finally`, also on cancellation. The `CharArray` the
 *   caller passes is borrowed and is not modified; its owner zeroes it. The returned array is the caller's.
 * - **Cancellation.** The native call cannot be interrupted, so the coroutine checks `ensureActive()` before
 *   and after it. A result that completes after cancellation is zeroed and the `CancellationException` is
 *   thrown.
 * - **Errors.** Memory that cannot be allocated returns [VaultError.InsufficientMemory]; the parameters are
 *   never changed. Any other native failure is a programming error and propagates.
 *
 * Runs on `dispatchers.default` (CPU work), so it is main-safe. [engine] and [allocateDirect] are seams for
 * unit tests (error mapping and buffer hygiene); production uses the defaults.
 */
internal class Argon2Kdf(
    private val dispatchers: VaultDispatchers,
    private val engine: Argon2Engine = Argon2KtEngine(),
    private val allocateDirect: (Int) -> ByteBuffer = ByteBuffer::allocateDirect,
) {
    /**
     * Returns the 32-byte PIN secret, or [VaultError.InsufficientMemory].
     *
     * @throws IllegalArgumentException if [pin] is empty or holds a non-ASCII character, or [salt] is empty.
     */
    suspend fun derive(pin: CharArray, salt: ByteArray, params: KdfParams): VaultResult<ByteArray> {
        require(pin.isNotEmpty()) { "PIN must not be empty" }
        require(pin.all { it.code < ASCII_LIMIT }) { "PIN must be ASCII" }
        require(salt.isNotEmpty()) { "salt must not be empty" }
        // Set inside the worker as soon as a hash exists, so that a cancellation raised by withContext after the
        // block completed still finds it here and zeroes it.
        var produced: ByteArray? = null
        try {
            val result = permit.withPermit {
                withContext(dispatchers.default) {
                    runDerivation(pin, salt, params).also { if (it is VaultResult.Success) produced = it.value }
                }
            }
            produced = null
            return result
        } finally {
            produced?.fill(0)
        }
    }

    private fun CoroutineScope.runDerivation(
        pin: CharArray,
        salt: ByteArray,
        params: KdfParams,
    ): VaultResult<ByteArray> {
        val buffers = NativeBuffers()
        var hash: ByteArray? = null
        try {
            ensureActive()
            hash = computeHash(buffers, pin, salt, params)
            ensureActive()
            val result = hash
            hash = null
            return if (result == null) outOfMemory() else VaultResult.Success(result)
        } finally {
            buffers.zeroAll()
            hash?.fill(0)
        }
    }

    /** The direct buffers of one derivation; [zeroAll] clears whichever were allocated. */
    private class NativeBuffers {
        var password: ByteBuffer? = null
        var salt: ByteBuffer? = null
        var rawHash: ByteBuffer? = null

        fun zeroAll() {
            password?.let(::zeroBuffer)
            salt?.let(::zeroBuffer)
            rawHash?.let(::zeroBuffer)
        }
    }

    /** Returns the 32-byte hash, or null when memory for the buffers or the native work is not available. */
    private fun computeHash(buffers: NativeBuffers, pin: CharArray, salt: ByteArray, params: KdfParams): ByteArray? {
        buffers.password = allocateDirectOrNull(pin.size)
        buffers.salt = if (buffers.password == null) null else allocateDirectOrNull(salt.size)
        val password = buffers.password
        val saltBuffer = buffers.salt
        if (password == null || saltBuffer == null) return null
        for (i in pin.indices) password.put(i, pin[i].code.toByte())
        for (i in salt.indices) saltBuffer.put(i, salt[i])
        buffers.rawHash = hashOrNull(password, saltBuffer, params)
        return buffers.rawHash?.let(::copyOf)
    }

    /** `allocateDirect` can fail with `OutOfMemoryError` when native memory is exhausted. */
    private fun allocateDirectOrNull(size: Int): ByteBuffer? =
        try {
            allocateDirect(size)
        } catch (_: OutOfMemoryError) {
            null
        }

    /** Returns the raw hash, or null when the native code reports that it could not allocate memory. */
    private fun hashOrNull(password: ByteBuffer, salt: ByteBuffer, params: KdfParams): ByteBuffer? =
        try {
            engine.hash(password, salt, params, OUTPUT_LENGTH)
        } catch (e: Argon2Exception) {
            if (isMemoryFailure(e)) null else throw e
        }

    private fun outOfMemory(): VaultResult<ByteArray> = VaultResult.Failure(VaultError.InsufficientMemory)

    private fun copyOf(rawHash: ByteBuffer): ByteArray {
        check(rawHash.capacity() >= OUTPUT_LENGTH) { "unexpected hash length" }
        val view = rawHash.duplicate()
        view.clear()
        val out = ByteArray(OUTPUT_LENGTH)
        view.get(out)
        return out
    }

    internal companion object {
        const val OUTPUT_LENGTH: Int = 32

        private const val ASCII_LIMIT = 0x80

        /** `ARGON2_MEMORY_ALLOCATION_ERROR` of the Argon2 reference library. */
        private const val CODE_MEMORY_ALLOCATION_ERROR = -22

        /** `ARGON2JNI_MALLOC_FAILED` of the argon2kt JNI layer. */
        private const val CODE_JNI_MALLOC_FAILED = 1003

        /** One derivation at a time in the whole process (64 MiB or more each). */
        private val permit = Semaphore(1)

        /**
         * `Argon2Exception` carries no code accessor; argon2kt 1.6.0 builds its message as
         * `"<ERROR_NAME> (<code>)"`, so the code is read from the end of the message. A unit test builds the
         * exception with the library itself to pin this format.
         */
        internal fun isMemoryFailure(e: Argon2Exception): Boolean {
            val message = e.message ?: return false
            return message.endsWith("($CODE_MEMORY_ALLOCATION_ERROR)") || message.endsWith("($CODE_JNI_MALLOC_FAILED)")
        }
    }
}

/** Overwrites the whole buffer with zeros, whatever its position and limit. */
internal fun zeroBuffer(buffer: ByteBuffer) {
    buffer.clear()
    for (i in 0 until buffer.capacity()) buffer.put(i, 0)
}
