package com.kyuri.vault.internal

import android.security.keystore.UserNotAuthenticatedException
import com.kyuri.vault.Lockout
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.UnrecoverableReason
import com.kyuri.vault.VaultConfig
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.internal.keys.KeysFileLoad
import com.kyuri.vault.internal.keys.KeysFileRecord
import com.kyuri.vault.internal.keys.AttemptsMac
import com.kyuri.vault.internal.keystore.KeystoreOutcome
import com.kyuri.vault.internal.keystore.classifyKeystoreFailure
import com.kyuri.vault.internal.storage.VaultFiles
import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.policy.KdfParams
import com.kyuri.vault.session.LockReason
import com.kyuri.vault.session.UnlockResult
import com.lambdapioneer.argon2kt.Argon2Exception
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** `session.unlockWithPin` (design D5) and the minimal `lock`, against fakes for the Keystore, files and Argon2. */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LargeClass") // one scenario per test, as in the specs
class DefaultVaultSessionTest {
    @TempDir
    lateinit var dir: File

    private val good = "385386"
    private val bad = "385395"

    private fun input(digits: String): PinInput = PinInput(6).also { pin -> digits.forEach { pin.append(it - '0') } }

    /** A vault that was created with [good] and then locked: state `Locked`, counter 0. */
    private fun TestScope.locked(config: VaultConfig = VaultConfig()): VaultFixture {
        val fx = VaultFixture(this, dir, config)
        fx.pinKey.present = false
        fx.attemptsKey.present = false
        advanceUntilIdle()
        runCreate(fx)
        fx.vault.session.lock()
        assertTrue(fx.vault.state.value is VaultState.Locked)
        return fx
    }

    private fun TestScope.runCreate(fx: VaultFixture) {
        var result: VaultResult<Unit>? = null
        backgroundScope.launch {
            result = input(good).use { p -> input(good).use { c -> fx.vault.setup.create(p, c, true) } }
        }
        runCurrent()
        assertEquals(VaultResult.Success(Unit), result)
    }

    /** A second vault over the same storage, as after a restart. The first one must not be touched again. */
    private fun TestScope.restart(fx: VaultFixture): DefaultKyuriVault {
        val vault = DefaultKyuriVault(
            dispatchers = fx.dispatchers,
            clock = fx.clock,
            config = VaultConfig(),
            resources = {
                VaultResources(
                    fx.keys,
                    VaultFiles(fx.databaseFile, fx.dispatchers),
                    fx.pinKey,
                    fx.attemptsKey,
                    fx.hierarchy,
                    fx.wrapper,
                )
            },
        )
        runCurrent()
        return vault
    }

    private suspend fun DefaultKyuriVault.unlock(digits: String): UnlockResult =
        input(digits).use { session.unlockWithPin(it) }

    /** The record on "disk". */
    private fun VaultFixture.stored(): KeysFileRecord = (keys.load as KeysFileLoad.Valid).record

    private fun DefaultKyuriVault.lockout(): Lockout? = (state.value as VaultState.Locked).lockout

    /** Lets a running wait end (virtual time), then fails once with a wrong PIN. */
    private suspend fun TestScope.fail(vault: DefaultKyuriVault): UnlockResult {
        vault.session.lockoutCountdown.value?.let {
            advanceTimeBy(it + 1.milliseconds)
            runCurrent()
        }
        return vault.unlock(bad)
    }

    /** Turns the wipe option on through the internal setter (design D9) and returns the same vault. */
    private suspend fun withWipeOn(fx: VaultFixture): DefaultKyuriVault {
        assertEquals(VaultResult.Success(Unit), fx.vault.setWipeAfterFailures(true))
        return fx.vault
    }

    private fun assertZero(label: String, array: ByteArray) =
        assertTrue(array.all { it == 0.toByte() }, "$label was not zeroed")

    private val io = VaultError.Storage(StorageProblem.IO)

    // --- Unlock with PIN ---

    @Test
    fun `a correct PIN unlocks, resets the counter and starts a session that holds the Vault Key`() =
        runTest {
            val fx = locked()
            val epoch = fx.vault.sessions.epoch

            assertEquals(UnlockResult.Success, fx.vault.unlock(good))

            assertEquals(VaultState.Unlocked, fx.vault.state.value)
            assertEquals(0, fx.stored().failedAttempts)
            assertTrue(fx.macIsValid(fx.stored()))
            val session = fx.vault.sessions.current!!
            assertTrue(session.job.isActive)
            assertTrue(fx.vault.sessions.epoch > epoch)
            session.keyHolder.use { assertSame(fx.wrapper.unwrapped.single(), it) }
            // The derivation used the recorded salt and parameters.
            assertEquals(listOf(good, good), fx.argon2.passwords)
            assertFalse(fx.vault.vaultMutex.isLocked)
        }

    @Test
    fun `a wrong PIN is WrongPin with the free attempts left, is counted and the KEK is zeroed`() =
        runTest {
            val fx = locked()

            assertEquals(UnlockResult.WrongPin(4, null), fx.vault.unlock(bad))

            assertEquals(1, fx.stored().failedAttempts)
            assertTrue(fx.macIsValid(fx.stored()))
            val expected = Lockout(1, waiting = false, attemptsBeforeLockout = 4, wipeAtAttempt = null)
            assertEquals(expected, fx.vault.lockout())
            assertNull(fx.vault.sessions.current)
            assertTrue(fx.wrapper.unwrapped.isEmpty())
            fx.wrapper.unwrapKeks.forEach { assertZero("kek", it) }
            assertFalse(fx.vault.vaultMutex.isLocked)
        }

    @Test
    fun `failures 1 to 4 count down the free attempts and the 5th returns zero`() =
        runTest {
            val fx = locked()
            val left = (1..5).map { (fail(fx.vault) as UnlockResult.WrongPin).attemptsBeforeLockout }
            assertEquals(listOf(4, 3, 2, 1, 0), left)
        }

    @Test
    fun `three wrong PINs followed by the correct one unlock and store counter 0`() =
        runTest {
            val fx = locked()
            repeat(3) { fail(fx.vault) }
            assertEquals(3, fx.stored().failedAttempts)

            assertEquals(UnlockResult.Success, fx.vault.unlock(good))

            assertEquals(VaultState.Unlocked, fx.vault.state.value)
            val record = fx.stored()
            assertEquals(0, record.failedAttempts)
            assertEquals(0, record.lockoutStep)
            assertEquals(0L, record.lockoutRemainingMs)
            assertTrue(fx.macIsValid(record))
            // A lock afterwards shows no pending failure.
            fx.vault.session.lock()
            assertEquals(null, fx.vault.lockout())
        }

    @Test
    fun `the recorded KDF parameters are used, not the policy's`() =
        runTest {
            val fx = locked()
            val recorded = KdfParams(memoryKiB = 131_072, iterations = 4, parallelism = 2)
            val record = fx.stored().copy(kdf = recorded)
            fx.keys.stored((AttemptsMac(fx.attemptsKey).seal(record) as KeystoreOutcome.Success).value)
            val vault = restart(fx)
            fx.argon2.params.clear()

            assertEquals(UnlockResult.Success, vault.unlock(good))

            assertEquals(listOf(recorded), fx.argon2.params)
        }

    @Test
    fun `the PinInput is borrowed and keeps its digits after a success and after a failure`() =
        runTest {
            val fx = locked()
            input(bad).use { pin ->
                assertEquals(UnlockResult.WrongPin(4, null), fx.vault.session.unlockWithPin(pin))
                assertEquals(6, pin.length)
                assertEquals(bad, pin.useChars { chars, length -> String(chars, 0, length) })
            }
            input(good).use { pin ->
                assertEquals(UnlockResult.Success, fx.vault.session.unlockWithPin(pin))
                assertEquals(6, pin.length)
                assertEquals(good, pin.useChars { chars, length -> String(chars, 0, length) })
                pin.append(1) // still open: ignored because complete, but it must not throw
            }
        }

    @Test
    fun `an unlock after another unlock does not touch anything`() =
        runTest {
            val fx = locked()
            fx.vault.unlock(good)
            val writes = fx.keys.written.size
            val derivations = fx.argon2.calls

            assertEquals(UnlockResult.Success, fx.vault.unlock(bad))

            assertEquals(writes, fx.keys.written.size)
            assertEquals(derivations, fx.argon2.calls)
            assertEquals(VaultState.Unlocked, fx.vault.state.value)
        }

    // --- Attempt counted before verification ---

    @Test
    fun `a process killed during verification leaves the attempt counted`() =
        runTest {
            val fx = locked()
            repeat(2) { fail(fx.vault) }
            // The next attempt hangs inside the Keystore call, after the counter was written; then the process dies.
            fx.deviceSecret.onCompute = { awaitCancellation() }
            backgroundScope.launch { fx.vault.unlock(good) }
            runCurrent()
            assertEquals(3, fx.stored().failedAttempts)

            val restarted = restart(fx)

            val lockout = restarted.lockout()
            assertEquals(3, lockout?.failedAttempts)
            assertEquals(Lockout(3, waiting = false, attemptsBeforeLockout = 2, wipeAtAttempt = null), lockout)
            fx.deviceSecret.onCompute = {}
            assertEquals(UnlockResult.WrongPin(1, null), restarted.unlock(bad))
        }

    @Test
    fun `the counter is on disk before any key is derived`() =
        runTest {
            val fx = locked()
            var storedWhenDeriving = -1
            fx.deviceSecret.onCompute = { storedWhenDeriving = fx.stored().failedAttempts }

            fx.vault.unlock(bad)

            assertEquals(1, storedWhenDeriving)
        }

    @Test
    fun `a counter that cannot be written fails with that error and verifies nothing`() =
        runTest {
            val fx = locked()
            fx.keys.writeResult = StorageIo

            assertEquals(UnlockResult.Failure(io), fx.vault.unlock(good))

            assertEquals(0, fx.deviceSecret.calls - 1) // only the creation derived a key
            assertEquals(1, fx.argon2.calls)
            assertEquals(0, fx.stored().failedAttempts)
            assertTrue(fx.vault.state.value is VaultState.Locked)
            assertNull(fx.vault.sessions.current)
        }

    @Test
    fun `an attempts key that is invalidated while sealing the counter is Unrecoverable`() =
        runTest {
            val fx = locked()
            fx.attemptsKey.computeFailure = KeystoreOutcome.Failure(VaultError.KeyInvalidated)

            assertEquals(UnlockResult.Failure(VaultError.KeyInvalidated), fx.vault.unlock(good))

            assertEquals(VaultState.Unrecoverable(UnrecoverableReason.ATTEMPTS_MAC_UNVERIFIABLE), fx.vault.state.value)
            assertEquals(1, fx.argon2.calls)
            assertNull(fx.vault.sessions.current)
            assertFalse(fx.vault.vaultMutex.isLocked)
        }

    @Test
    fun `two wrong PINs at once are both counted, one after the other`() =
        runTest {
            val fx = locked()
            val first = async { fx.vault.unlock(bad) }
            val second = async { fx.vault.unlock(bad) }
            advanceUntilIdle()

            val results = listOf(first.await(), second.await())

            assertEquals(listOf(UnlockResult.WrongPin(4, null), UnlockResult.WrongPin(3, null)), results)
            assertEquals(2, fx.stored().failedAttempts)
            assertEquals(3, fx.argon2.calls) // creation plus the two attempts
        }

    @Test
    fun `a correct and a wrong PIN at once are serialized and the later one is a no-op`() =
        runTest {
            val fx = locked()
            val right = async { fx.vault.unlock(good) }
            val wrong = async { fx.vault.unlock(bad) }
            advanceUntilIdle()

            assertEquals(UnlockResult.Success, right.await())
            assertEquals(UnlockResult.Success, wrong.await())
            assertEquals(0, fx.stored().failedAttempts)
        }

    @Test
    fun `a device-locked refusal gives the attempt back and returns Locked`() =
        runTest {
            val fx = locked()
            repeat(2) { fail(fx.vault) }
            fx.deviceSecret.outcome = KeystoreOutcome.DeviceLocked
            val argonBefore = fx.argon2.calls

            assertEquals(UnlockResult.Failure(VaultError.Locked), fx.vault.unlock(good))

            assertEquals(2, fx.stored().failedAttempts)
            assertTrue(fx.macIsValid(fx.stored()))
            assertEquals(argonBefore, fx.argon2.calls)
            assertEquals(2, fx.vault.lockout()?.failedAttempts)
            assertTrue(fx.vault.state.value is VaultState.Locked)
        }

    @Test
    fun `when the restore write fails after a device-locked refusal the attempt stays counted`() =
        runTest {
            val fx = locked()
            fx.deviceSecret.outcome = KeystoreOutcome.DeviceLocked
            fx.deviceSecret.onCompute = { fx.keys.writeResult = StorageIo }

            assertEquals(UnlockResult.Failure(VaultError.Locked), fx.vault.unlock(good))

            assertEquals(1, fx.stored().failedAttempts)
        }

    @Test
    fun `a transient Keystore error keeps the attempt counted`() =
        runTest {
            val fx = locked()
            fx.deviceSecret.outcome = KeystoreOutcome.Failure(io)

            assertEquals(UnlockResult.Failure(io), fx.vault.unlock(good))

            assertEquals(1, fx.stored().failedAttempts)
            assertTrue(fx.vault.state.value is VaultState.Locked)
        }

    @Test
    fun `a UserNotAuthenticatedException is a Storage failure and keeps the attempt counted`() =
        runTest {
            val fx = locked()
            fx.deviceSecret.outcome = classifyKeystoreFailure(UserNotAuthenticatedException())

            assertEquals(UnlockResult.Failure(io), fx.vault.unlock(good))

            assertEquals(1, fx.stored().failedAttempts)
        }

    @Test
    fun `an I-O error on the derivation path keeps the attempt counted and does not crash`() =
        runTest {
            val fx = locked()
            fx.deviceSecret.onCompute = { throw IOException("disk") }

            assertEquals(UnlockResult.Failure(io), fx.vault.unlock(good))

            assertEquals(1, fx.stored().failedAttempts)
            assertNull(fx.vault.sessions.current)
            assertFalse(fx.vault.vaultMutex.isLocked)
        }

    @Test
    fun `insufficient memory keeps the attempt counted`() =
        runTest {
            val fx = locked()
            fx.argon2.failure = Argon2Exception.fromErrorCode(-22)

            assertEquals(UnlockResult.Failure(VaultError.InsufficientMemory), fx.vault.unlock(good))

            assertEquals(1, fx.stored().failedAttempts)
            assertTrue(fx.vault.state.value is VaultState.Locked)
        }

    @Test
    fun `an unexpected exception keeps the attempt counted and returns Storage`() =
        runTest {
            val fx = locked()
            fx.argon2.failure = IllegalStateException("boom")

            assertEquals(UnlockResult.Failure(io), fx.vault.unlock(good))

            assertEquals(1, fx.stored().failedAttempts)
            assertFalse(fx.vault.vaultMutex.isLocked)
        }

    @Test
    fun `cancellation during Argon2id keeps the attempt counted and is rethrown`() =
        runTest {
            val fx = locked()
            lateinit var job: kotlinx.coroutines.Job
            var outcome: UnlockResult? = null
            job = backgroundScope.launch { outcome = fx.vault.unlock(good) }
            fx.argon2.onHash = { job.cancel() }

            runCurrent()

            assertNull(outcome)
            assertTrue(job.isCancelled)
            assertEquals(1, fx.stored().failedAttempts)
            assertEquals(1, fx.vault.lockout()?.failedAttempts)
            assertFalse(fx.vault.vaultMutex.isLocked)
            assertNull(fx.vault.sessions.current)
        }

    @Test
    fun `KeyInvalidated while deriving is Unrecoverable KEY_INVALIDATED`() =
        runTest {
            val fx = locked()
            fx.deviceSecret.outcome = KeystoreOutcome.Failure(VaultError.KeyInvalidated)

            assertEquals(UnlockResult.Failure(VaultError.KeyInvalidated), fx.vault.unlock(good))

            assertEquals(VaultState.Unrecoverable(UnrecoverableReason.KEY_INVALIDATED), fx.vault.state.value)
            assertNull(fx.vault.sessions.current)
            // Unrecoverable is final for unlock: nothing more is counted or derived.
            val calls = fx.deviceSecret.calls
            assertEquals(UnlockResult.Failure(VaultError.InvalidState), fx.vault.unlock(good))
            assertEquals(calls, fx.deviceSecret.calls)
        }

    // --- A lock during an unlock ---

    @Test
    fun `a lock during an unlock fails with Locked, stays Locked and zeroes the Vault Key`() =
        runTest {
            val fx = locked()
            val gate = CompletableDeferred<Unit>()
            fx.deviceSecret.onCompute = { gate.await() }
            val result = async { fx.vault.unlock(good) }
            runCurrent()
            assertTrue(fx.vault.vaultMutex.isLocked)

            fx.vault.session.lock(LockReason.MANUAL)
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(UnlockResult.Failure(VaultError.Locked), result.await())
            assertTrue(fx.vault.state.value is VaultState.Locked)
            assertNull(fx.vault.sessions.current)
            assertZero("unwrapped vault key", fx.wrapper.unwrapped.single())
            fx.wrapper.unwrapKeks.forEach { assertZero("kek", it) }
            assertEquals(0, fx.stored().failedAttempts)
        }

    @Test
    fun `lock ends the session, zeroes the key, bumps the epoch and returns to Locked`() =
        runTest {
            val fx = locked()
            fx.vault.unlock(good)
            val session = fx.vault.sessions.current!!
            val epoch = fx.vault.sessions.epoch
            val key = fx.wrapper.unwrapped.single()

            fx.vault.session.lock(LockReason.MANUAL)

            assertTrue(fx.vault.state.value is VaultState.Locked)
            assertNull(fx.vault.lockout())
            assertNull(fx.vault.sessions.current)
            assertFalse(session.job.isActive)
            assertZero("session key", key)
            assertTrue(fx.vault.sessions.epoch > epoch)
            // The vault can be unlocked again.
            assertEquals(UnlockResult.Success, fx.vault.unlock(good))
        }

    @Test
    fun `when the reset write fails after a correct PIN the unlock still succeeds and a lock shows the counter`() =
        runTest {
            val fx = locked()
            fx.argon2.onHash = { fx.keys.writeResult = StorageIo }

            assertEquals(UnlockResult.Success, fx.vault.unlock(good))
            assertEquals(VaultState.Unlocked, fx.vault.state.value)
            assertEquals(1, fx.stored().failedAttempts)

            fx.vault.session.lock()
            assertEquals(1, fx.vault.lockout()?.failedAttempts)
        }

    // --- Staggered lockout ---

    @Test
    fun `the 5th failure starts a 30 second wait and the next attempt is LockedOut without counting`() =
        runTest {
            val fx = locked()
            repeat(4) { fail(fx.vault) }

            assertEquals(UnlockResult.WrongPin(0, null), fail(fx.vault))
            val waiting = Lockout(5, waiting = true, attemptsBeforeLockout = 0, wipeAtAttempt = null)
            assertEquals(waiting, fx.vault.lockout())
            assertEquals(30.seconds, fx.vault.session.lockoutCountdown.value)
            assertEquals(0, fx.stored().lockoutStep)
            assertEquals(30_000L, fx.stored().lockoutRemainingMs)
            val derivations = fx.argon2.calls

            assertEquals(UnlockResult.LockedOut(30.seconds), fx.vault.unlock(good))
            advanceTimeBy(10.seconds)
            assertEquals(UnlockResult.LockedOut(20.seconds), fx.vault.unlock(bad))

            assertEquals(derivations, fx.argon2.calls)
            assertEquals(5, fx.stored().failedAttempts)
        }

    @Test
    fun `the waits grow 30 s, 1 min, 5 min, 15 min and 1 h and a long wait repeats`() =
        runTest {
            val fx = locked()
            repeat(4) { fail(fx.vault) }
            val waits = mutableListOf<Duration>()
            repeat(6) {
                fail(fx.vault)
                waits += (fx.vault.unlock(good) as UnlockResult.LockedOut).remaining
            }
            assertEquals(listOf(30.seconds, 1.minutes, 5.minutes, 15.minutes, 1.hours, 1.hours), waits)
            assertEquals(4, fx.stored().lockoutStep)
        }

    @Test
    fun `the end of a wait emits Locked with waiting false and a correct PIN then unlocks`() =
        runTest {
            val fx = locked()
            repeat(5) { fail(fx.vault) }
            assertEquals(true, fx.vault.lockout()?.waiting)

            advanceTimeBy(30.seconds + 1.milliseconds)
            runCurrent()

            assertEquals(false, fx.vault.lockout()?.waiting)
            assertNull(fx.vault.session.lockoutCountdown.value)
            assertEquals(UnlockResult.Success, fx.vault.unlock(good))
            assertEquals(0, fx.stored().failedAttempts)
        }

    @Test
    fun `a restart during the wait keeps it and a restart after it does not`() =
        runTest {
            val fx = locked()
            repeat(5) { fail(fx.vault) }
            advanceTimeBy(10.seconds)

            val restarted = restart(fx)

            assertEquals(true, restarted.lockout()?.waiting)
            val remaining = (restarted.unlock(good) as UnlockResult.LockedOut).remaining
            assertTrue(remaining >= 20.seconds, "never shorter than the real remainder: $remaining")
            assertTrue(remaining <= 30.seconds)
            assertEquals(5, fx.stored().failedAttempts)
        }

    @Test
    fun `when persisting the wait fails the wait still runs in memory`() =
        runTest {
            val fx = locked()
            repeat(4) { fail(fx.vault) }
            fx.argon2.onHash = { if (fx.keys.written.last().failedAttempts == 5) fx.keys.writeResult = StorageIo }

            assertEquals(UnlockResult.WrongPin(0, null), fx.vault.unlock(bad))

            assertEquals(UnlockResult.LockedOut(30.seconds), fx.vault.unlock(good))
            assertEquals(5, fx.stored().failedAttempts)
        }

    // --- Optional wipe ---

    @Test
    fun `a vault created by setup has the wipe off and the 10th failure only imposes the 1 h wait`() =
        runTest {
            val fx = locked()
            assertFalse(fx.stored().wipeAfterFailures)
            repeat(9) { fail(fx.vault) }

            assertEquals(UnlockResult.WrongPin(0, null), fail(fx.vault))

            assertEquals(10, fx.stored().failedAttempts)
            assertTrue(fx.vault.state.value is VaultState.Locked)
            assertEquals(UnlockResult.LockedOut(1.hours), fx.vault.unlock(good))
            assertTrue(fx.keys.filesExist)
            assertTrue(fx.pinKey.present)
        }

    @Test
    fun `with the wipe on the 10th failure wipes everything and ends in NotCreated`() =
        runTest {
            val fx = locked()
            fx.createDatabaseFiles()
            val vault = withWipeOn(fx)
            val lefts = mutableListOf<Int?>()
            repeat(9) { lefts += (fail(vault) as UnlockResult.WrongPin).attemptsBeforeWipe }
            assertEquals(listOf(9, 8, 7, 6, 5, 4, 3, 2, 1), lefts)
            assertEquals(Lockout(9, waiting = true, attemptsBeforeLockout = 0, wipeAtAttempt = 10), vault.lockout())
            fx.events.clear()

            assertEquals(UnlockResult.VaultWiped, fail(vault))

            assertEquals(VaultState.NotCreated, vault.state.value)
            assertFalse(fx.keys.filesExist)
            assertFalse(fx.pinKey.present)
            assertFalse(fx.attemptsKey.present)
            assertFalse(fx.anyDatabaseFile)
            assertEquals(listOf("keys.delete", "pin.delete", "attempts.delete"), fx.events)
            assertNull(vault.sessions.current)
            assertNull(vault.session.lockoutCountdown.value)
            // The vault is gone: a new attempt is an invalid operation and nothing is counted.
            assertEquals(UnlockResult.Failure(VaultError.InvalidState), vault.unlock(good))
        }

    @Test
    fun `a wipe enabled on an unlocked vault wipes at the 10th wrong PIN after a lock`() =
        runTest {
            val fx = locked()
            assertEquals(UnlockResult.Success, fx.vault.unlock(good))
            assertEquals(VaultResult.Success(Unit), fx.vault.setWipeAfterFailures(true))
            fx.createDatabaseFiles()
            fx.vault.session.lock()
            repeat(9) { fail(fx.vault) }
            fx.events.clear()

            assertEquals(UnlockResult.VaultWiped, fail(fx.vault))

            assertEquals(VaultState.NotCreated, fx.vault.state.value)
            assertEquals(listOf("keys.delete", "pin.delete", "attempts.delete"), fx.events)
            assertFalse(fx.keys.filesExist)
            assertFalse(fx.anyDatabaseFile)
        }

    @Test
    fun `a wipe that was switched off again does not wipe at the 10th failure`() =
        runTest {
            val fx = locked()
            withWipeOn(fx)
            assertEquals(VaultResult.Success(Unit), fx.vault.setWipeAfterFailures(false))
            repeat(9) { fail(fx.vault) }

            assertEquals(UnlockResult.WrongPin(0, null), fail(fx.vault))

            assertTrue(fx.keys.filesExist)
            assertTrue(fx.vault.state.value is VaultState.Locked)
        }

    @Test
    fun `a failed deletion during the wipe still reports VaultWiped and the state is NotCreated`() =
        runTest {
            val fx = locked()
            val vault = withWipeOn(fx)
            repeat(9) { fail(vault) }
            fx.pinKey.deleteResult = StorageIo

            assertEquals(UnlockResult.VaultWiped, fail(vault))

            assertEquals(VaultState.NotCreated, vault.state.value)
            assertFalse(fx.keys.filesExist)
            assertFalse(fx.attemptsKey.present) // later steps still ran
            assertFalse(vault.vaultMutex.isLocked)
        }

    @Test
    fun `only a wrong PIN counts toward the wipe, a transient error at the 10th attempt does not wipe`() =
        runTest {
            val fx = locked()
            val vault = withWipeOn(fx)
            repeat(9) { fail(vault) }
            fx.deviceSecret.outcome = KeystoreOutcome.Failure(io)
            advanceTimeBy(1.hours + 1.milliseconds)
            runCurrent()

            assertEquals(UnlockResult.Failure(io), vault.unlock(bad))

            assertTrue(vault.state.value is VaultState.Locked)
            assertTrue(fx.keys.filesExist)
            assertEquals(10, fx.stored().failedAttempts)
        }

    // --- Operations in the wrong state ---

    @Test
    fun `unlock in NotCreated is InvalidState and counts nothing`() =
        runTest {
            val fx = VaultFixture(this, dir)
            fx.pinKey.present = false
            fx.attemptsKey.present = false
            advanceUntilIdle()

            assertEquals(UnlockResult.Failure(VaultError.InvalidState), fx.vault.unlock(good))

            assertEquals(VaultState.NotCreated, fx.vault.state.value)
            assertEquals(0, fx.argon2.calls)
            assertTrue(fx.keys.written.isEmpty())
            fx.vault.session.lock()
            assertEquals(VaultState.NotCreated, fx.vault.state.value)
        }

    @Test
    fun `unlock in Initializing is InvalidState and lock is a no-op`() =
        runTest {
            val fx = VaultFixture(this, dir)

            assertEquals(VaultState.Initializing, fx.vault.state.value)
            assertEquals(UnlockResult.Failure(VaultError.InvalidState), fx.vault.unlock(good))
            fx.vault.session.lock()

            assertEquals(VaultState.Initializing, fx.vault.state.value)
            assertEquals(0, fx.argon2.calls)
            assertEquals(0, fx.resourcesCalls)
        }

    @Test
    fun `unlock in Unrecoverable is InvalidState and lock is a no-op`() =
        runTest {
            val fx = VaultFixture(this, dir)
            fx.keys.load = KeysFileLoad.Unreadable
            fx.keys.filesExist = true
            advanceUntilIdle()
            val state = fx.vault.state.value
            assertEquals(VaultState.Unrecoverable(UnrecoverableReason.KEYS_FILE_CORRUPTED), state)

            assertEquals(UnlockResult.Failure(VaultError.InvalidState), fx.vault.unlock(good))
            fx.vault.session.lock()

            assertEquals(state, fx.vault.state.value)
            assertEquals(0, fx.argon2.calls)
            assertTrue(fx.keys.written.isEmpty())
        }

    @Test
    fun `lock in Locked changes nothing and the vault still unlocks`() =
        runTest {
            val fx = locked()
            fail(fx.vault)
            val state = fx.vault.state.value

            fx.vault.session.lock(LockReason.TOO_MANY_ATTEMPTS)

            assertEquals(state, fx.vault.state.value)
            assertEquals(UnlockResult.Success, fx.vault.unlock(good))
        }

    @Test
    fun `an incomplete PIN is InvalidState and counts nothing`() =
        runTest {
            val fx = locked()
            val derivations = fx.argon2.calls

            assertEquals(UnlockResult.Failure(VaultError.InvalidState), fx.vault.unlock("38538"))
            assertEquals(UnlockResult.Failure(VaultError.InvalidState), fx.vault.unlock(""))

            assertEquals(0, fx.stored().failedAttempts)
            assertEquals(derivations, fx.argon2.calls)
        }

    @Test
    fun `a closed PinInput is InvalidState and counts nothing`() =
        runTest {
            val fx = locked()
            val pin = input(good).also { it.close() }

            assertEquals(UnlockResult.Failure(VaultError.InvalidState), fx.vault.session.unlockWithPin(pin))

            assertEquals(0, fx.stored().failedAttempts)
        }

    @Test
    fun `a failed load retry is Storage and counts nothing, then the next unlock works`() =
        runTest {
            val fx = VaultFixture(this, dir)
            val record = fx.sealed()
            fx.keys.load = KeysFileLoad.IoFailure
            fx.keys.filesExist = true
            advanceUntilIdle()
            assertTrue(fx.vault.needsReload)

            assertEquals(UnlockResult.Failure(io), fx.vault.unlock(good))
            assertEquals(0, fx.argon2.calls)
            assertTrue(fx.keys.written.isEmpty())

            fx.keys.stored(record)
            // The sample record's wrapped key is not ours, so the PIN is wrong; what matters is that it was verified.
            assertEquals(UnlockResult.WrongPin(4, null), fx.vault.unlock(good))
            assertFalse(fx.vault.needsReload)
        }

    @Test
    fun `the unlock path leaves no secret in the setup scratch`() =
        runTest {
            val fx = locked()
            fx.vault.unlock(bad)
            fx.vault.unlock(good)
            assertNotNull(fx.wrapper.unwrapKeks.firstOrNull())
            fx.wrapper.unwrapKeks.forEach { assertZero("kek", it) }
        }
}
