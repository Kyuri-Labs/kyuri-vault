package com.kyuri.vault.internal.storage

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * The `CHECK` rules of `oss-local-database.md` section 5 as triggers (design D3): Room creates the tables from the
 * entities and cannot emit `CHECK` clauses, and SQLite cannot add one to an existing table. Every rule becomes a
 * `BEFORE INSERT` and a `BEFORE UPDATE` trigger that aborts the statement when the new row breaks it, so a row that
 * skips validation is still rejected.
 *
 * A rule fires only when its condition is true, never when it is `NULL`, which is how `CHECK` treats `NULL` too. The
 * exported Room schema does not record triggers: the instrumented `assertConstraints` helper holds the expected names
 * of each schema version. A migration that rebuilds a table must create its triggers again.
 */
internal object VaultConstraints {
    /** One rule: [violation] is true on `NEW` when the row breaks it. [name] is part of the trigger name. */
    private class Rule(val table: String, val name: String, val violation: String)

    private val rules =
        listOf(
            Rule("entries", "type", "NEW.type NOT IN ('LOGIN','CARD','WIFI','NOTE')"),
            Rule("entries", "name", "NOT (length(trim(NEW.name)) BETWEEN 1 AND 100)"),
            Rule("entries", "updated_at", "NOT (NEW.updated_at >= NEW.created_at)"),
            Rule("login_details", "username", "NOT (NEW.username IS NULL OR length(NEW.username) <= 256)"),
            Rule("card_details", "holder_name", "NOT (length(trim(NEW.holder_name)) BETWEEN 1 AND 100)"),
            Rule("card_details", "card_last4", "NOT (NEW.card_last4 GLOB '[0-9][0-9][0-9][0-9]')"),
            Rule("card_details", "expiry_month", "NOT (NEW.expiry_month BETWEEN 1 AND 12)"),
            Rule("card_details", "expiry_year", "NOT (NEW.expiry_year BETWEEN 2000 AND 2099)"),
            Rule("wifi_details", "security", "NEW.security NOT IN ('WPA3','WPA2','WEP','OPEN')"),
            Rule("wifi_details", "password", "NOT ((NEW.security = 'OPEN') = (NEW.password_enc IS NULL))"),
        )

    /** The `CREATE TRIGGER` statements of schema version 1, two per rule. */
    val createStatements: List<String> =
        rules.flatMap { rule ->
            listOf("INSERT" to "ins", "UPDATE" to "upd").map { (event, suffix) ->
                "CREATE TRIGGER `trg_${rule.table}_${rule.name}_$suffix` BEFORE $event ON `${rule.table}` " +
                    "WHEN ${rule.violation} " +
                    "BEGIN SELECT RAISE(ABORT, 'constraint failed: ${rule.table}.${rule.name}'); END"
            }
        }

    fun create(db: SupportSQLiteDatabase) {
        createStatements.forEach(db::execSQL)
    }
}

/**
 * Room callback of the vault database.
 *
 * - [onCreate] creates the constraint triggers in the transaction that creates the tables.
 * - [onOpen] turns on `foreign_keys` (the cascade of the detail tables) and `secure_delete` (a deleted entry is
 *   overwritten, not just unlinked) on every open, whether or not Room or the driver already did. Both are
 *   per-connection settings; they are set on the connection that opens the database, which is the one every write
 *   uses in write-ahead logging (the other connections of the pool only read). Both are queries read to the end,
 *   because the framework runs a pragma only when its cursor is read.
 */
internal class VaultDatabaseCallback : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        VaultConstraints.create(db)
    }

    override fun onOpen(db: SupportSQLiteDatabase) {
        db.query("PRAGMA foreign_keys = ON").use { it.moveToFirst() }
        db.query("PRAGMA secure_delete = ON").use { it.moveToFirst() }
    }
}
