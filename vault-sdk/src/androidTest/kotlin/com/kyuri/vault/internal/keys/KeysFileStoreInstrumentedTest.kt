package com.kyuri.vault.internal.keys

import android.util.AtomicFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.policy.AutoLockTimeout
import com.kyuri.vault.policy.ClipboardTimeout
import com.kyuri.vault.policy.KdfParams
import com.kyuri.vault.policy.SecurityPolicy
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID

/** `vault.keys` on a real file system with the platform `AtomicFile` (design D2, spec "Durable key file"). */
@RunWith(AndroidJUnit4::class)
class KeysFileStoreInstrumentedTest {
    private val limits = KeysFileLimits.from(SecurityPolicy.DEFAULT)
    private lateinit var directory: File
    private lateinit var keysFile: File
    private lateinit var prevFile: File

    @Before
    fun setUp() {
        val cacheDir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        directory = File(cacheDir, "keys-${UUID.randomUUID()}")
        check(directory.mkdirs())
        keysFile = File(directory, "vault.keys")
        prevFile = File(directory, "vault.keys.prev")
    }

    @After
    fun tearDown() {
        directory.setWritable(true)
        directory.deleteRecursively()
    }

    private fun store(beforeCommit: () -> Unit = {}) =
        KeysFileStore(keysFile, limits, VaultDispatchers.Platform, beforeCommit)

    private fun record(attempts: Int): KeysFileRecord =
        KeysFileRecord(
            kdfSalt = ByteArray(16) { (it + 1).toByte() },
            kdf = KdfParams.DEFAULT,
            vkWrappedByPin = ByteArray(61) { (it + 7).toByte() },
            vkWrappedByBiometric = null,
            failedAttempts = attempts,
            lockoutRemainingMs = 0,
            lockoutStep = 0,
            wipeAfterFailures = false,
            autoLock = AutoLockTimeout.MINUTE_1,
            clipboardTimeout = ClipboardTimeout.SECONDS_30,
            createdAtMs = 1_700_000_000_000,
            attemptsMac = ByteArray(32) { 3 },
        )

    private fun write(store: KeysFileStore, attempts: Int) = runBlocking { store.write(record(attempts)) }

    private fun load(store: KeysFileStore = store()) = runBlocking { store.read() }

    private fun assertValid(load: KeysFileLoad, attempts: Int, fromRecoveryCopy: Boolean) {
        assertTrue("expected Valid but was $load", load is KeysFileLoad.Valid)
        load as KeysFileLoad.Valid
        assertEquals(record(attempts), load.record)
        assertEquals(fromRecoveryCopy, load.fromRecoveryCopy)
    }

    private fun corrupt(file: File) = file.writeBytes(ByteArray(156) { 0x55 })

    private val unexpectedFiles: List<String>
        get() = directory.list().orEmpty().filter { it != "vault.keys" && it != "vault.keys.prev" }

    // --- Basic read and write ---

    @Test
    fun noFilesGivesAbsent() {
        assertEquals(KeysFileLoad.Absent, load())
        assertFalse(runBlocking { store().anyFileExists() })
    }

    @Test
    fun aWrittenRecordReadsBackAndTheFileIs156Bytes() {
        assertEquals(VaultResult.Success(Unit), write(store(), 3))
        assertEquals(156L, keysFile.length())
        assertValid(load(), 3, fromRecoveryCopy = false)
        assertTrue(runBlocking { store().anyFileExists() })
        assertEquals(emptyList<String>(), unexpectedFiles)
    }

    @Test
    fun theFirstWriteHasNoRecoveryCopyAndTheSecondKeepsTheFirst() {
        val store = store()
        write(store, 1)
        assertFalse(prevFile.exists())
        write(store, 2)
        assertTrue(prevFile.exists())
        assertEquals(KeysFileCodec.serialize(record(1), limits).toList(), prevFile.readBytes().toList())
        assertValid(load(), 2, fromRecoveryCopy = false)
        assertEquals(emptyList<String>(), unexpectedFiles)
    }

    // --- Interrupted write ---

    @Test
    fun aWriteFailedAfterStartWriteLeavesTheOldContent() {
        val good = store()
        write(good, 1)
        write(good, 2)
        val failing = store { throw IOException("simulated") }
        assertEquals(VaultResult.Failure(VaultError.Storage(StorageProblem.IO)), write(failing, 3))
        assertValid(load(), 2, fromRecoveryCopy = false)
        assertEquals(emptyList<String>(), unexpectedFiles)
    }

    @Test
    fun aFirstWriteThatFailsLeavesNoVaultFile() {
        val failing = store { throw IOException("simulated") }
        assertEquals(VaultResult.Failure(VaultError.Storage(StorageProblem.IO)), write(failing, 1))
        assertEquals(KeysFileLoad.Absent, load())
        assertFalse(keysFile.exists())
        assertEquals(emptyList<String>(), unexpectedFiles)
    }

    @Test
    fun aProcessKilledMidWriteLeavesTheCommittedContent() {
        write(store(), 4)
        // What a dying process leaves behind: the platform writer started, part of the bytes written, no commit.
        val abandoned = AtomicFile(keysFile)
        val stream = abandoned.startWrite()
        stream.write(ByteArray(40) { 9 })
        stream.flush()
        assertValid(load(), 4, fromRecoveryCopy = false)
        // The next write goes through and the leftover temporary file does not break it.
        stream.close()
        assertEquals(VaultResult.Success(Unit), write(store(), 5))
        assertValid(load(), 5, fromRecoveryCopy = false)
    }

    @Test
    fun aProcessKilledAfterTheLegacyBackupRenameStillReadsTheCommittedContent() {
        // The API 30 writer renames vault.keys to vault.keys.bak before writing; a death right after the rename
        // leaves only the backup. Every API level's AtomicFile.openRead restores it.
        write(store(), 4)
        assertTrue(keysFile.renameTo(File(directory, "vault.keys.bak")))
        assertTrue(runBlocking { store().anyFileExists() })
        assertValid(load(), 4, fromRecoveryCopy = false)
        assertEquals(emptyList<String>(), unexpectedFiles)
    }

    @Test
    fun anUnwritableDirectoryFailsTheWriteAndKeepsTheOldContent() {
        val store = store()
        write(store, 1)
        assertTrue(directory.setWritable(false))
        try {
            assertEquals(VaultResult.Failure(VaultError.Storage(StorageProblem.IO)), write(store, 2))
        } finally {
            directory.setWritable(true)
        }
        assertValid(load(), 1, fromRecoveryCopy = false)
    }

    // --- Recovery copy ---

    @Test
    fun aCorruptedCurrentFileLoadsFromTheRecoveryCopy() {
        val store = store()
        write(store, 1)
        write(store, 2)
        corrupt(keysFile)
        assertValid(load(), 1, fromRecoveryCopy = true)
    }

    @Test
    fun aTruncatedCurrentFileLoadsFromTheRecoveryCopy() {
        val store = store()
        write(store, 1)
        write(store, 2)
        keysFile.writeBytes(keysFile.readBytes().copyOf(100))
        assertValid(load(), 1, fromRecoveryCopy = true)
    }

    @Test
    fun aMissingCurrentFileLoadsFromTheRecoveryCopy() {
        val store = store()
        write(store, 1)
        write(store, 2)
        assertTrue(keysFile.delete())
        assertValid(load(), 1, fromRecoveryCopy = true)
    }

    @Test
    fun writingAfterARecoveryDoesNotReplaceTheGoodCopyWithTheCorruptFile() {
        val store = store()
        write(store, 1)
        write(store, 2)
        corrupt(keysFile)
        write(store, 3)
        assertValid(load(), 3, fromRecoveryCopy = false)
        assertEquals(KeysFileCodec.serialize(record(1), limits).toList(), prevFile.readBytes().toList())
    }

    @Test
    fun bothFilesUnreadableGivesUnreadable() {
        val store = store()
        write(store, 1)
        write(store, 2)
        corrupt(keysFile)
        corrupt(prevFile)
        assertEquals(KeysFileLoad.Unreadable, load())
    }

    @Test
    fun aCorruptCurrentFileWithoutACopyGivesUnreadable() {
        write(store(), 1)
        corrupt(keysFile)
        assertEquals(KeysFileLoad.Unreadable, load())
    }

    @Test
    fun aMissingCurrentFileWithACorruptCopyGivesUnreadable() {
        corrupt(prevFile)
        assertEquals(KeysFileLoad.Unreadable, load())
    }

    @Test
    fun aMissingCurrentFileWithoutACopyGivesAbsent() {
        write(store(), 1)
        assertTrue(keysFile.delete())
        assertEquals(KeysFileLoad.Absent, load())
    }

    // --- Bounded read ---

    @Test
    fun aFileAbove512BytesIsUnreadableAndAHugeOneIsNeverLoaded() {
        keysFile.writeBytes(ByteArray(513))
        assertEquals(KeysFileLoad.Unreadable, load())
        // A sparse 2 GiB file: loading it whole would run out of memory, so a quick answer proves it was not read.
        RandomAccessFile(keysFile, "rw").use { it.setLength(2L * 1024 * 1024 * 1024) }
        assertEquals(KeysFileLoad.Unreadable, load())
    }

    @Test
    fun aHugeCurrentFileFallsBackToAValidRecoveryCopy() {
        val store = store()
        write(store, 1)
        write(store, 2)
        RandomAccessFile(keysFile, "rw").use { it.setLength(1024L * 1024 * 1024) }
        assertValid(load(), 1, fromRecoveryCopy = true)
    }

    // --- Delete ---

    @Test
    fun deleteRemovesBothFilesAndIsIdempotent() {
        val store = store()
        write(store, 1)
        write(store, 2)
        assertEquals(VaultResult.Success(Unit), runBlocking { store.delete() })
        assertFalse(keysFile.exists())
        assertFalse(prevFile.exists())
        assertFalse(runBlocking { store.anyFileExists() })
        assertEquals(VaultResult.Success(Unit), runBlocking { store.delete() })
        assertEquals(KeysFileLoad.Absent, load())
    }
}
