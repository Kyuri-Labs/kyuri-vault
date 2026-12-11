package com.kyuri.vault.internal.storage

import android.content.Context
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.SessionHost
import com.kyuri.vault.internal.concurrency.VaultClock
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.internal.crypto.Argon2Kdf
import com.kyuri.vault.internal.crypto.KeyHierarchy
import com.kyuri.vault.internal.keystore.DeviceSecretProvider
import com.kyuri.vault.internal.keystore.KeystoreOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * `SessionStorage` over the real Room and `sqlcipher-android` (change `entries-core`, design D2): the lock closes the
 * database and zeroes the key, the deadline closes it with a busy connection, the file is encrypted, and the open
 * errors are typed.
 */
@RunWith(AndroidJUnit4::class)
class SessionStorageInstrumentedTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val dispatchers = VaultDispatchers.Platform
    private lateinit var file: File
    private lateinit var scope: CoroutineScope
    private val rawKeys = mutableListOf<ByteArray>()
    private val vaultKey = ByteArray(32) { (it * 3 + 1).toByte() }

    private val hierarchy =
        KeyHierarchy(
            Argon2Kdf(dispatchers),
            object : DeviceSecretProvider {
                override suspend fun compute(salt: ByteArray): KeystoreOutcome<ByteArray> = error("unused")
            },
        )

    @Before
    fun setUp() {
        file = File(context.cacheDir, "session-storage-test.db")
        deleteFiles()
        scope = CoroutineScope(SupervisorJob())
    }

    @After
    fun tearDown() {
        scope.cancel()
        deleteFiles()
    }

    private fun deleteFiles() {
        for (suffix in listOf("", "-journal", "-wal", "-shm")) File(file.path + suffix).delete()
    }

    /** A host whose sessions open the real database and remember the raw key arrays handed to SQLCipher. */
    private fun host(key: ByteArray = vaultKey): Pair<SessionHost, () -> Any> {
        val real = RoomDatabaseOpener(context, file, dispatchers)
        val host =
            SessionHost(scope) { job, keyHolder ->
                SessionStorage(
                    sessionJob = job,
                    keyHolder = keyHolder,
                    hierarchy = { hierarchy },
                    opener = { raw -> real.open(raw).also { rawKeys += raw } },
                    scope = scope,
                    dispatchers = dispatchers,
                    clock = VaultClock.System,
                )
            }
        return host to { host.start(key.copyOf()) }
    }

    private fun rowIds(key: ByteArray): List<String> {
        val raw = RawDatabaseKey.from(hierarchy.deriveDbKey(key))
        val database = buildVaultDatabase(context, file, SupportOpenHelperFactory(raw), dispatchers)
        try {
            val ids = mutableListOf<String>()
            database.openHelper.writableDatabase.query("SELECT id FROM entries").use {
                while (it.moveToNext()) ids += it.getString(0)
            }
            return ids
        } finally {
            database.close()
            raw.fill(0)
        }
    }

    private val insertRow = "INSERT INTO entries(id, type, name, created_at, updated_at) VALUES('a','LOGIN','n',1,1)"

    @Test
    fun theCreatedFileDoesNotStartWithTheSqliteHeaderAndALockClosesItAndZeroesTheKey() = runBlocking {
        val (sessions, start) = host()
        start()
        val session = sessions.current!!

        val created = session.storage.withStorage {
            it.database.openHelper.writableDatabase.execSQL(insertRow)
            VaultResult.Success(Unit)
        }
        assertEquals(VaultResult.Success(Unit), created)
        val raw = rawKeys.single()
        assertFalse("the key is live while the database is open", raw.all { it == 0.toByte() })

        sessions.lock { }
        withTimeout(5.seconds) { sessions.awaitStorageClosed() }

        assertTrue("Memory cleared: the raw database key is zeroed after the close", raw.all { it == 0.toByte() })
        val header = ByteArray(16).also { file.inputStream().use { input -> input.read(it) } }
        assertFalse(
            "the file starts with the plain SQLite header",
            String(header, Charsets.ISO_8859_1) == "SQLite format 3\u0000",
        )
        assertEquals(listOf("a"), rowIds(vaultKey))
        assertEquals(
            VaultResult.Failure(VaultError.Locked),
            session.storage.withStorage { VaultResult.Success(Unit) },
        )
    }

    @Test
    fun aHungWriteIsClosedAtTheDeadlineLeavesNoRowAndReturnsLockedWhenItUnblocks() = runBlocking {
        val (sessions, start) = host()
        start()
        val session = sessions.current!!
        val inTransaction = CountDownLatch(1)
        val release = CountDownLatch(1)

        val write =
            async(dispatchers.default) {
                session.storage.withStorage {
                    val database = it.database.openHelper.writableDatabase
                    database.beginTransaction()
                    try {
                        database.execSQL(insertRow)
                        inTransaction.countDown()
                        // Blocks the thread and ignores cancellation, like a stuck query.
                        withContext(NonCancellable) { release.await(30, TimeUnit.SECONDS) }
                        database.setTransactionSuccessful()
                    } finally {
                        database.endTransaction()
                    }
                    VaultResult.Success(Unit)
                }
            }
        assertTrue(inTransaction.await(10, TimeUnit.SECONDS))
        val raw = rawKeys.single()

        val before = TimeSource.Monotonic.markNow()
        sessions.lock { }
        withTimeout(10.seconds) { sessions.awaitStorageClosed() }
        val waited = before.elapsedNow()

        assertTrue("closed before the deadline: $waited", waited >= SessionStorage.CLOSE_DEADLINE - 100.milliseconds)
        assertTrue("closed far after the deadline: $waited", waited < 8.seconds)
        assertTrue("the key is zeroed at the deadline", raw.all { it == 0.toByte() })
        assertFalse("the operation is still hung", write.isCompleted)

        release.countDown()
        val result = withTimeout(10.seconds) { write.await() }

        assertEquals(VaultResult.Failure(VaultError.Locked), result)
        assertEquals("the uncommitted row did not survive", emptyList<String>(), rowIds(vaultKey))
    }

    @Test
    fun aDatabaseCreatedWithAnotherVaultKeyFailsToOpenAsADatabaseError() = runBlocking {
        val (first, startFirst) = host()
        startFirst()
        first.current!!.storage.withStorage { VaultResult.Success(Unit) }
        first.lock { }
        withTimeout(5.seconds) { first.awaitStorageClosed() }

        val (second, startSecond) = host(ByteArray(32) { (it + 90).toByte() })
        startSecond()
        val result = second.current!!.storage.withStorage { VaultResult.Success(Unit) }

        assertEquals(VaultResult.Failure(VaultError.Storage(StorageProblem.DATABASE)), result)
        assertTrue("the raw key of the failed open is zeroed", rawKeys.last().all { it == 0.toByte() })
        second.lock { }
        withTimeout(5.seconds) { second.awaitStorageClosed() }
    }

    @Test
    fun aFullDiskIsDiskFullAndAnyOtherSqliteErrorIsDatabase() {
        assertEquals(VaultError.Storage(StorageProblem.DISK_FULL), storageErrorOf(SQLiteFullException("secret path")))
        assertEquals(VaultError.Storage(StorageProblem.DATABASE), storageErrorOf(SQLiteException("secret path")))
    }

    @Test
    @Suppress("SuspendFunSwallowedCancellation") // runCatching only inspects the exception of the key check
    fun theRoomOpenerRejectsAKeyOfTheWrongLength() = runBlocking {
        val opener = RoomDatabaseOpener(context, file, dispatchers)
        val outcome = runCatching { opener.open(ByteArray(32)) }

        assertTrue(outcome.exceptionOrNull() is IllegalArgumentException)
        assertFalse("nothing was created", file.exists())
    }

    @Test
    fun aSqliteExceptionInTheOperationIsAStorageErrorWithoutTheMessage() = runBlocking {
        val (sessions, start) = host()
        start()

        val result = sessions.current!!.storage.withStorage<Unit> { throw SQLiteFullException("private detail") }

        assertEquals(VaultResult.Failure(VaultError.Storage(StorageProblem.DISK_FULL)), result)
        sessions.lock { }
        withTimeout(5.seconds) { sessions.awaitStorageClosed() }
    }
}
