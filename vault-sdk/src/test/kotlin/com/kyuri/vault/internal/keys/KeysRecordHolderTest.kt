package com.kyuri.vault.internal.keys

import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.FakeKeysStorage
import com.kyuri.vault.internal.FakeMacKey
import com.kyuri.vault.internal.StorageIo
import com.kyuri.vault.internal.keystore.KeystoreOutcome
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class KeysRecordHolderTest {
    private val events = mutableListOf<String>()
    private val storage = FakeKeysStorage(events)
    private val key = FakeMacKey(events, "attempts")
    private val mac = AttemptsMac(key)
    private val holder = KeysRecordHolder(storage, mac)

    @Test
    fun `no record loaded means update fails and writes nothing`() =
        runTest {
            assertEquals(StorageIo, holder.update { it.copy(failedAttempts = 1) })
            assertTrue(storage.written.isEmpty())
            assertNull(holder.current)
        }

    @Test
    fun `update seals the MAC, writes and keeps the new record`() =
        runTest {
            holder.adopt(sampleRecord())

            assertEquals(VaultResult.Success(Unit), holder.update { it.copy(failedAttempts = 3) })

            val written = storage.written.single()
            assertEquals(3, written.failedAttempts)
            assertTrue((mac.verify(written) as KeystoreOutcome.Success).value)
            assertEquals(written, holder.current)
        }

    @Test
    fun `a transform that returns null writes nothing`() =
        runTest {
            val record = sampleRecord()
            holder.adopt(record)

            assertEquals(VaultResult.Success(Unit), holder.update { null })

            assertTrue(storage.written.isEmpty())
            assertEquals(record, holder.current)
        }

    @Test
    fun `a failed write leaves the previous record in memory`() =
        runTest {
            val record = sampleRecord()
            holder.adopt(record)
            storage.writeResult = StorageIo

            assertEquals(StorageIo, holder.update { it.copy(failedAttempts = 9) })

            assertEquals(record, holder.current)
        }

    @Test
    fun `a Keystore failure while sealing is returned and nothing is written`() =
        runTest {
            holder.adopt(sampleRecord())
            key.computeFailure = KeystoreOutcome.DeviceLocked

            assertEquals(VaultResult.Failure(VaultError.Locked), holder.update { it.copy(failedAttempts = 9) })

            assertTrue(storage.written.isEmpty())
        }

    @Test
    fun `clear makes later updates fail so a late checkpoint cannot resurrect the file`() =
        runTest {
            holder.adopt(sampleRecord())
            holder.clear()

            assertEquals(StorageIo, holder.update { it.copy(lockoutRemainingMs = 0) })

            assertTrue(storage.written.isEmpty())
        }

    @Test
    fun `concurrent updates are serialized and none is lost`() =
        runTest {
            holder.adopt(sampleRecord().copy(failedAttempts = 0))
            storage.writeDelayMs = 100

            repeat(5) { launch { holder.update { it.copy(failedAttempts = it.failedAttempts + 1) } } }
            advanceUntilIdle()

            assertEquals(5, holder.current?.failedAttempts)
            assertEquals(listOf(1, 2, 3, 4, 5), storage.written.map { it.failedAttempts })
        }
}
