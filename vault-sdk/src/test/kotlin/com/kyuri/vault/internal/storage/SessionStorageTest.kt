package com.kyuri.vault.internal.storage

import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import com.kyuri.vault.internal.ActiveSession
import com.kyuri.vault.internal.DefaultEntryRepository
import com.kyuri.vault.internal.FakeArgon2Engine
import com.kyuri.vault.internal.FakeDeviceSecret
import com.kyuri.vault.internal.SchedulerClock
import com.kyuri.vault.internal.SessionHost
import com.kyuri.vault.internal.TestDispatchers
import com.kyuri.vault.internal.crypto.Argon2Kdf
import com.kyuri.vault.internal.crypto.KeyHierarchy
import com.kyuri.vault.internal.crypto.FieldCipher
import com.kyuri.vault.internal.keys.VaultKeyHolder
import com.kyuri.vault.internal.keys.AttemptsMac
import com.kyuri.vault.internal.keys.KeysRecordHolder
import com.kyuri.vault.internal.FakeKeysStorage
import com.kyuri.vault.internal.FakeMacKey
import com.kyuri.vault.internal.VaultEraser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The lifecycle of the session database (change `entries-core`, design D2): lazy open, leases, close after the lock,
 * the 2 s deadline, key zeroing and the lock/operation races of review H15. The SQLCipher open itself is a fake here
 * (the native library does not run on the JVM); `CloseWithBusyConnectionInstrumentedTest` and
 * `SessionStorageInstrumentedTest` cover the real library.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionStorageTest {
    @TempDir
    lateinit var dir: File

    private val locked = VaultResult.Failure(VaultError.Locked)

    private class FakeHandle(private val events: MutableList<String>) : DatabaseHandle {
        var closed = false
        var closeFailure: Exception? = null

        override val database: VaultDatabase get() = error("no Room database in a JVM test")

        override fun close() {
            events += "db.close"
            closed = true
            closeFailure?.let { throw it }
        }
    }

    private class FakeOpener(private val events: MutableList<String>) : DatabaseOpener {
        var opens = 0
        var openDelayMs = 0L
        var failure: VaultResult.Failure? = null
        val rawKeys = mutableListOf<ByteArray>()
        val rawKeyCopies = mutableListOf<ByteArray>()
        val handles = mutableListOf<FakeHandle>()

        override suspend fun open(rawKey: ByteArray): VaultResult<DatabaseHandle> {
            opens++
            events += "db.open"
            rawKeys += rawKey
            rawKeyCopies += rawKey.copyOf()
            if (openDelayMs > 0) delay(openDelayMs)
            failure?.let { return it }
            return VaultResult.Success(FakeHandle(events).also { handles += it })
        }
    }

    private inner class Fixture(scope: TestScope) {
        val events = mutableListOf<String>()
        val dispatchers = TestDispatchers(StandardTestDispatcher(scope.testScheduler))
        val clock = SchedulerClock(scope.testScheduler)
        val opener = FakeOpener(events)
        val hierarchy = KeyHierarchy(Argon2Kdf(dispatchers, FakeArgon2Engine()), FakeDeviceSecret())
        val vaultKey = ByteArray(32) { (it + 1).toByte() }
        val storages = mutableListOf<SessionStorage>()
        val host =
            SessionHost(scope.backgroundScope) { job, keyHolder ->
                SessionStorage(
                    sessionJob = job,
                    keyHolder = keyHolder,
                    hierarchy = { hierarchy },
                    opener = opener,
                    scope = scope.backgroundScope,
                    dispatchers = dispatchers,
                    clock = clock,
                ).also { storages += it }
            }

        fun startSession(): ActiveSession = host.start(vaultKey.copyOf())

        fun repository() = DefaultEntryRepository(host, MutableStateFlow(VaultState.Unlocked), dispatchers, clock)

        fun expectedRawKey(): ByteArray = RawDatabaseKey.from(hierarchy.deriveDbKey(vaultKey))

        fun expectedFieldCipher(): FieldCipher = FieldCipher(VaultKeyHolder(hierarchy.deriveFieldKey(vaultKey)))
    }

    private fun TestScope.fixture() = Fixture(this)

    private fun assertZeroed(array: ByteArray) = assertTrue(array.all { it == 0.toByte() }, "the array is zeroed")

    // --- Locked ---

    @Test
    fun `an operation while no session runs returns Locked and opens nothing`() =
        runTest {
            val fx = fixture()
            val repository = fx.repository()
            var ran = false

            val result = repository.withStorage { ran = true; VaultResult.Success(1) }

            assertEquals(locked, result)
            assertFalse(ran)
            assertEquals(0, fx.opener.opens)
        }

    @Test
    fun `an operation after the session ended returns Locked and does not open the database`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            fx.host.end()
            runCurrent()
            var ran = false

            val result = session.storage.withStorage { ran = true; VaultResult.Success(1) }

            assertEquals(locked, result)
            assertFalse(ran)
            assertEquals(0, fx.opener.opens)
        }

    @Test
    fun `the repository entry point runs the block on the running session`() =
        runTest {
            val fx = fixture()
            fx.startSession()
            val repository = fx.repository()

            val result =
                repository.withStorage { VaultResult.Success(it.fields.encrypt("id", "col", byteArrayOf(1)).size) }

            assertEquals(VaultResult.Success(1 + 12 + 1 + 16), result)
        }

    // --- Open ---

    @Test
    fun `the first operation opens the database lazily with the raw key and later ones reuse it`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            runCurrent()
            assertEquals(0, fx.opener.opens, "unlock itself opens nothing")

            val first = session.storage.withStorage { VaultResult.Success(it) }
            val second = session.storage.withStorage { VaultResult.Success(it) }

            assertEquals(1, fx.opener.opens)
            assertSame((first as VaultResult.Success).value, (second as VaultResult.Success).value)
            assertArrayEquals(fx.expectedRawKey(), fx.opener.rawKeys.single(), "the HKDF db key, hex encoded")
            assertEquals(67, fx.opener.rawKeys.single().size)
        }

    @Test
    fun `the field cipher uses the field key derived from the Vault Key`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()

            val sealed =
                session.storage.withStorage { VaultResult.Success(it.fields.encrypt("id", "col", byteArrayOf(7))) }
            val blob = (sealed as VaultResult.Success).value

            val plain = fx.expectedFieldCipher().decrypt("id", "col", blob)
            assertEquals(1, (plain as VaultResult.Success).value.size)
            assertEquals(7.toByte(), plain.value[0])
        }

    @Test
    fun `concurrent first operations open once`() =
        runTest {
            val fx = fixture()
            fx.opener.openDelayMs = 100
            val session = fx.startSession()

            val a = async { session.storage.withStorage { VaultResult.Success(1) } }
            val b = async { session.storage.withStorage { VaultResult.Success(2) } }
            advanceUntilIdle()

            assertEquals(VaultResult.Success(1), a.await())
            assertEquals(VaultResult.Success(2), b.await())
            assertEquals(1, fx.opener.opens)
        }

    @Test
    fun `a failed open returns the typed error zeroes the raw key and is retried by the next operation`() =
        runTest {
            val fx = fixture()
            fx.opener.failure = VaultResult.Failure(VaultError.Storage(StorageProblem.DISK_FULL))
            val session = fx.startSession()

            val failed = session.storage.withStorage { VaultResult.Success(1) }

            assertEquals(VaultResult.Failure(VaultError.Storage(StorageProblem.DISK_FULL)), failed)
            assertZeroed(fx.opener.rawKeys.single())

            fx.opener.failure = null
            assertEquals(VaultResult.Success(1), session.storage.withStorage { VaultResult.Success(1) })
            assertEquals(2, fx.opener.opens)
            assertNotNull(fx.opener.rawKeys[1].firstOrNull { it != 0.toByte() }, "the retry key is live")
        }

    // --- Lock with no running operation ---

    @Test
    fun `a lock with no running operation closes the database and zeroes the raw key`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            session.storage.withStorage { VaultResult.Success(Unit) }
            val handle = fx.opener.handles.single()
            val raw = fx.opener.rawKeys.single()
            assertFalse(handle.closed)

            fx.host.end()
            runCurrent()

            assertTrue(handle.closed)
            assertZeroed(raw)
            assertTrue(session.storage.isClosed)
            fx.host.awaitStorageClosed()
        }

    @Test
    fun `the field key is released when the database closes`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            val cipher = (session.storage.withStorage { VaultResult.Success(it.fields) } as VaultResult.Success).value

            fx.host.end()
            runCurrent()

            assertThrows(IllegalStateException::class.java) { cipher.encrypt("id", "col", byteArrayOf(1)) }
        }

    @Test
    fun `a lock before any operation closes nothing and completes the wait`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()

            fx.host.end()
            runCurrent()

            assertEquals(0, fx.opener.opens)
            assertTrue(session.storage.isClosed)
        }

    @Test
    fun `the state moves before the close starts and a new operation during the close returns Locked`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            session.storage.withStorage { VaultResult.Success(Unit) }

            fx.host.lock { fx.events += "state.locked" }
            val during = session.storage.withStorage { fx.events += "ran"; VaultResult.Success(1) }
            runCurrent()

            assertEquals(locked, during)
            assertEquals(listOf("db.open", "state.locked", "db.close"), fx.events)
        }

    @Test
    fun `a close failure still zeroes the key and completes the wait`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            session.storage.withStorage { VaultResult.Success(Unit) }
            fx.opener.handles.single().closeFailure = IllegalStateException("boom")

            fx.host.end()
            runCurrent()

            assertZeroed(fx.opener.rawKeys.single())
            assertTrue(session.storage.isClosed)
        }

    // --- Lock during an operation ---

    @Test
    fun `a lock during a leased operation closes when the lease returns and the operation returns Locked`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            val proceed = CompletableDeferred<Unit>()
            var committed = false
            val result =
                async {
                    session.storage.withStorage {
                        withContext(NonCancellable) { proceed.await() }
                        committed = true // the commit finished before the lock was noticed
                        VaultResult.Success(42)
                    }
                }
            runCurrent()
            val handle = fx.opener.handles.single()

            fx.host.lock { }
            advanceTimeBy(1.seconds)
            runCurrent()
            assertFalse(handle.closed, "the lease is still held")

            // The session job is cancelled, but this operation does not look at it.
            withContext(NonCancellable) { proceed.complete(Unit) }
            advanceUntilIdle()

            assertEquals(locked, result.await())
            assertTrue(committed)
            assertTrue(handle.closed)
            assertZeroed(fx.opener.rawKeys.single())
        }

    @Test
    fun `the close happens when the lease returns and not at the deadline`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            val proceed = CompletableDeferred<Unit>()
            val result =
                async {
                    session.storage.withStorage {
                        withContext(NonCancellable) { proceed.await() }
                        VaultResult.Success(1)
                    }
                }
            runCurrent()
            val handle = fx.opener.handles.single()
            fx.host.end()
            advanceTimeBy(500.milliseconds)
            runCurrent()
            assertFalse(handle.closed)

            proceed.complete(Unit)
            runCurrent()

            assertTrue(handle.closed)
            assertEquals(500L, testScheduler.currentTime, "closed 500 ms after the lock, well before the deadline")
            assertEquals(locked, result.await())
        }

    @Test
    fun `a hung operation that ignores cancellation is closed at the deadline and returns Locked when it unblocks`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            val result =
                async {
                    session.storage.withStorage {
                        withContext(NonCancellable) { delay(1.hours) }
                        VaultResult.Success(1)
                    }
                }
            runCurrent()
            val handle = fx.opener.handles.single()
            val raw = fx.opener.rawKeys.single()
            val lockedAt = testScheduler.currentTime
            fx.host.end()

            advanceTimeBy(SessionStorage.CLOSE_DEADLINE - 1.milliseconds)
            runCurrent()
            assertFalse(handle.closed, "before the deadline")
            assertFalse(raw.all { it == 0.toByte() })

            advanceTimeBy(1.milliseconds)
            runCurrent()
            assertEquals(2_000L, testScheduler.currentTime - lockedAt)
            assertTrue(handle.closed, "at the deadline")
            assertZeroed(raw)
            assertTrue(session.storage.isClosed)
            assertFalse(result.isCompleted, "the operation is still hung")

            advanceUntilIdle()
            assertEquals(locked, result.await())
        }

    @Test
    fun `a database that finishes opening after the deadline is closed and its keys are zeroed`() =
        runTest {
            val fx = fixture()
            fx.opener.openDelayMs = 10_000
            val session = fx.startSession()
            val result = async { session.storage.withStorage { VaultResult.Success(1) } }
            runCurrent()
            fx.host.end()

            advanceTimeBy(SessionStorage.CLOSE_DEADLINE)
            runCurrent()
            assertTrue(session.storage.isClosed)
            assertTrue(fx.opener.handles.isEmpty(), "still opening")

            advanceUntilIdle()

            assertEquals(locked, result.await())
            assertTrue(fx.opener.handles.single().closed)
            assertZeroed(fx.opener.rawKeys.single())
        }

    // --- Cancellation ---

    @Test
    fun `the cancellation of the caller is rethrown`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            var returned = false
            val caller =
                launch {
                    session.storage.withStorage<Unit> { awaitCancellation() }
                    returned = true // a Locked result would end up here: the cancellation must not become a result
                }
            runCurrent()

            caller.cancel()
            advanceUntilIdle()

            assertFalse(returned)
            assertTrue(caller.isCancelled)
            // The session itself is untouched and still serves operations.
            assertEquals(VaultResult.Success(2), session.storage.withStorage { VaultResult.Success(2) })
        }

    @Test
    fun `a cancelled caller does not leave a lease behind`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            val caller = launch { session.storage.withStorage<Unit> { awaitCancellation() } }
            runCurrent()
            caller.cancel()
            runCurrent()

            fx.host.end()
            runCurrent()

            assertEquals(0L, testScheduler.currentTime, "closed at once: the lease came back when the caller left")
            assertTrue(session.storage.isClosed)
        }

    @Test
    fun `the session cancelling a running operation returns Locked to a caller that is still active`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            val result = async { session.storage.withStorage<Unit> { awaitCancellation() } }
            runCurrent()

            fx.host.end()
            advanceUntilIdle()

            assertEquals(locked, result.await())
        }

    @Test
    @Suppress("SuspendFunSwallowedCancellation") // the test inspects the cancellation that reaches the caller
    fun `a timeout inside the block is not mistaken for the lock`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()

            val thrown = runCatching {
                session.storage.withStorage<Unit> { withTimeout(1.milliseconds) { awaitCancellation() } }
            }.exceptionOrNull()

            assertTrue(thrown is CancellationException, "the cancellation is not turned into a result: $thrown")
        }

    // --- Failures of the block ---

    @Test
    fun `an exception in the block is a storage failure and leaves the session working`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()

            val failed = session.storage.withStorage<Unit> { throw IllegalArgumentException("secret detail") }

            assertEquals(VaultResult.Failure(VaultError.Storage(StorageProblem.IO)), failed)
            assertEquals(VaultResult.Success(1), session.storage.withStorage { VaultResult.Success(1) })
            assertTrue(session.job.isActive)
        }

    @Test
    fun `an exception after the lock is the lock`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            val proceed = CompletableDeferred<Unit>()
            val result =
                async {
                    session.storage.withStorage<Unit> {
                        withContext(NonCancellable) { proceed.await() }
                        error("the database is closed")
                    }
                }
            runCurrent()
            fx.host.end()
            runCurrent()

            proceed.complete(Unit)
            advanceUntilIdle()

            assertEquals(locked, result.await())
        }

    @Test
    @Suppress("SuspendFunSwallowedCancellation") // runCatching only inspects the Error that reaches the caller
    fun `an Error in the block reaches the caller without cancelling the session`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()

            val thrown = runCatching { session.storage.withStorage<Unit> { throw OutOfMemoryError("test") } }
                .exceptionOrNull()

            assertTrue(thrown is OutOfMemoryError)
            assertTrue(session.job.isActive, "the session survives")
            assertEquals(VaultResult.Success(1), session.storage.withStorage { VaultResult.Success(1) })
        }

    // --- Wipe waits for the close ---

    @Test
    fun `wipe right after a lock waits for the close before it deletes the database files`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            val result =
                async {
                    session.storage.withStorage {
                        withContext(NonCancellable) { delay(1.hours) }
                        VaultResult.Success(1)
                    }
                }
            runCurrent()
            val handle = fx.opener.handles.single()
            val databaseFile = File(dir, "vault.db").also { it.writeText("db") }
            val wal = File(dir, "vault.db-wal").also { it.writeText("wal") }
            val eraser = eraser(fx, databaseFile)
            fx.host.lock { }

            val erase = async { eraser.erase() }
            advanceTimeBy(SessionStorage.CLOSE_DEADLINE - 1.milliseconds)
            runCurrent()
            assertTrue(databaseFile.exists() && wal.exists(), "the open database is not deleted")
            assertFalse(erase.isCompleted)

            advanceTimeBy(1.milliseconds)
            runCurrent()

            assertTrue(erase.isCompleted)
            assertTrue(handle.closed)
            assertFalse(databaseFile.exists() || wal.exists())
            assertTrue(fx.events.indexOf("db.close") >= 0)
            advanceUntilIdle()
            assertEquals(locked, result.await())
        }

    @Test
    fun `wipe with no session database does not wait`() =
        runTest {
            val fx = fixture()
            val eraser = eraser(fx, File(dir, "vault.db"))

            val erased = eraser.erase()

            assertEquals(VaultResult.Success(Unit), erased)
            assertEquals(0L, testScheduler.currentTime)
        }

    private fun eraser(fx: Fixture, databaseFile: File): VaultEraser {
        val events = mutableListOf<String>()
        val keys = FakeKeysStorage(events)
        val attempts = FakeMacKey(events, "attempts")
        return VaultEraser(
            keys,
            VaultFiles(databaseFile, fx.dispatchers),
            FakeMacKey(events, "pin"),
            attempts,
            KeysRecordHolder(keys, AttemptsMac(attempts)),
            awaitStorageClosed = fx.host::awaitStorageClosed,
        )
    }

    @Test
    fun `ending the session zeroes the Vault Key and clears the running session`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            session.storage.withStorage { VaultResult.Success(Unit) }

            fx.host.end()
            runCurrent()

            assertThrows(IllegalStateException::class.java) { session.keyHolder.use { } }
            assertNull(fx.host.current)
        }

    @Test
    fun `toString shows no key material`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            val open = (session.storage.withStorage { VaultResult.Success(it) } as VaultResult.Success).value

            assertEquals("SessionStorage(***)", session.storage.toString())
            assertEquals("OpenStorage(***)", open.toString())
            assertTrue(job(session).isActive)
        }

    private fun job(session: ActiveSession): Job = session.job

    // --- Observed flows (design D6) ---

    @Test
    fun `an observed flow holds a lease, and the lock ends it without an error and lets the close go on`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            val gate = MutableSharedFlow<Int>()
            val received = mutableListOf<VaultResult<Int>>()
            val collector = launch { session.storage.observe { gate }.collect { received += it } }
            runCurrent()

            gate.emit(1)
            gate.emit(2)
            runCurrent()
            assertEquals(listOf<VaultResult<Int>>(VaultResult.Success(1), VaultResult.Success(2)), received)
            assertFalse(fx.opener.handles.single().closed, "the open database is leased while observed")

            fx.host.end()
            runCurrent()

            assertTrue(collector.isCompleted && !collector.isCancelled, "the flow ends normally")
            assertEquals(2, received.size, "no error is raised")
            assertTrue(fx.opener.handles.single().closed, "the lease was returned, so it closes at once")
            assertTrue(testScheduler.currentTime < SessionStorage.CLOSE_DEADLINE.inWholeMilliseconds)
            assertZeroed(fx.opener.rawKeys.single())
        }

    @Test
    fun `a collector that stops returns the lease`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            val gate = MutableSharedFlow<Int>()
            val collector = launch { session.storage.observe { gate }.collect { } }
            runCurrent()

            collector.cancel()
            runCurrent()
            fx.host.end()
            runCurrent()

            assertTrue(fx.opener.handles.single().closed, "closed without waiting for the deadline")
            assertTrue(testScheduler.currentTime < SessionStorage.CLOSE_DEADLINE.inWholeMilliseconds)
        }

    @Test
    fun `an observed flow after the session ended emits Locked and does not open the database`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            fx.host.end()
            runCurrent()

            val items = session.storage.observe { flowOf(1) }.toList()

            assertEquals(listOf<VaultResult<Int>>(locked), items)
            assertEquals(0, fx.opener.opens)
        }

    @Test
    fun `an observed flow whose open fails emits the typed error once and ends`() =
        runTest {
            val fx = fixture()
            fx.opener.failure = VaultResult.Failure(VaultError.Storage(StorageProblem.DISK_FULL))
            val session = fx.startSession()

            val items = session.storage.observe { flowOf(1) }.toList()

            assertEquals(
                listOf<VaultResult<Int>>(VaultResult.Failure(VaultError.Storage(StorageProblem.DISK_FULL))),
                items,
            )
            assertZeroed(fx.opener.rawKeys.single())
        }

    @Test
    fun `a failure while collecting is a storage error without the message, and the session keeps working`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()

            val items = session.storage.observe<Int> { flow { error("private detail") } }.toList()

            assertEquals(
                listOf<VaultResult<Int>>(VaultResult.Failure(VaultError.Storage(StorageProblem.IO))),
                items,
            )
            assertEquals(VaultResult.Success(1), session.storage.withStorage { VaultResult.Success(1) })
        }

    @Test
    fun `a failure after the lock is the lock and emits nothing`() =
        runTest {
            val fx = fixture()
            val session = fx.startSession()
            val gate = MutableSharedFlow<Int>()
            val received = mutableListOf<VaultResult<Int>>()
            val collector =
                launch {
                    session.storage
                        .observe { gate.map { value -> check(value < 0) { "closed database" }; value } }
                        .collect { received += it }
                }
            runCurrent()

            fx.host.end()
            runCurrent()

            assertTrue(collector.isCompleted)
            assertEquals(emptyList<VaultResult<Int>>(), received)
        }

    @Test
    fun `the cipher seam builds the field cipher of the session`() =
        runTest {
            val fx = fixture()
            val built = mutableListOf<VaultKeyHolder>()
            val storage =
                fx.host.start(fx.vaultKey.copyOf()).let {
                    SessionStorage(
                        sessionJob = it.job,
                        keyHolder = it.keyHolder,
                        hierarchy = { fx.hierarchy },
                        opener = fx.opener,
                        scope = backgroundScope,
                        dispatchers = fx.dispatchers,
                        clock = fx.clock,
                        cipherOf = { holder -> built += holder; FieldCipher(holder) },
                    )
                }

            storage.withStorage { VaultResult.Success(Unit) }

            assertEquals(1, built.size)
            storage.end()
            runCurrent()
        }
}
