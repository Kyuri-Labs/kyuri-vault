package com.kyuri.vault.internal.crypto

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.policy.KdfParams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Argon2id on the real native library: reference vectors, an independent cross-check and concurrency. */
@RunWith(AndroidJUnit4::class)
class Argon2KdfInstrumentedTest {
    private val dispatchers = VaultDispatchers.Platform

    private fun derive(kdf: Argon2Kdf, pin: ByteArray, salt: ByteArray, params: KdfParams): ByteArray =
        runBlocking {
            val pinChars = CharArray(pin.size) { (pin[it].toInt() and 0x7F).toChar() }
            (kdf.derive(pinChars, salt, params) as VaultResult.Success).value
        }

    // Reference vectors: Argon2 reference implementation, src/test.c of P-H-C/phc-winner-argon2
    // (commit f57e61e19229e23c4445b85494dbf7c07de721cb), section "Argon2id version number: 13".
    // Inputs: version 0x13, password "password", salt "somesalt", t = 2, p = 1, 32-byte output.

    @Test
    fun referenceVectorWith65536KiB() {
        // test.c line 234: hashtest(version, 2, 16, 1, ...): m = 2^16 KiB = 65 536 KiB.
        val tag = hex("09316115d5cf24ed5a15a31a3ba326e5cf32edc24702987c02b6566f61913cf7")
        val params = KdfParams(memoryKiB = 65_536, iterations = 2, parallelism = 1)
        val actual = derive(Argon2Kdf(dispatchers), "password".toByteArray(), "somesalt".toByteArray(), params)
        assertArrayEquals(tag, actual)
    }

    @Test
    fun referenceVectorWith256KiB() {
        // test.c line 242: hashtest(version, 2, 8, 1, ...): m = 2^8 KiB = 256 KiB.
        val tag = hex("9dfeb910e80bad0311fee20f9c0e2b12c17987b4cac90c2ef54d5b3021c68bfe")
        val params = KdfParams(memoryKiB = 256, iterations = 2, parallelism = 1)
        val actual = derive(Argon2Kdf(dispatchers), "password".toByteArray(), "somesalt".toByteArray(), params)
        assertArrayEquals(tag, actual)
    }

    @Test
    fun bouncyCastleCrossCheckWithProjectParameters() {
        // Independent implementation, used as a cross-check only (design D11): 65 536 KiB, 3 iterations,
        // parallelism 1, 16-byte salt, 32-byte output, 8 fixed PIN and salt pairs.
        val cases = listOf(
            "000000" to "00112233445566778899aabbccddeeff",
            "123456" to "0102030405060708090a0b0c0d0e0f10",
            "654321" to "ffeeddccbbaa99887766554433221100",
            "999999" to "a1a2a3a4a5a6a7a8a9aaabacadaeafb0",
            "000001" to "5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a",
            "314159" to "deadbeefdeadbeefdeadbeefdeadbeef",
            "271828" to "0f1e2d3c4b5a69788796a5b4c3d2e1f0",
            "112233" to "1111111111111111aaaaaaaaaaaaaaaa",
        )
        val kdf = Argon2Kdf(dispatchers)
        for ((pin, saltHex) in cases) {
            val salt = hex(saltHex)
            val ours = derive(kdf, pin.toByteArray(), salt, KdfParams.DEFAULT)
            val parameters = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withIterations(3)
                .withMemoryAsKB(65_536)
                .withParallelism(1)
                .withSalt(salt)
                .build()
            val theirs = ByteArray(32)
            Argon2BytesGenerator().apply { init(parameters) }.generateBytes(pin.toByteArray(), theirs)
            assertArrayEquals("PIN case $pin", theirs, ours)
        }
    }

    /** Wraps the real engine and records what happens around the native call. */
    private class RecordingEngine(private val gateFirstCall: CountDownLatch? = null) : Argon2Engine {
        private val real = Argon2KtEngine()
        val inFlight = AtomicInteger()
        val maxInFlight = AtomicInteger()
        val started = AtomicInteger()
        val events = CopyOnWriteArrayList<String>()
        val passwordBuffers = CopyOnWriteArrayList<ByteBuffer>()
        val saltBuffers = CopyOnWriteArrayList<ByteBuffer>()
        val rawBuffers = CopyOnWriteArrayList<ByteBuffer>()
        val firstCallRunning = CountDownLatch(1)
        val secondCallStarted = CountDownLatch(1)

        override fun hash(password: ByteBuffer, salt: ByteBuffer, params: KdfParams, hashLength: Int): ByteBuffer {
            val index = started.getAndIncrement()
            passwordBuffers += password
            saltBuffers += salt
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet()) { a, b -> maxOf(a, b) }
            events += "start-$index"
            if (index == 0) firstCallRunning.countDown() else secondCallStarted.countDown()
            try {
                if (index == 0) gateFirstCall?.await(60, TimeUnit.SECONDS)
                return real.hash(password, salt, params, hashLength).also { rawBuffers += it }
            } finally {
                events += "end-$index"
                inFlight.decrementAndGet()
            }
        }
    }

    private val salt = ByteArray(16) { (it + 1).toByte() }
    private val fastParams = KdfParams(memoryKiB = 8_192, iterations = 1, parallelism = 1)

    @Test
    fun twoConcurrentDerivationsNeverOverlap() {
        val gate = CountDownLatch(1)
        val engine = RecordingEngine(gate)
        val kdf = Argon2Kdf(dispatchers, engine)
        runBlocking {
            val first = async(dispatchers.default) { kdf.derive("111111".toCharArray(), salt, fastParams) }
            assertTrue(engine.firstCallRunning.await(60, TimeUnit.SECONDS))
            val secondAboutToCall = CountDownLatch(1)
            val second = async(dispatchers.default) {
                secondAboutToCall.countDown()
                kdf.derive("222222".toCharArray(), salt, fastParams)
            }
            assertTrue(secondAboutToCall.await(60, TimeUnit.SECONDS))
            // The first derivation is held inside the native call. If nothing serialised the two, the second
            // would reach the native call now; give it a moment and check that it did not.
            assertFalse(engine.secondCallStarted.await(1, TimeUnit.SECONDS))
            gate.countDown()
            assertTrue(first.await() is VaultResult.Success)
            assertTrue(second.await() is VaultResult.Success)
        }
        assertEquals(1, engine.maxInFlight.get())
        assertEquals(listOf("start-0", "end-0", "start-1", "end-1"), engine.events.toList())
    }

    @Test
    fun cancellationWhileWaitingForTheSemaphoreLeavesNothingBehind() {
        val gate = CountDownLatch(1)
        val engine = RecordingEngine(gate)
        val kdf = Argon2Kdf(dispatchers, engine)
        runBlocking {
            val first = async(dispatchers.default) { kdf.derive("111111".toCharArray(), salt, fastParams) }
            assertTrue(engine.firstCallRunning.await(60, TimeUnit.SECONDS))
            val waiting = launch(dispatchers.default, CoroutineStart.UNDISPATCHED) {
                kdf.derive("222222".toCharArray(), salt, fastParams)
            }
            delay(200) // lets the second caller reach the semaphore; the assertions hold wherever it was cancelled
            waiting.cancel()
            waiting.join()
            assertTrue(waiting.isCancelled)
            gate.countDown()
            assertTrue(first.await() is VaultResult.Success)
        }
        assertEquals("the cancelled caller must never start the native call", 1, engine.started.get())
    }

    @Test
    fun cancellationWhileTheNativeCallRunsPropagatesAndZeroesTheBuffers() {
        val engine = RecordingEngine()
        val kdf = Argon2Kdf(dispatchers, engine)
        var failure: Throwable? = null
        runBlocking {
            val running = launch(dispatchers.default) { kdf.derive("123456".toCharArray(), salt, KdfParams.DEFAULT) }
            // The completion cause of the cancelled job is the exception the derivation threw.
            running.invokeOnCompletion { cause -> failure = cause }
            assertTrue(engine.firstCallRunning.await(60, TimeUnit.SECONDS))
            running.cancel()
            running.join()
        }
        assertTrue(failure is CancellationException)
        assertEquals(1, engine.started.get())
        assertTrue(engine.passwordBuffers.all(::isZeroed))
        assertTrue(engine.saltBuffers.all(::isZeroed))
        assertEquals(1, engine.rawBuffers.size)
        assertTrue(engine.rawBuffers.all(::isZeroed))
    }

    @Test
    fun theBuffersOfASuccessfulDerivationAreZeroedToo() {
        val engine = RecordingEngine()
        derive(Argon2Kdf(dispatchers, engine), "123456".toByteArray(), salt, fastParams)
        assertTrue(engine.passwordBuffers.all(::isZeroed))
        assertTrue(engine.saltBuffers.all(::isZeroed))
        assertTrue(engine.rawBuffers.all(::isZeroed))
    }
}
