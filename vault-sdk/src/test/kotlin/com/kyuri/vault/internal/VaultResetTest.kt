package com.kyuri.vault.internal

import com.kyuri.vault.StorageProblem
import com.kyuri.vault.UnrecoverableReason
import com.kyuri.vault.VaultConfig
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.internal.keys.KeysFileLoad
import com.kyuri.vault.internal.storage.VaultFiles
import com.kyuri.vault.keypad.PinInput
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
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

/** Thrown by a fake to stand for the process dying: it is an `Error`, so the eraser's `catch (Exception)` skips it. */
private class ProcessKilled : Error()

/** Runs [block] and requires it to throw [ProcessKilled]; any other outcome, a cancellation included, is not caught. */
private suspend fun assertKilled(block: suspend () -> Unit) {
    var killed: ProcessKilled? = null
    try {
        block()
    } catch (e: ProcessKilled) {
        killed = e
    }
    assertNotNull(killed, "expected ProcessKilled")
}

/**
 * `setup.resetUnrecoverable` and the internal `wipe_after_failures` setter (design D9), and the cleanup at the next
 * start after an interrupted wipe or reset (design D8 step 1).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VaultResetTest {
    @TempDir
    lateinit var dir: File

    private val good = "385386"
    private val io = VaultResult.Failure(VaultError.Storage(StorageProblem.IO))
    private val mismatch = VaultResult.Failure(VaultError.ConfirmationMismatch)
    private val invalid = VaultResult.Failure(VaultError.InvalidState)
    private val corrupted = VaultState.Unrecoverable(UnrecoverableReason.KEYS_FILE_CORRUPTED)
    private val locked = VaultState.Locked(biometricEnabled = false, biometricInvalidated = false, lockout = null)

    private fun input(digits: String): PinInput = PinInput(6).also { pin -> digits.forEach { pin.append(it - '0') } }

    /** A device whose `vault.keys` cannot be read: `Unrecoverable`, with the database and both Keystore keys there. */
    private fun TestScope.unrecoverable(): VaultFixture {
        val fx = VaultFixture(this, dir)
        fx.keys.filesExist = true
        fx.keys.load = KeysFileLoad.Unreadable
        fx.createDatabaseFiles()
        advanceUntilIdle()
        assertEquals(corrupted, fx.vault.state.value)
        return fx
    }

    /** A vault with a valid `vault.keys`: `Locked`. */
    private suspend fun TestScope.lockedVault(): VaultFixture {
        val fx = VaultFixture(this, dir)
        fx.keys.stored(fx.sealed())
        fx.createDatabaseFiles()
        advanceUntilIdle()
        assertEquals(locked, fx.vault.state.value)
        return fx
    }

    private fun TestScope.freshDevice(): VaultFixture {
        val fx = VaultFixture(this, dir)
        fx.pinKey.present = false
        fx.attemptsKey.present = false
        advanceUntilIdle()
        assertEquals(VaultState.NotCreated, fx.vault.state.value)
        return fx
    }

    /** Nothing was deleted: no delete call, every file and key still there. */
    private fun VaultFixture.assertIntact() {
        assertTrue(events.none { it.endsWith(".delete") }, "no delete call: $events")
        assertTrue(anyDatabaseFile)
        assertTrue(keys.filesExist)
    }

    private fun VaultFixture.assertAllGone() {
        assertFalse(keys.filesExist, "vault.keys")
        assertFalse(anyDatabaseFile, "database")
        assertFalse(pinKey.present, "PIN key")
        assertFalse(attemptsKey.present, "attempts key")
    }

    /** A second vault over the same fakes, as after a restart. */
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
        advanceUntilIdle()
        return vault
    }

    private suspend fun VaultFixture.reset(phrase: String = "BORRAR"): VaultResult<Unit> =
        vault.setup.resetUnrecoverable(phrase)

    // --- Reset in Unrecoverable ---

    @Test
    fun `reset with the right confirmation deletes everything in D9 order and setup create then works`() =
        runTest {
            val fx = unrecoverable()

            assertEquals(VaultResult.Success(Unit), fx.reset())

            assertEquals(VaultState.NotCreated, fx.vault.state.value)
            fx.assertAllGone()
            assertEquals(listOf("keys.delete", "pin.delete", "attempts.delete"), fx.events)
            assertNull(fx.vault.sessions.current)
            assertFalse(fx.vault.vaultMutex.isLocked)
            val created = input(good).use { p -> input(good).use { c -> fx.vault.setup.create(p, c, true) } }
            assertEquals(VaultResult.Success(Unit), created)
            assertEquals(VaultState.Unlocked, fx.vault.state.value)
        }

    @Test
    fun `a reset leaves no countdown and no session`() =
        runTest {
            val fx = unrecoverable()

            assertEquals(VaultResult.Success(Unit), fx.reset())

            assertNull(fx.vault.session.lockoutCountdown.value)
            assertNull(fx.vault.sessions.current)
        }

    @Test
    fun `every confirmation that is not exactly BORRAR is ConfirmationMismatch and deletes nothing`() =
        runTest {
            val fx = unrecoverable()
            val wrong = listOf(
                "borrar",
                "Borrar",
                "BORRAR ",
                " BORRAR",
                "BORRAR\n",
                "\tBORRAR",
                "",
                "BORRA",
                "BORRARR",
                "\u0412ORRAR", // Cyrillic capital VE in place of Latin B
                "BORRAR\u200B", // zero-width space
                "\uFF22\uFF2F\uFF32\uFF32\uFF21\uFF32", // fullwidth letters
            )

            wrong.forEach { phrase ->
                assertEquals(mismatch, fx.reset(phrase), "phrase of length ${phrase.length}")
                assertEquals(corrupted, fx.vault.state.value)
                fx.assertIntact()
                assertTrue(fx.pinKey.present)
                assertTrue(fx.attemptsKey.present)
                assertFalse(fx.vault.vaultMutex.isLocked)
            }
            // The exact phrase still works afterwards.
            assertEquals(VaultResult.Success(Unit), fx.reset())
        }

    // --- Reset outside Unrecoverable ---

    @Test
    fun `reset in Locked is InvalidState with the right and with a wrong phrase and deletes nothing`() =
        runTest {
            val fx = lockedVault()

            assertEquals(invalid, fx.reset())
            assertEquals(invalid, fx.reset("nope"))

            assertEquals(locked, fx.vault.state.value)
            fx.assertIntact()
            assertTrue(fx.pinKey.present)
            assertTrue(fx.attemptsKey.present)
        }

    @Test
    fun `reset in Unlocked is InvalidState and the session keeps running`() =
        runTest {
            val fx = freshDevice()
            input(good).use { p -> input(good).use { c -> fx.vault.setup.create(p, c, true) } }
            assertEquals(VaultState.Unlocked, fx.vault.state.value)
            fx.events.clear()

            assertEquals(invalid, fx.reset())
            assertEquals(invalid, fx.reset("nope"))

            assertEquals(VaultState.Unlocked, fx.vault.state.value)
            assertTrue(fx.vault.sessions.current != null)
            assertTrue(fx.events.none { it.endsWith(".delete") })
            assertTrue(fx.keys.filesExist)
            assertTrue(fx.pinKey.present)
        }

    @Test
    fun `reset in NotCreated is InvalidState and deletes nothing`() =
        runTest {
            val fx = freshDevice()

            assertEquals(invalid, fx.reset())
            assertEquals(invalid, fx.reset("nope"))

            assertEquals(VaultState.NotCreated, fx.vault.state.value)
            assertTrue(fx.events.isEmpty())
        }

    @Test
    fun `reset in Initializing is InvalidState and touches nothing`() =
        runTest {
            val fx = VaultFixture(this, dir)

            assertEquals(invalid, fx.reset())

            assertEquals(VaultState.Initializing, fx.vault.state.value)
            assertEquals(0, fx.resourcesCalls)
            assertTrue(fx.events.isEmpty())
        }

    @Test
    fun `a failed load retry makes reset Storage and deletes nothing`() =
        runTest {
            val fx = VaultFixture(this, dir)
            fx.keys.filesExist = true
            fx.keys.readError = java.io.IOException("disk")
            fx.createDatabaseFiles()
            advanceUntilIdle()
            assertTrue(fx.vault.needsReload)

            assertEquals(io, fx.reset())

            fx.assertIntact()
        }

    // --- A failing erase step ---

    @Test
    fun `when vault keys survives the erase the state stays Unrecoverable, the result is Storage and a retry works`() =
        runTest {
            val fx = unrecoverable()
            fx.keys.deleteResult = io

            assertEquals(io, fx.reset())

            assertEquals(corrupted, fx.vault.state.value)
            assertTrue(fx.keys.filesExist)
            assertFalse(fx.vault.vaultMutex.isLocked)
            // The later steps still ran.
            assertFalse(fx.anyDatabaseFile)
            assertFalse(fx.attemptsKey.present)

            fx.keys.deleteResult = VaultResult.Success(Unit)
            assertEquals(VaultResult.Success(Unit), fx.reset())
            assertEquals(VaultState.NotCreated, fx.vault.state.value)
            fx.assertAllGone()
        }

    @Test
    fun `when only a later step fails the reset still succeeds and the next start finishes the cleanup`() =
        runTest {
            val fx = unrecoverable()
            fx.attemptsKey.deleteResult = io

            assertEquals(VaultResult.Success(Unit), fx.reset())

            assertEquals(VaultState.NotCreated, fx.vault.state.value)
            assertFalse(fx.keys.filesExist)
            assertFalse(fx.anyDatabaseFile)
            assertTrue(fx.attemptsKey.present, "the failed step left a leftover")

            fx.attemptsKey.deleteResult = VaultResult.Success(Unit)
            val next = restart(fx)

            assertEquals(VaultState.NotCreated, next.state.value)
            fx.assertAllGone()
        }

    @Test
    fun `a database that cannot be deleted does not stop the reset once vault keys is gone`() =
        runTest {
            val fx = unrecoverable()
            fx.databaseFile.delete()
            fx.walFile.delete()
            fx.shmFile.delete()
            fx.databaseFile.mkdirs()
            File(fx.databaseFile, "child").writeText("x")

            assertEquals(VaultResult.Success(Unit), fx.reset())

            assertEquals(VaultState.NotCreated, fx.vault.state.value)
            assertFalse(fx.keys.filesExist)
            assertFalse(fx.pinKey.present)
            assertFalse(fx.attemptsKey.present)
        }

    @Test
    fun `cancelling the caller in the middle of a reset does not stop the erase`() =
        runTest {
            val fx = unrecoverable()
            fx.keys.deleteDelayMs = 100
            val job = launch { fx.reset() }
            runCurrent()
            assertTrue(fx.vault.vaultMutex.isLocked)

            job.cancel()
            advanceUntilIdle()

            assertEquals(VaultState.NotCreated, fx.vault.state.value)
            assertEquals(listOf("keys.delete", "pin.delete", "attempts.delete"), fx.events)
            fx.assertAllGone()
            assertFalse(fx.vault.vaultMutex.isLocked)
        }

    // --- Interrupted wipe or reset, cleaned at the next start ---

    @Test
    fun `kill after vault keys is deleted - the database and both keys are cleaned at the next start`() =
        runTest {
            val fx = VaultFixture(this, dir)
            fx.createDatabaseFiles() // keys file gone, database and both Keystore keys left
            advanceUntilIdle()

            assertEquals(VaultState.NotCreated, fx.vault.state.value)
            fx.assertAllGone()
            assertFalse(fx.vault.needsReload)
        }

    @Test
    fun `kill after the database is deleted - both keys are cleaned at the next start`() =
        runTest {
            val fx = unrecoverable()
            fx.pinKey.onDelete = { throw ProcessKilled() }
            assertKilled { fx.reset() }
            assertFalse(fx.keys.filesExist)
            assertFalse(fx.anyDatabaseFile)
            assertTrue(fx.pinKey.present)
            assertTrue(fx.attemptsKey.present)
            fx.pinKey.onDelete = {}

            val next = restart(fx)

            assertEquals(VaultState.NotCreated, next.state.value)
            fx.assertAllGone()
            assertFalse(next.needsReload)
        }

    @Test
    fun `kill after the first Keystore alias is deleted - the other one is cleaned at the next start`() =
        runTest {
            val fx = unrecoverable()
            fx.attemptsKey.onDelete = { throw ProcessKilled() }
            assertKilled { fx.reset() }
            assertFalse(fx.pinKey.present)
            assertTrue(fx.attemptsKey.present)
            fx.attemptsKey.onDelete = {}

            val next = restart(fx)

            assertEquals(VaultState.NotCreated, next.state.value)
            fx.assertAllGone()
            assertFalse(next.needsReload)
        }

    @Test
    fun `after a cleaned interrupted wipe a new vault can be created`() =
        runTest {
            val fx = unrecoverable()
            fx.attemptsKey.onDelete = { throw ProcessKilled() }
            assertKilled { fx.reset() }
            fx.attemptsKey.onDelete = {}
            val next = restart(fx)

            val created = input(good).use { p -> input(good).use { c -> next.setup.create(p, c, true) } }

            assertEquals(VaultResult.Success(Unit), created)
            assertEquals(VaultState.Unlocked, next.state.value)
        }

    // --- The internal wipe_after_failures setter ---

    @Test
    fun `the setter works in Locked, re-seals the MAC and survives a restart as Locked`() =
        runTest {
            val fx = lockedVault()

            assertEquals(VaultResult.Success(Unit), fx.vault.setWipeAfterFailures(true))

            val stored = (fx.keys.load as KeysFileLoad.Valid).record
            assertTrue(stored.wipeAfterFailures)
            assertTrue(fx.macIsValid(stored))
            val next = restart(fx)
            // A broken MAC would show the maximum wait; a valid one shows a plain Locked.
            assertEquals(locked, next.state.value)

            assertEquals(VaultResult.Success(Unit), next.setWipeAfterFailures(false))
            assertFalse((fx.keys.load as KeysFileLoad.Valid).record.wipeAfterFailures)
            assertTrue(fx.macIsValid((fx.keys.load as KeysFileLoad.Valid).record))
        }

    @Test
    fun `the setter works in Unlocked`() =
        runTest {
            val fx = freshDevice()
            input(good).use { p -> input(good).use { c -> fx.vault.setup.create(p, c, true) } }

            assertEquals(VaultResult.Success(Unit), fx.vault.setWipeAfterFailures(true))

            val stored = (fx.keys.load as KeysFileLoad.Valid).record
            assertTrue(stored.wipeAfterFailures)
            assertTrue(fx.macIsValid(stored))
            assertEquals(VaultState.Unlocked, fx.vault.state.value)
            assertEquals(locked, restart(fx).state.value)
        }

    @Test
    fun `the setter in Initializing is InvalidState and touches nothing`() =
        runTest {
            val fx = VaultFixture(this, dir)

            assertEquals(invalid, fx.vault.setWipeAfterFailures(true))

            assertEquals(VaultState.Initializing, fx.vault.state.value)
            assertEquals(0, fx.resourcesCalls)
        }

    @Test
    fun `the setter in NotCreated is InvalidState and writes nothing`() =
        runTest {
            val fx = freshDevice()

            assertEquals(invalid, fx.vault.setWipeAfterFailures(true))

            assertTrue(fx.keys.written.isEmpty())
        }

    @Test
    fun `the setter in Unrecoverable is InvalidState and writes nothing`() =
        runTest {
            val fx = unrecoverable()

            assertEquals(invalid, fx.vault.setWipeAfterFailures(true))

            assertTrue(fx.keys.written.isEmpty())
            fx.assertIntact()
        }

    @Test
    fun `a failed write is returned and leaves the option unchanged`() =
        runTest {
            val fx = lockedVault()
            fx.keys.writeResult = io

            assertEquals(io, fx.vault.setWipeAfterFailures(true))

            assertFalse((fx.keys.load as KeysFileLoad.Valid).record.wipeAfterFailures)
            assertFalse(fx.vault.vaultMutex.isLocked)
        }
}
