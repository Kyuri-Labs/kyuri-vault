package com.kyuri.vault.internal

import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.keys.AttemptsMac
import com.kyuri.vault.internal.keys.KeysRecordHolder
import com.kyuri.vault.internal.keys.sampleRecord
import com.kyuri.vault.internal.storage.VaultFiles
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class VaultEraserTest {
    @TempDir
    lateinit var dir: File

    private fun TestScope.fixture() = VaultFixture(this, dir, startVault = false)

    private fun VaultFixture.eraser(): VaultEraser =
        VaultEraser(
            keys,
            VaultFiles(databaseFile, dispatchers),
            pinKey,
            attemptsKey,
            KeysRecordHolder(keys, AttemptsMac(attemptsKey)).also { holder = it },
        )

    private var holder: KeysRecordHolder? = null

    @Test
    fun `erases in the D9 order the keys file, then the database, then both Keystore keys`() =
        runTest {
            val fx = fixture()
            fx.createDatabaseFiles()
            fx.keys.stored(sampleRecord())
            var databaseAtKeysDelete: Boolean? = null
            var keysAtPinDelete: Boolean? = null
            var databaseAtPinDelete: Boolean? = null
            fx.keys.onDelete = { databaseAtKeysDelete = fx.anyDatabaseFile }
            fx.pinKey.onDelete = {
                keysAtPinDelete = fx.keys.filesExist
                databaseAtPinDelete = fx.anyDatabaseFile
            }

            assertEquals(VaultResult.Success(Unit), fx.eraser().erase())

            assertEquals(listOf("keys.delete", "pin.delete", "attempts.delete"), fx.events)
            assertEquals(true, databaseAtKeysDelete, "the database is still there when the keys file goes")
            assertEquals(false, keysAtPinDelete)
            assertEquals(false, databaseAtPinDelete)
            assertFalse(fx.anyDatabaseFile)
            assertFalse(fx.pinKey.present)
            assertFalse(fx.attemptsKey.present)
        }

    @Test
    fun `a failing step does not stop the later ones and the first failure is returned`() =
        runTest {
            val fx = fixture()
            fx.createDatabaseFiles()
            fx.keys.deleteResult = StorageIo

            assertEquals(StorageIo, fx.eraser().erase())

            assertFalse(fx.anyDatabaseFile)
            assertFalse(fx.pinKey.present)
            assertFalse(fx.attemptsKey.present)
        }

    @Test
    fun `an exception in a step is an I-O failure and the later steps still run`() =
        runTest {
            val fx = fixture()
            fx.pinKey.onDelete = { error("boom") }

            assertEquals(StorageIo, fx.eraser().erase())

            assertFalse(fx.attemptsKey.present)
        }

    @Test
    fun `erasing an empty device succeeds`() =
        runTest {
            val fx = fixture()

            assertEquals(VaultResult.Success(Unit), fx.eraser().erase())
        }

    @Test
    fun `drops the in-memory record first`() =
        runTest {
            val fx = fixture()
            val eraser = fx.eraser()
            holder!!.adopt(sampleRecord())

            eraser.erase()

            assertEquals(null, holder!!.current)
        }

    @Test
    fun `cannot be cancelled once started`() =
        runTest {
            val fx = fixture()
            fx.createDatabaseFiles()
            fx.keys.deleteDelayMs = 100
            val eraser = fx.eraser()

            val job = launch { eraser.erase() }
            runCurrent()
            job.cancel()
            advanceUntilIdle()

            assertEquals(listOf("keys.delete", "pin.delete", "attempts.delete"), fx.events)
            assertFalse(fx.anyDatabaseFile)
        }

    @Test
    fun `waits for the storage close after the keys file and before it deletes the database files`() =
        runTest {
            val fx = fixture()
            fx.createDatabaseFiles()
            val closed = CompletableDeferred<Unit>()
            val eraser =
                VaultEraser(
                    fx.keys,
                    VaultFiles(fx.databaseFile, fx.dispatchers),
                    fx.pinKey,
                    fx.attemptsKey,
                    KeysRecordHolder(fx.keys, AttemptsMac(fx.attemptsKey)),
                    awaitStorageClosed = {
                        fx.events += "storage.await"
                        closed.await()
                    },
                )

            val erase = async { eraser.erase() }
            runCurrent()

            assertTrue(fx.anyDatabaseFile, "the database stays while the storage is open")
            assertEquals(listOf("keys.delete", "storage.await"), fx.events)

            closed.complete(Unit)
            runCurrent()

            assertEquals(VaultResult.Success(Unit), erase.await())
            assertFalse(fx.anyDatabaseFile)
            assertEquals(listOf("keys.delete", "storage.await", "pin.delete", "attempts.delete"), fx.events)
        }
}
