package com.kyuri.vault.internal.storage

import android.content.Context
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The Room skeleton of schema version 1 over SQLCipher (change `entries-core`, design D1). The `CHECK` triggers, the
 * DAOs and the real database lifecycle arrive in group 2.
 */
@RunWith(AndroidJUnit4::class)
class VaultDatabaseInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private lateinit var file: File
    private lateinit var rawKey: ByteArray

    @get:Rule
    val migrationHelper =
        MigrationTestHelper(
            instrumentation,
            VaultDatabase::class.java,
            emptyList(),
            SupportOpenHelperFactory(RawDatabaseKey.from(ByteArray(32) { (it + 1).toByte() })),
        )

    @Before
    fun setUp() {
        System.loadLibrary("sqlcipher")
        file = File(context.cacheDir, "vault-database-test.db")
        deleteDatabaseFiles()
        rawKey = RawDatabaseKey.from(ByteArray(32) { (it + 1).toByte() })
    }

    @After
    fun tearDown() {
        deleteDatabaseFiles()
        rawKey.fill(0)
    }

    private fun deleteDatabaseFiles() {
        for (suffix in listOf("", "-journal", "-wal", "-shm")) File(file.path + suffix).delete()
    }

    @Test
    fun builtDatabaseCreatesTheFiveTablesAtVersionOneAndEncryptsTheFile() {
        val database = buildVaultDatabase(context, file, SupportOpenHelperFactory(rawKey), VaultDispatchers.Platform)
        try {
            val sqlite = database.openHelper.writableDatabase
            val tables = mutableSetOf<String>()
            sqlite.query(
                "SELECT name FROM sqlite_master WHERE type = 'table' " +
                    "AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'room_%'",
            ).use { while (it.moveToNext()) tables += it.getString(0) }
            assertEquals(setOf("entries", "login_details", "card_details", "wifi_details", "note_details"), tables)
            sqlite.query("PRAGMA user_version").use {
                it.moveToFirst()
                assertEquals(1, it.getInt(0))
            }
        } finally {
            database.close()
        }

        val header = ByteArray(SQLITE_HEADER.length)
        file.inputStream().use { it.read(header) }
        val startsWithPlainHeader = String(header, Charsets.ISO_8859_1) == SQLITE_HEADER
        assertFalse("the file starts with the plain SQLite header", startsWithPlainHeader)
    }

    @Test
    fun theExportedSchemaOfVersionOneMatchesTheEntities() {
        // Creates the database from schemas/.../1.json and validates it against the entities through Room.
        migrationHelper.createDatabase(MIGRATION_DB, 1).close()
        migrationHelper.closeWhenFinished(
            migrationHelper.runMigrationsAndValidate(MIGRATION_DB, 1, true),
        )
    }

    private companion object {
        const val SQLITE_HEADER = "SQLite format 3\u0000"
        const val MIGRATION_DB = "vault-database-migration-test"
    }
}
