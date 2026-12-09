package com.kyuri.vault.internal.crypto

import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.TestDispatchers
import com.kyuri.vault.policy.KdfParams
import com.kyuri.vault.policy.SecurityPolicy
import com.lambdapioneer.argon2kt.Argon2Exception
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer

private fun bytesOf(buffer: ByteBuffer): ByteArray = ByteArray(buffer.capacity()) { buffer.get(it) }

/** Argon2Kdf over a fake native call: error mapping, parameters and buffer hygiene (design D4). */
class Argon2KdfTest {
    private companion object {
        /** `ARGON2_INCORRECT_PARAMETER` of the Argon2 library: any code that is not a memory failure. */
        const val OTHER_CODE = -25
    }

    private class FakeEngine(private val onHash: (FakeEngine) -> Unit = {}) : Argon2Engine {
        var calls = 0
        var params: KdfParams? = null
        var passwordSeen: ByteArray? = null
        var saltSeen: ByteArray? = null
        var hashLength = 0
        lateinit var password: ByteBuffer
        lateinit var salt: ByteBuffer
        val raw: ByteBuffer = ByteBuffer.allocateDirect(32).also { buffer ->
            for (i in 0 until 32) buffer.put(i, (i + 1).toByte())
        }

        override fun hash(password: ByteBuffer, salt: ByteBuffer, params: KdfParams, hashLength: Int): ByteBuffer {
            calls++
            this.params = params
            this.hashLength = hashLength
            this.password = password
            this.salt = salt
            passwordSeen = bytesOf(password)
            saltSeen = bytesOf(salt)
            onHash(this)
            return raw
        }
    }

    private fun assertZeroed(buffer: ByteBuffer, name: String) {
        assertTrue(bytesOf(buffer).all { it == 0.toByte() }) { "$name buffer was not zeroed" }
    }

    private fun TestScope.kdf(engine: Argon2Engine, allocate: (Int) -> ByteBuffer = ByteBuffer::allocateDirect) =
        Argon2Kdf(TestDispatchers(StandardTestDispatcher(testScheduler)), engine, allocate)

    // Test helper: anything that is not the expected type is rethrown, cancellation included.
    @Suppress("SuspendFunSwallowedCancellation")
    private suspend inline fun <reified T : Throwable> assertFailsWith(crossinline block: suspend () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw e
        }
        throw AssertionError("expected ${T::class.java.simpleName}")
    }

    private val salt = ByteArray(16) { (it + 1).toByte() }
    private val pin = "123456".toCharArray()

    @Test
    fun `success returns the raw hash bytes and zeroes every buffer`() = runTest {
        val engine = FakeEngine()
        val result = kdf(engine).derive(pin, salt, KdfParams.DEFAULT)
        assertTrue(result is VaultResult.Success)
        assertArrayEquals(ByteArray(32) { (it + 1).toByte() }, (result as VaultResult.Success).value)
        assertZeroed(engine.password, "password")
        assertZeroed(engine.salt, "salt")
        assertZeroed(engine.raw, "raw hash")
    }

    @Test
    fun `the PIN reaches the native call as ASCII digit bytes and the salt unchanged`() = runTest {
        val engine = FakeEngine()
        kdf(engine).derive(pin, salt, KdfParams.DEFAULT)
        assertArrayEquals(byteArrayOf(0x31, 0x32, 0x33, 0x34, 0x35, 0x36), engine.passwordSeen)
        assertArrayEquals(salt, engine.saltSeen)
        assertTrue(engine.password.isDirect && engine.salt.isDirect)
        assertEquals(32, engine.hashLength)
    }

    @Test
    fun `the caller's PIN and salt arrays are not modified`() = runTest {
        kdf(FakeEngine()).derive(pin, salt, KdfParams.DEFAULT)
        assertArrayEquals("123456".toCharArray(), pin)
        assertArrayEquals(ByteArray(16) { (it + 1).toByte() }, salt)
    }

    @Test
    fun `the parameters passed to the native call equal the policy's`() = runTest {
        val custom = SecurityPolicy(kdf = KdfParams(memoryKiB = 131_072, iterations = 5, parallelism = 2))
        for (policy in listOf(SecurityPolicy.DEFAULT, custom)) {
            val engine = FakeEngine()
            kdf(engine).derive(pin, salt, policy.kdf)
            assertEquals(policy.kdf, engine.params)
        }
        val engine = FakeEngine()
        kdf(engine).derive(pin, salt, SecurityPolicy.DEFAULT.kdf)
        assertEquals(KdfParams(65_536, 3, 1), engine.params)
    }

    @Test
    fun `native code -22 maps to InsufficientMemory and zeroes the buffers`() = runTest {
        assertMemoryFailure(-22)
    }

    @Test
    fun `native code 1003 maps to InsufficientMemory and zeroes the buffers`() = runTest {
        assertMemoryFailure(1003)
    }

    private suspend fun TestScope.assertMemoryFailure(code: Int) {
        val engine = FakeEngine { throw Argon2Exception.fromErrorCode(code) }
        val result = kdf(engine).derive(pin, salt, KdfParams.DEFAULT)
        assertEquals(VaultResult.Failure(VaultError.InsufficientMemory), result)
        assertZeroed(engine.password, "password")
        assertZeroed(engine.salt, "salt")
        assertEquals(KdfParams.DEFAULT, engine.params) // never lowered
        assertEquals(1, engine.calls) // no retry with smaller parameters
    }

    @Test
    fun `the exception message carries the code at its end, as argon2kt builds it`() {
        assertTrue(Argon2Kdf.isMemoryFailure(Argon2Exception.fromErrorCode(-22)))
        assertTrue(Argon2Kdf.isMemoryFailure(Argon2Exception.fromErrorCode(1003)))
        assertFalse(Argon2Kdf.isMemoryFailure(Argon2Exception.fromErrorCode(OTHER_CODE)))
        assertFalse(Argon2Kdf.isMemoryFailure(Argon2Exception("Argon2 call did not set hash byte buffer")))
    }

    @Test
    fun `OutOfMemoryError from allocateDirect maps to InsufficientMemory`() = runTest {
        val engine = FakeEngine()
        val exhausted = kdf(engine) { throw OutOfMemoryError("Cannot reserve direct memory") }
        val result = exhausted.derive(pin, salt, KdfParams.DEFAULT)
        assertEquals(VaultResult.Failure(VaultError.InsufficientMemory), result)
        assertEquals(0, engine.calls)
    }

    @Test
    fun `OutOfMemoryError on the second allocation zeroes the first buffer`() = runTest {
        val allocated = mutableListOf<ByteBuffer>()
        val result = kdf(FakeEngine()) { size ->
            if (allocated.isNotEmpty()) throw OutOfMemoryError("Cannot reserve direct memory")
            ByteBuffer.allocateDirect(size).also { allocated += it }
        }.derive(pin, salt, KdfParams.DEFAULT)
        assertEquals(VaultResult.Failure(VaultError.InsufficientMemory), result)
        assertZeroed(allocated.single(), "password")
    }

    @Test
    fun `another native error propagates and still zeroes the buffers`() = runTest {
        val engine = FakeEngine { throw Argon2Exception.fromErrorCode(OTHER_CODE) }
        assertFailsWith<Argon2Exception> { kdf(engine).derive(pin, salt, KdfParams.DEFAULT) }
        assertZeroed(engine.password, "password")
        assertZeroed(engine.salt, "salt")
    }

    @Test
    fun `cancellation that arrives while the native call runs zeroes the result and rethrows`() = runTest {
        lateinit var job: Job
        // The native call cannot be interrupted: it finishes, then the check after it fires.
        val engine = FakeEngine { job.cancel() }
        var failure: Throwable? = null
        job = launch(start = CoroutineStart.LAZY) {
            failure = assertFailsWith<CancellationException> { kdf(engine).derive(pin, salt, KdfParams.DEFAULT) }
        }
        job.start()
        job.join()
        assertInstanceOf(CancellationException::class.java, failure)
        assertEquals(1, engine.calls)
        assertZeroed(engine.password, "password")
        assertZeroed(engine.salt, "salt")
        assertZeroed(engine.raw, "raw hash")
    }

    @Test
    fun `a derivation cancelled before it starts never calls the native code`() = runTest {
        val engine = FakeEngine()
        val job = launch(start = CoroutineStart.LAZY) { kdf(engine).derive(pin, salt, KdfParams.DEFAULT) }
        job.cancel()
        job.join()
        assertEquals(0, engine.calls)
    }

    @Test
    fun `an empty PIN is a programming error`() = runTest {
        assertFailsWith<IllegalArgumentException> { kdf(FakeEngine()).derive(CharArray(0), salt, KdfParams.DEFAULT) }
    }

    @Test
    fun `a non-ASCII PIN is a programming error whose message holds no PIN character`() = runTest {
        val secret = "12345é".toCharArray()
        val failure = assertFailsWith<IllegalArgumentException> {
            kdf(FakeEngine()).derive(secret, salt, KdfParams.DEFAULT)
        }
        assertFalse(failure.message.orEmpty().contains("1234"))
        assertFalse(failure.message.orEmpty().contains('é'))
    }

    @Test
    fun `an empty salt is a programming error`() = runTest {
        assertFailsWith<IllegalArgumentException> { kdf(FakeEngine()).derive(pin, ByteArray(0), KdfParams.DEFAULT) }
    }
}
