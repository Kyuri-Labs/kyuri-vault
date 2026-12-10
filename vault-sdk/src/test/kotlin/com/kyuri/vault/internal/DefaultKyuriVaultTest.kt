package com.kyuri.vault.internal

import com.kyuri.vault.Lockout
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultConfig
import com.kyuri.vault.internal.storage.VaultFiles
import com.kyuri.vault.UnrecoverableReason
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.internal.keys.KeysFileLoad
import com.kyuri.vault.internal.keys.sampleRecord
import com.kyuri.vault.internal.keystore.KeystoreOutcome
import com.kyuri.vault.session.LockReason
import com.kyuri.vault.session.UnlockResult
import com.kyuri.vault.policy.AutoLockTimeout
import com.kyuri.vault.policy.ClipboardTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/** Resolution of `Initializing` (design D8) against every row of the `oss-local-database.md` §2.1 state table. */
@OptIn(ExperimentalCoroutinesApi::class)
class DefaultKyuriVaultTest {
    @TempDir
    lateinit var dir: File

    private val noLockout = VaultState.Locked(biometricEnabled = false, biometricInvalidated = false, lockout = null)

    private fun TestScope.fixture(): VaultFixture = VaultFixture(this, dir)

    private fun VaultFixture.freshDevice() {
        pinKey.present = false
        attemptsKey.present = false
    }

    private fun VaultFixture.assertLocked(failed: Int, waiting: Boolean, before: Int, wipe: Int?) {
        val expected = VaultState.Locked(false, false, Lockout(failed, waiting, before, wipe))
        assertEquals(expected, vault.state.value)
    }

    private suspend fun VaultFixture.reload(): VaultResult<Unit> = vault.vaultMutex.withLock { vault.ensureLoaded() }

    private fun VaultFixture.nothingDeleted(): Boolean = events.none { it.endsWith(".delete") }

    // --- No vault ---

    @Test
    fun `fresh install is Initializing and then NotCreated without deleting or writing anything`() =
        runTest {
            val fx = fixture()
            fx.freshDevice()

            assertEquals(VaultState.Initializing, fx.vault.state.value)
            assertEquals(0, fx.resourcesCalls, "no disk or Keystore access before the scheduler runs")
            advanceUntilIdle()

            assertEquals(VaultState.NotCreated, fx.vault.state.value)
            assertEquals(1, fx.resourcesCalls)
            assertTrue(fx.nothingDeleted())
            assertTrue(fx.keys.written.isEmpty())
            assertFalse(fx.vault.needsReload)
        }

    private fun assertLeftoversCleaned(fx: VaultFixture) {
        assertEquals(VaultState.NotCreated, fx.vault.state.value)
        assertFalse(fx.anyDatabaseFile)
        assertFalse(fx.pinKey.present)
        assertFalse(fx.attemptsKey.present)
        assertFalse(fx.vault.needsReload)
    }

    @Test
    fun `a database left by an interrupted wipe is deleted with its siblings`() =
        runTest {
            val fx = fixture()
            fx.freshDevice()
            fx.createDatabaseFiles()

            advanceUntilIdle()

            assertLeftoversCleaned(fx)
        }

    @Test
    fun `a PIN key left by an interrupted wipe is deleted`() =
        runTest {
            val fx = fixture()
            fx.freshDevice()
            fx.pinKey.present = true

            advanceUntilIdle()

            assertLeftoversCleaned(fx)
        }

    @Test
    fun `an attempts key left by an interrupted wipe is deleted`() =
        runTest {
            val fx = fixture()
            fx.freshDevice()
            fx.attemptsKey.present = true

            advanceUntilIdle()

            assertLeftoversCleaned(fx)
        }

    @Test
    fun `database and both keys left by an interrupted wipe are all deleted`() =
        runTest {
            val fx = fixture()
            fx.createDatabaseFiles()

            advanceUntilIdle()

            assertLeftoversCleaned(fx)
        }

    @Test
    fun `leftovers that cannot be deleted keep the vault Locked and a reload retries the cleanup`() =
        runTest {
            val fx = fixture()
            fx.freshDevice()
            fx.databaseFile.mkdirs()
            File(fx.databaseFile, "child").writeText("x")

            advanceUntilIdle()

            assertEquals(noLockout, fx.vault.state.value)
            assertTrue(fx.vault.needsReload)
            assertEquals(StorageIo, fx.reload())

            File(fx.databaseFile, "child").delete()
            fx.databaseFile.delete()
            assertEquals(VaultResult.Success(Unit), fx.reload())
            assertEquals(VaultState.NotCreated, fx.vault.state.value)
            assertFalse(fx.vault.needsReload)
        }

    // --- A vault exists ---

    @Test
    fun `a valid file with no failures is Locked without a lockout and nothing is written`() =
        runTest {
            val fx = fixture()
            fx.keys.stored(fx.sealed())

            advanceUntilIdle()

            assertEquals(noLockout, fx.vault.state.value)
            assertNull(fx.vault.session.lockoutCountdown.value)
            assertTrue(fx.keys.written.isEmpty())
            assertTrue(fx.nothingDeleted())
        }

    @Test
    fun `a valid file with failures below the wait shows the attempts left and the wipe setting`() =
        runTest {
            val fx = fixture()
            fx.keys.stored(fx.sealed(failedAttempts = 3, wipeAfterFailures = true))

            advanceUntilIdle()

            fx.assertLocked(3, waiting = false, before = 2, wipe = 10)
        }

    @Test
    fun `an existing vault with an active wait is Locked waiting with a countdown, and the wait ends`() =
        runTest {
            val fx = fixture()
            fx.keys.stored(fx.sealed(failedAttempts = 5, lockoutRemainingMs = 20_000))

            runCurrent()

            fx.assertLocked(5, waiting = true, before = 0, wipe = null)
            assertEquals(20.seconds, fx.vault.session.lockoutCountdown.value)

            advanceTimeBy(20.seconds)
            runCurrent()

            fx.assertLocked(5, waiting = false, before = 0, wipe = null)
            assertNull(fx.vault.session.lockoutCountdown.value)
            val last = fx.keys.written.last()
            assertEquals(0L, last.lockoutRemainingMs)
            assertTrue(fx.macIsValid(last))
        }

    @Test
    fun `a running wait checkpoints its remaining time, rounded up, with a valid MAC`() =
        runTest {
            val fx = fixture()
            fx.keys.stored(fx.sealed(failedAttempts = 6, lockoutRemainingMs = 120_000, lockoutStep = 1))

            runCurrent()
            assertTrue(fx.keys.written.isEmpty(), "resuming a wait writes nothing")
            advanceTimeBy(30.seconds)
            runCurrent()

            val checkpoint = fx.keys.written.single()
            assertEquals(90_000L, checkpoint.lockoutRemainingMs)
            assertTrue(fx.macIsValid(checkpoint))
        }

    @Test
    fun `a wait end whose zero write fails still ends the wait`() =
        runTest {
            val fx = fixture()
            fx.keys.stored(fx.sealed(failedAttempts = 5, lockoutRemainingMs = 5_000))
            runCurrent()
            fx.keys.writeResult = StorageIo

            advanceTimeBy(5.seconds)
            runCurrent()

            fx.assertLocked(5, waiting = false, before = 0, wipe = null)
        }

    @Test
    fun `the recovery copy is used and the vault is Locked`() =
        runTest {
            val fx = fixture()
            fx.keys.stored(fx.sealed(failedAttempts = 2), fromRecoveryCopy = true)

            advanceUntilIdle()

            fx.assertLocked(2, waiting = false, before = 3, wipe = null)
        }

    @Test
    fun `both copies unreadable is Unrecoverable KEYS_FILE_CORRUPTED and nothing is deleted`() =
        runTest {
            val fx = fixture()
            fx.keys.filesExist = true
            fx.keys.load = KeysFileLoad.Unreadable
            fx.createDatabaseFiles()

            advanceUntilIdle()

            assertEquals(VaultState.Unrecoverable(UnrecoverableReason.KEYS_FILE_CORRUPTED), fx.vault.state.value)
            assertTrue(fx.nothingDeleted())
            assertTrue(fx.anyDatabaseFile)
            assertFalse(fx.vault.needsReload)
        }

    @Test
    fun `a missing PIN key is Unrecoverable KEY_INVALIDATED and nothing is deleted`() =
        runTest {
            val fx = fixture()
            fx.keys.stored(fx.sealed())
            fx.pinKey.present = false

            advanceUntilIdle()

            assertEquals(VaultState.Unrecoverable(UnrecoverableReason.KEY_INVALIDATED), fx.vault.state.value)
            assertTrue(fx.nothingDeleted())
            assertTrue(fx.keys.filesExist)
        }

    @Test
    fun `a missing attempts key is Unrecoverable ATTEMPTS_MAC_UNVERIFIABLE and nothing is deleted`() =
        runTest {
            val fx = fixture()
            fx.keys.stored(fx.sealed())
            fx.attemptsKey.computeFailure = KeystoreOutcome.Failure(VaultError.KeyInvalidated)

            advanceUntilIdle()

            assertEquals(VaultState.Unrecoverable(UnrecoverableReason.ATTEMPTS_MAC_UNVERIFIABLE), fx.vault.state.value)
            assertTrue(fx.nothingDeleted())
            assertTrue(fx.keys.written.isEmpty())
        }

    @Test
    fun `with both keys missing the PIN key decides`() =
        runTest {
            val fx = fixture()
            fx.keys.stored(fx.sealed())
            fx.pinKey.present = false
            fx.attemptsKey.present = false

            advanceUntilIdle()

            assertEquals(VaultState.Unrecoverable(UnrecoverableReason.KEY_INVALIDATED), fx.vault.state.value)
        }

    // --- MAC mismatch ---

    private fun VaultFixture.storeTampered(failedAttempts: Int = 2) {
        // sampleRecord carries an arbitrary MAC, so the check fails with a working key.
        keys.stored(
            sampleRecord().copy(
                failedAttempts = failedAttempts,
                lockoutRemainingMs = 0,
                lockoutStep = 0,
                wipeAfterFailures = true,
                autoLock = AutoLockTimeout.MINUTES_15,
                clipboardTimeout = ClipboardTimeout.SECONDS_15,
            ),
        )
    }

    @Test
    fun `a MAC mismatch imposes the maximum wait, restores the defaults and is not Unrecoverable`() =
        runTest {
            val fx = fixture()
            fx.storeTampered()

            runCurrent()

            fx.assertLocked(9, waiting = true, before = 0, wipe = 10)
            assertEquals(1.hours, fx.vault.session.lockoutCountdown.value)
            val rewritten = fx.keys.written.single()
            assertEquals(9, rewritten.failedAttempts)
            assertEquals(3_600_000L, rewritten.lockoutRemainingMs)
            assertEquals(4, rewritten.lockoutStep)
            assertTrue(rewritten.wipeAfterFailures)
            assertEquals(AutoLockTimeout.MINUTE_1, rewritten.autoLock)
            assertEquals(ClipboardTimeout.SECONDS_30, rewritten.clipboardTimeout)
            assertTrue(fx.macIsValid(rewritten))
            assertFalse(fx.vault.needsReload)
            assertTrue(fx.nothingDeleted())
        }

    @Test
    fun `a MAC mismatch never lowers a counter above the maximum step`() =
        runTest {
            val fx = fixture()
            fx.storeTampered(failedAttempts = 12)

            runCurrent()

            assertEquals(12, fx.keys.written.single().failedAttempts)
            assertEquals(12, (fx.vault.state.value as VaultState.Locked).lockout?.failedAttempts)
        }

    @Test
    fun `a MAC mismatch whose rewrite fails still waits and asks for a reload that succeeds later`() =
        runTest {
            val fx = fixture()
            fx.storeTampered()
            fx.keys.writeResult = StorageIo

            runCurrent()

            assertEquals(true, (fx.vault.state.value as VaultState.Locked).lockout?.waiting)
            assertNotNull(fx.vault.session.lockoutCountdown.value)
            assertTrue(fx.vault.needsReload)

            fx.keys.writeResult = VaultResult.Success(Unit)
            assertEquals(VaultResult.Success(Unit), fx.reload())

            assertFalse(fx.vault.needsReload)
            assertEquals(3_600_000L, fx.keys.written.single().lockoutRemainingMs)
        }

    // --- Transient errors ---

    @Test
    fun `a transient Keystore error on the attempts key is Locked and the next operation retries`() =
        runTest {
            val fx = fixture()
            fx.keys.stored(fx.sealed(failedAttempts = 1))
            fx.attemptsKey.computeFailure = KeystoreOutcome.Failure(VaultError.Storage(StorageProblem.IO))

            advanceUntilIdle()

            assertEquals(noLockout, fx.vault.state.value)
            assertTrue(fx.vault.needsReload)
            assertTrue(fx.nothingDeleted())
            assertTrue(fx.keys.written.isEmpty())
            assertEquals(StorageIo, fx.reload())
            assertTrue(fx.vault.needsReload)

            fx.attemptsKey.computeFailure = null
            assertEquals(VaultResult.Success(Unit), fx.reload())

            fx.assertLocked(1, waiting = false, before = 4, wipe = null)
            assertFalse(fx.vault.needsReload)
            assertTrue(fx.nothingDeleted())
        }

    @Test
    fun `a device-locked refusal on the attempts key is transient`() =
        runTest {
            val fx = fixture()
            fx.keys.stored(fx.sealed())
            fx.attemptsKey.computeFailure = KeystoreOutcome.DeviceLocked

            advanceUntilIdle()

            assertEquals(noLockout, fx.vault.state.value)
            assertTrue(fx.vault.needsReload)
            assertTrue(fx.nothingDeleted())
        }

    @Test
    fun `an error while checking the PIN key is transient`() =
        runTest {
            val fx = fixture()
            fx.keys.stored(fx.sealed())
            fx.pinKey.existsResult = StorageIo

            advanceUntilIdle()

            assertEquals(noLockout, fx.vault.state.value)
            assertTrue(fx.vault.needsReload)
            assertTrue(fx.nothingDeleted())
        }

    @Test
    fun `an error while checking for leftovers is transient and deletes nothing`() =
        runTest {
            val fx = fixture()
            fx.freshDevice()
            fx.createDatabaseFiles()
            fx.attemptsKey.existsResult = StorageIo

            advanceUntilIdle()

            assertEquals(noLockout, fx.vault.state.value)
            assertTrue(fx.vault.needsReload)
            assertTrue(fx.anyDatabaseFile)
            assertTrue(fx.nothingDeleted())
        }

    @Test
    fun `an I-O error reading vault keys is Locked, nothing is deleted, and a reload can find a vault`() =
        runTest {
            val fx = fixture()
            fx.keys.filesExist = true
            fx.keys.load = KeysFileLoad.IoFailure

            advanceUntilIdle()

            assertEquals(noLockout, fx.vault.state.value)
            assertTrue(fx.vault.needsReload)
            assertTrue(fx.nothingDeleted())
            assertEquals(StorageIo, fx.reload())

            fx.keys.stored(fx.sealed(failedAttempts = 4))
            assertEquals(VaultResult.Success(Unit), fx.reload())
            fx.assertLocked(4, waiting = false, before = 1, wipe = null)
        }

    @Test
    fun `a reload can find that the vault is gone`() =
        runTest {
            val fx = fixture()
            fx.freshDevice()
            fx.keys.filesExist = true
            fx.keys.load = KeysFileLoad.IoFailure
            advanceUntilIdle()

            fx.keys.filesExist = false
            fx.keys.load = KeysFileLoad.Absent

            assertEquals(VaultResult.Success(Unit), fx.reload())
            assertEquals(VaultState.NotCreated, fx.vault.state.value)
        }

    @Test
    fun `a reload can find that the vault is unrecoverable`() =
        runTest {
            val fx = fixture()
            fx.keys.filesExist = true
            fx.keys.load = KeysFileLoad.IoFailure
            advanceUntilIdle()

            fx.keys.load = KeysFileLoad.Unreadable

            assertEquals(VaultResult.Success(Unit), fx.reload())
            assertEquals(VaultState.Unrecoverable(UnrecoverableReason.KEYS_FILE_CORRUPTED), fx.vault.state.value)
        }

    @Test
    fun `ensureLoaded does nothing when no reload is pending`() =
        runTest {
            val fx = fixture()
            fx.keys.stored(fx.sealed())
            advanceUntilIdle()
            val reads = fx.keys.reads

            assertEquals(VaultResult.Success(Unit), fx.reload())

            assertEquals(reads, fx.keys.reads)
        }

    // --- Unexpected exceptions ---

    @Test
    fun `an unexpected exception in initialize does not crash and the next operation returns Storage`() =
        runTest {
            val fx = fixture()
            fx.keys.filesExist = true
            fx.keys.readError = IllegalStateException("boom")

            advanceUntilIdle()

            assertEquals(noLockout, fx.vault.state.value)
            assertTrue(fx.vault.needsReload)
            assertEquals(StorageIo, fx.reload())
            assertTrue(fx.nothingDeleted())

            fx.keys.readError = null
            fx.keys.stored(fx.sealed())
            assertEquals(VaultResult.Success(Unit), fx.reload())
            assertFalse(fx.vault.needsReload)
        }

    @Test
    fun `an exception while building the resources is transient too`() =
        runTest {
            val fx = VaultFixture(this, dir, startVault = false)
            var calls = 0
            val vault = DefaultKyuriVault(
                dispatchers = fx.dispatchers,
                clock = fx.clock,
                config = VaultConfig(),
                resources = {
                    calls++
                    check(calls > 1) { "no files dir yet" }
                    VaultResources(
                        fx.keys,
                        VaultFiles(fx.databaseFile, fx.dispatchers),
                        fx.pinKey,
                        fx.attemptsKey,
                        fx.hierarchy,
                    )
                },
            )
            fx.freshDevice()

            advanceUntilIdle()
            assertEquals(noLockout, vault.state.value)
            assertTrue(vault.needsReload)

            assertEquals(VaultResult.Success(Unit), vault.vaultMutex.withLock { vault.ensureLoaded() })
            assertEquals(VaultState.NotCreated, vault.state.value)
        }

    @Test
    fun `cancellation of initialize is not turned into a state`() =
        runTest {
            val fx = fixture()
            fx.keys.filesExist = true
            fx.keys.readError = CancellationException("cancelled")

            advanceUntilIdle()

            assertEquals(VaultState.Initializing, fx.vault.state.value)
            assertFalse(fx.vault.vaultMutex.isLocked)
        }

    // --- Operations from Initializing ---

    @Test
    fun `every operation from Initializing is InvalidState or a no-op and counts nothing`() =
        runTest {
            val fx = fixture()
            fx.vault.keypad.newInput().use { pin ->
                assertEquals(VaultResult.Failure(VaultError.InvalidState), fx.vault.setup.create(pin, pin, true))
                assertEquals(UnlockResult.Failure(VaultError.InvalidState), fx.vault.session.unlockWithPin(pin))
            }
            assertEquals(VaultResult.Failure(VaultError.InvalidState), fx.vault.setup.resetUnrecoverable("BORRAR"))
            fx.vault.session.lock(LockReason.MANUAL)
            fx.vault.session.onUserInteraction()

            assertEquals(VaultState.Initializing, fx.vault.state.value)
            assertEquals(0, fx.resourcesCalls)
            assertTrue(fx.keys.written.isEmpty())
        }
}
