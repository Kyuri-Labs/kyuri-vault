package com.kyuri.vault.internal.storage

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteException
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Schema version 1 of the vault database (change `entries-core`, design D3 and D4): a fresh database matches the
 * exported schema, has every constraint trigger and the pragmas, rejects one invalid row per rule, and cascades.
 */
@RunWith(AndroidJUnit4::class)
class VaultSchemaInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private lateinit var file: File
    private lateinit var rawKey: ByteArray
    private val open = mutableListOf<VaultDatabase>()

    @Before
    fun setUp() {
        System.loadLibrary("sqlcipher")
        file = File(context.cacheDir, "vault-schema-test.db")
        deleteFiles()
        rawKey = RawDatabaseKey.from(ByteArray(32) { (it * 7 + 3).toByte() })
    }

    @After
    fun tearDown() {
        open.forEach { it.close() }
        deleteFiles()
        rawKey.fill(0)
    }

    private fun deleteFiles() {
        for (suffix in listOf("", "-journal", "-wal", "-shm")) File(file.path + suffix).delete()
    }

    private fun database(): SupportSQLiteDatabase {
        val room = buildVaultDatabase(context, file, SupportOpenHelperFactory(rawKey), VaultDispatchers.Platform)
        open += room
        return room.openHelper.writableDatabase
    }

    private fun scalar(db: SupportSQLiteDatabase, sql: String): Long =
        db.query(sql).use {
            it.moveToFirst()
            it.getLong(0)
        }

    /** Runs [block] inside a transaction: every statement then uses the connection that writes. */
    private fun <T> onWriteConnection(db: SupportSQLiteDatabase, block: () -> T): T {
        db.beginTransaction()
        try {
            val result = block()
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }

    // --- Exported schema and constraints present ---

    @Test
    fun aFreshDatabaseMatchesTheExportedSchema() {
        val db = database()

        val exported =
            instrumentation.context.assets
                .open("com.kyuri.vault.internal.storage.VaultDatabase/1.json")
                .use { JSONObject(it.readBytes().decodeToString()) }
                .getJSONObject("database")
        val identity = db.query("SELECT identity_hash FROM room_master_table").use {
            it.moveToFirst()
            it.getString(0)
        }
        assertEquals("the identity hash of the entities", exported.getString("identityHash"), identity)
        assertEquals(1, exported.getInt("version"))
        assertEquals(1L, scalar(db, "PRAGMA user_version"))
        assertEquals(exported.getString("identityHash"), identity)
    }

    @Test
    fun aFreshDatabaseHasTheIndicesOfTheEntities() {
        val db = database()

        val indices =
            db.query("SELECT name FROM sqlite_master WHERE type = 'index' AND name LIKE 'index_%'").use {
                buildSet { while (it.moveToNext()) add(it.getString(0)) }
            }

        assertEquals(setOf("index_entries_type", "index_entries_name", "index_entries_updated_at"), indices)
    }

    @Test
    fun assertConstraintsPassesOnAFreshDatabaseAndAfterAReopen() {
        val db = database()
        assertConstraints(db, 1)
        assertEquals(20, triggersOf(db).size)

        open.forEach { it.close() }
        open.clear()

        assertConstraints(database(), 1)
    }

    @Test
    fun removingAnyOneTriggerMakesAssertConstraintsFail() {
        val db = database()
        for (name in EXPECTED_TRIGGERS.getValue(1)) {
            val sql =
                db.query("SELECT sql FROM sqlite_master WHERE type = 'trigger' AND name = '$name'").use {
                    it.moveToFirst()
                    it.getString(0)
                }
            db.execSQL("DROP TRIGGER `$name`")

            val failure = assertThrows(AssertionError::class.java) { assertConstraints(db, 1) }
            assertTrue(failure.message, "missing [$name]" in failure.message.orEmpty())

            db.execSQL(sql)
            assertConstraints(db, 1)
        }
    }

    @Test
    fun anUnexpectedTriggerAndAnUnknownVersionAreReported() {
        val db = database()
        db.execSQL("CREATE TRIGGER extra BEFORE INSERT ON entries BEGIN SELECT 1; END")

        val failure = assertThrows(AssertionError::class.java) { assertConstraints(db, 1) }
        assertTrue(failure.message, "unexpected [extra]" in failure.message.orEmpty())
        assertThrows(IllegalArgumentException::class.java) { assertConstraints(db, 99) }
    }

    // --- Pragmas ---

    @Test
    fun foreignKeysAndSecureDeleteAreOnForTheWritingConnection() {
        val db = database()

        onWriteConnection(db) {
            assertEquals("foreign_keys", 1L, scalar(db, "PRAGMA foreign_keys"))
            assertEquals("secure_delete", 1L, scalar(db, "PRAGMA secure_delete"))
        }
    }

    @Test
    fun thePragmasAreSetAgainOnEveryOpen() {
        database()
        open.forEach { it.close() }
        open.clear()

        val db = database()

        onWriteConnection(db) {
            assertEquals(1L, scalar(db, "PRAGMA foreign_keys"))
            assertEquals(1L, scalar(db, "PRAGMA secure_delete"))
        }
    }

    @Test
    fun aDetailRowWithoutItsEntryIsRejectedBecauseForeignKeysAreEnforced() {
        val db = database()

        assertThrows(SQLiteConstraintException::class.java) { db.execSQL(login("ana", "missing")) }
        assertEquals(0L, scalar(db, "SELECT count(*) FROM login_details"))
    }

    // --- One invalid row per rule ---


    private fun entry(id: String, type: String = "LOGIN", name: String = "ok", created: Int = 10, updated: Int = 10) =
        "INSERT INTO entries(id, type, name, created_at, updated_at) VALUES('$id','$type','$name',$created,$updated)"

    private fun card(
        last4: String = "1234",
        holder: String = "Ana",
        month: Int = 12,
        year: Int = 2030,
        id: String = "e2",
    ) =
        "INSERT INTO card_details(entry_id, holder_name, card_number_enc, card_last4, expiry_month, expiry_year, " +
            "cvv_enc) VALUES('$id','$holder',x'01','$last4',$month,$year,x'01')"

    private fun wifi(security: String, password: String?, id: String = "e2") =
        "INSERT INTO wifi_details(entry_id, security, password_enc) VALUES('$id','$security',${password ?: "NULL"})"

    private fun login(username: String?, id: String = "e2") =
        "INSERT INTO login_details(entry_id, username, password_enc) VALUES('$id',${username?.let { "'$it'" } ?: "NULL"},x'01')"

    private val tables = listOf("entries", "login_details", "card_details", "wifi_details", "note_details")

    private fun rows(db: SupportSQLiteDatabase) = tables.map { scalar(db, "SELECT count(*) FROM $it") }

    /** `e1` with a valid detail of every kind, and `e2`, an entry with no detail yet, for the inserts. */
    private fun seed(db: SupportSQLiteDatabase) {
        db.execSQL(entry("e1"))
        db.execSQL(login("ana", "e1"))
        db.execSQL(card(id = "e1"))
        db.execSQL(wifi("WPA2", "x'01'", "e1"))
        db.execSQL("INSERT INTO note_details(entry_id, content_enc) VALUES('e1',x'01')")
        db.execSQL(entry("e2"))
    }

    private fun assertRejected(db: SupportSQLiteDatabase, label: String, sql: String) {
        val before = rows(db)
        val failure = assertThrows(label, SQLiteException::class.java) { db.execSQL(sql) }
        assertTrue("$label: ${failure.javaClass}", failure is SQLiteConstraintException)
        assertEquals("$label wrote nothing", before, rows(db))
    }

    @Test
    fun everyRuleRejectsAnInvalidInsert() {
        val db = database()
        seed(db)
        val longName = "n".repeat(101)

        mapOf(
            "entries.type" to entry("e3", type = "BANK"),
            "entries.name empty" to entry("e3", name = ""),
            "entries.name blank" to entry("e3", name = "   "),
            "entries.name too long" to entry("e3", name = longName),
            "entries.updated_at" to entry("e3", created = 10, updated = 9),
            "login.username" to login("u".repeat(257)),
            "card.holder empty" to card(holder = ""),
            "card.holder too long" to card(holder = "h".repeat(101)),
            "card.last4 letters" to card(last4 = "abcd"),
            "card.last4 short" to card(last4 = "123"),
            "card.last4 long" to card(last4 = "12345"),
            "card.month 0" to card(month = 0),
            "card.month 13" to card(month = 13),
            "card.year 1999" to card(year = 1999),
            "card.year 2100" to card(year = 2100),
            "wifi.security" to wifi("WPA9", "x'01'"),
            "wifi OPEN with password" to wifi("OPEN", "x'01'"),
            "wifi WPA2 without password" to wifi("WPA2", null),
        ).forEach { (label, sql) -> assertRejected(db, label, sql) }
    }

    @Test
    fun everyRuleRejectsAnInvalidUpdate() {
        val db = database()
        seed(db)

        mapOf(
            "entries.type" to "UPDATE entries SET type = 'BANK' WHERE id = 'e1'",
            "entries.name" to "UPDATE entries SET name = '' WHERE id = 'e1'",
            "entries.updated_at" to "UPDATE entries SET updated_at = 1 WHERE id = 'e1'",
            "login.username" to "UPDATE login_details SET username = '${"u".repeat(257)}' WHERE entry_id = 'e1'",
            "card.holder" to "UPDATE card_details SET holder_name = ' ' WHERE entry_id = 'e1'",
            "card.last4" to "UPDATE card_details SET card_last4 = 'x234' WHERE entry_id = 'e1'",
            "card.month" to "UPDATE card_details SET expiry_month = 13 WHERE entry_id = 'e1'",
            "card.year" to "UPDATE card_details SET expiry_year = 2100 WHERE entry_id = 'e1'",
            "wifi.security" to "UPDATE wifi_details SET security = 'NONE' WHERE entry_id = 'e1'",
            "wifi OPEN keeps a password" to "UPDATE wifi_details SET security = 'OPEN' WHERE entry_id = 'e1'",
            "wifi WPA2 loses its password" to "UPDATE wifi_details SET password_enc = NULL WHERE entry_id = 'e1'",
        ).forEach { (label, sql) -> assertRejected(db, label, sql) }
    }

    @Test
    fun theLimitsOfEveryRuleAreAccepted() {
        val db = database()

        db.execSQL(entry("a", name = "n".repeat(100), created = 5, updated = 5))
        db.execSQL(entry("b", type = "NOTE", name = " x ", created = 5, updated = 6))
        db.execSQL(login("u".repeat(256), "a"))
        db.execSQL(login(null, "b"))
        db.execSQL(card(month = 1, year = 2000, id = "a"))
        db.execSQL(wifi("OPEN", null, "a"))
        db.execSQL(wifi("WEP", "x'01'", "b"))

        assertEquals(listOf(2L, 2L, 1L, 2L, 0L), rows(db))
        db.execSQL("UPDATE card_details SET expiry_month = 12, expiry_year = 2099 WHERE entry_id = 'a'")
    }

    // --- Cascade ---

    @Test
    fun deletingAnEntryDeletesItsDetailRow() {
        val db = database()
        seed(db)
        assertEquals(listOf(2L, 1L, 1L, 1L, 1L), rows(db))

        db.execSQL("DELETE FROM entries WHERE id = 'e1'")

        assertEquals(listOf(1L, 0L, 0L, 0L, 0L), rows(db))
        assertFalse(scalar(db, "SELECT count(*) FROM entries WHERE id = 'e2'") == 0L)
    }
}
