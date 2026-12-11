package com.kyuri.vault.internal.storage

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * The spike of design D2 ("Close deadline"): closing a Room database over `sqlcipher-android` while another thread
 * holds a connection inside an open write transaction. The close deadline of `SessionStorage` relies on these
 * behaviors, so they are pinned here on the real library.
 *
 * Thread A opens a transaction, inserts a row and waits on a latch; thread B closes the database.
 */
@RunWith(AndroidJUnit4::class)
class CloseWithBusyConnectionInstrumentedTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var file: File

    private fun dbKey() = ByteArray(32) { (it * 5 + 1).toByte() }

    @Before
    fun setUp() {
        System.loadLibrary("sqlcipher")
        file = File(context.cacheDir, "busy-close-test.db")
        deleteFiles()
    }

    @After
    fun tearDown() = deleteFiles()

    private fun deleteFiles() {
        for (suffix in listOf("", "-journal", "-wal", "-shm")) File(file.path + suffix).delete()
    }

    private fun buildDatabase(rawKey: ByteArray) =
        buildVaultDatabase(context, file, SupportOpenHelperFactory(rawKey), VaultDispatchers.Platform)

    private fun committedRows(): List<Long> {
        val rawKey = RawDatabaseKey.from(dbKey())
        val database = buildDatabase(rawKey)
        try {
            val sqlite = database.openHelper.writableDatabase
            val ids = mutableListOf<Long>()
            sqlite.query("SELECT created_at FROM entries ORDER BY created_at").use {
                while (it.moveToNext()) ids += it.getLong(0)
            }
            return ids
        } finally {
            database.close()
            rawKey.fill(0)
        }
    }

    private class Held(val holder: Thread, val release: CountDownLatch, val inTransaction: CountDownLatch) {
        val outcome = AtomicReference<Throwable?>(null)
        val finished = CountDownLatch(1)
    }

    /** Starts thread A: a write transaction with one inserted row, held open until [Held.release] opens. */
    private fun holdTransaction(sqlite: SupportSQLiteDatabase, commitAfterRelease: Boolean): Held {
        val release = CountDownLatch(1)
        val inTransaction = CountDownLatch(1)
        lateinit var held: Held
        val thread = Thread {
            try {
                sqlite.beginTransaction()
                try {
                    sqlite.execSQL(
                        "INSERT INTO entries(id, type, name, created_at, updated_at) VALUES('a','LOGIN','n',7,7)",
                    )
                    inTransaction.countDown()
                    release.await()
                    if (commitAfterRelease) sqlite.setTransactionSuccessful()
                } finally {
                    sqlite.endTransaction()
                }
            } catch (e: Throwable) {
                held.outcome.set(e)
            } finally {
                held.finished.countDown()
            }
        }
        held = Held(thread, release, inTransaction)
        thread.start()
        assertTrue(inTransaction.await(10, TimeUnit.SECONDS))
        return held
    }

    @Test
    fun closeWithABusyWriteConnectionNeitherThrowsNorBlocksAndTheTransactionRollsBack() {
        val rawKey = RawDatabaseKey.from(dbKey())
        val database = buildDatabase(rawKey)
        val sqlite = database.openHelper.writableDatabase
        val held = holdTransaction(sqlite, commitAfterRelease = false)

        // Thread B: the close.
        val closeFailure = AtomicReference<Throwable?>(null)
        val closed = CountDownLatch(1)
        Thread {
            try {
                database.close()
            } catch (e: Throwable) {
                closeFailure.set(e)
            } finally {
                closed.countDown()
            }
        }.start()
        assertTrue("close blocked while a connection was busy", closed.await(5, TimeUnit.SECONDS))
        assertNull("close threw", closeFailure.get())

        // The key is zeroed at the deadline while A still holds its connection.
        rawKey.fill(0)

        // No new connection can be opened through the closed instance.
        val reopenAttempt = runCatching { database.openHelper.writableDatabase.query("SELECT 1").close() }
        assertTrue("a new connection opened through the closed instance", reopenAttempt.isFailure)
        val roomAttempt = runCatching { database.openHelper.readableDatabase.query("SELECT 1").close() }
        assertTrue("a read connection opened through the closed instance", roomAttempt.isFailure)

        held.release.countDown()
        assertTrue(held.finished.await(10, TimeUnit.SECONDS))
        assertFalse("the database is still open", sqlite.isOpen)

        assertEquals("the uncommitted row survived", emptyList<Long>(), committedRows())
    }

    @Test
    fun aCommitAttemptedAfterTheCloseIsObserved() {
        // Not a requirement: documents what a hung operation that unblocks and commits does after the close.
        val rawKey = RawDatabaseKey.from(dbKey())
        val database = buildDatabase(rawKey)
        val sqlite = database.openHelper.writableDatabase
        val held = holdTransaction(sqlite, commitAfterRelease = true)
        database.close()
        rawKey.fill(0)
        held.release.countDown()
        assertTrue(held.finished.await(10, TimeUnit.SECONDS))
        println("SPIKE commit-after-close outcome=${held.outcome.get()} rows=${committedRows()}")
    }
}
