package com.kyuri.vault.internal.storage

import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.Bundle
import android.util.Log
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.measureTime

/** The database key form and its use with SQLCipher (design D8). The schema is created by the test, without Room. */
@RunWith(AndroidJUnit4::class)
class SqlCipherInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private val factory = SqlCipherFactory(VaultDispatchers.Platform)
    private lateinit var file: File

    private fun dbKey() = ByteArray(32) { (it * 7 + 3).toByte() }
    private fun otherDbKey() = ByteArray(32) { (it * 7 + 4).toByte() }

    @Before
    fun setUp() {
        file = File(context.cacheDir, "sqlcipher-test.db")
        deleteDatabaseFiles()
    }

    @After
    fun tearDown() = deleteDatabaseFiles()

    private fun deleteDatabaseFiles() {
        for (suffix in listOf("", "-journal", "-wal", "-shm")) File(file.path + suffix).delete()
    }

    /** One table, created by the test. */
    private val schema = object : SupportSQLiteOpenHelper.Callback(1) {
        override fun onCreate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY, body TEXT NOT NULL)")
        }

        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    private fun open(rawKey: ByteArray): VaultResult<EncryptedDatabase> =
        runBlocking { factory.open(context, file, rawKey, schema) }

    private fun createDatabaseWithOneRow(): ByteArray {
        val rawKey = RawDatabaseKey.from(dbKey())
        val database = (open(rawKey) as VaultResult.Success).value
        database.database.execSQL("INSERT INTO notes (id, body) VALUES (1, 'hello vault')")
        database.close()
        return rawKey
    }

    private fun hexOfKey(key: ByteArray) = key.joinToString("") { "%02x".format(it) }

    // --- Database key form ---

    @Test
    fun rawKeyIsAcceptedOnASeparateConnectionKeyedWithPragmaKey() {
        createDatabaseWithOneRow()
        // Separate connection, opened without a key and then keyed with PRAGMA key = "x'<hex>'".
        val connection = SQLiteDatabase.openDatabase(file.path, ByteArray(0), null, SQLiteDatabase.OPEN_READONLY, null)
        try {
            connection.query("PRAGMA key = \"x'${hexOfKey(dbKey())}'\"").close()
            connection.query("SELECT body FROM notes WHERE id = 1").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("hello vault", cursor.getString(0))
            }
        } finally {
            connection.close()
        }
    }

    @Test
    fun theSameBytesAsAPassphraseAreRejected() {
        createDatabaseWithOneRow()
        val helper = SupportOpenHelperFactory(dbKey()).create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(file.path).callback(schema).build(),
        )
        try {
            helper.writableDatabase.query("SELECT count(*) FROM notes").close()
            fail("the 32 key bytes used as a passphrase must not open a database created with the raw key")
        } catch (_: SQLiteException) {
            // expected: file is not a database
        } finally {
            helper.close()
        }
    }

    @Test
    fun aWrongKeyFailsWithStorageDatabaseAndZeroesTheKey() {
        createDatabaseWithOneRow()
        val wrongKey = RawDatabaseKey.from(otherDbKey())
        val result = open(wrongKey)
        assertEquals(VaultResult.Failure(VaultError.Storage(StorageProblem.DATABASE)), result)
        assertTrue("the failed open must zero the key it took over", wrongKey.all { it == 0.toByte() })
    }

    @Test
    fun theKeyIsZeroedAfterTheDatabaseIsClosedAndNotBefore() {
        val rawKey = RawDatabaseKey.from(dbKey())
        val database = (open(rawKey) as VaultResult.Success).value
        assertTrue("the key must stay available while the database is open", rawKey.any { it != 0.toByte() })
        database.database.execSQL("INSERT INTO notes (id, body) VALUES (1, 'x')")
        database.close()
        assertArrayEquals(ByteArray(RawDatabaseKey.ENCODED_LENGTH), rawKey)
    }

    @Test
    fun reopeningWithTheSameKeyReadsTheData() {
        createDatabaseWithOneRow()
        val rawKey = RawDatabaseKey.from(dbKey())
        val database = (open(rawKey) as VaultResult.Success).value
        database.database.query("SELECT body FROM notes WHERE id = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("hello vault", cursor.getString(0))
        }
        database.close()
    }

    @Test
    fun theDatabaseFileDoesNotContainThePlaintext() {
        createDatabaseWithOneRow()
        assertTrue(file.length() > 0)
        val text = String(file.readBytes(), Charsets.ISO_8859_1)
        assertTrue(!text.contains("hello vault") && !text.contains("SQLite format 3"))
    }

    @Test
    fun aRawKeyOfTheWrongLengthIsAProgrammingError() {
        try {
            open(ByteArray(32))
            fail("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    // --- Open time against RNF-18 ---

    @Test
    fun openTimeIsRecordedForRnf18() {
        createDatabaseWithOneRow() // the first open of the process also loads the native library
        val samples = (1..5).map {
            val rawKey = RawDatabaseKey.from(dbKey())
            lateinit var database: EncryptedDatabase
            val elapsed = measureTime {
                database = (open(rawKey) as VaultResult.Success).value
                database.database.query("SELECT count(*) FROM notes").close()
            }
            database.close()
            elapsed.inWholeMicroseconds / 1000.0
        }
        val median = samples.sorted()[samples.size / 2]
        val report = "RNF-18 DB open time (raw key, open + first query): samples ms = $samples, median ms = $median; " +
            "PIN unlock budget 1500 ms"
        Log.i("KyuriVaultRNF18", report)
        instrumentation.sendStatus(0, Bundle().apply { putString("stream", "\n$report\n") })
        assertTrue("opening with a raw key must stay far below the 1.5 s PIN unlock budget: $report", median < 500.0)
    }
}
