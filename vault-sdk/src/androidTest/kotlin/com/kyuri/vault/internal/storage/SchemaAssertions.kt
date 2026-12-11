package com.kyuri.vault.internal.storage

import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * The names of the constraint triggers each schema version must have (design D3). The exported Room schema does not
 * record triggers, so matching it proves nothing about them: this list is the second half of the schema contract.
 *
 * To add a version: add its full set of names here (not only the new ones: a migration that rebuilds a table drops
 * its triggers, and the helper must notice), then call [assertConstraints] from the `MigrationTestHelper` test of the
 * migration, on the migrated database.
 */
internal val EXPECTED_TRIGGERS: Map<Int, Set<String>> =
    mapOf(
        1 to
            listOf(
                "entries_type",
                "entries_name",
                "entries_updated_at",
                "login_details_username",
                "card_details_holder_name",
                "card_details_card_last4",
                "card_details_expiry_month",
                "card_details_expiry_year",
                "wifi_details_security",
                "wifi_details_password",
            ).flatMap { rule -> listOf("trg_${rule}_ins", "trg_${rule}_upd") }.toSet(),
    )

/** The names of the triggers [db] has, read from `sqlite_master`. */
internal fun triggersOf(db: SupportSQLiteDatabase): Set<String> =
    db.query("SELECT name FROM sqlite_master WHERE type = 'trigger'").use { cursor ->
        buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

/**
 * Fails with an [AssertionError] naming every missing or unexpected trigger when [db] does not have exactly the
 * constraint triggers of schema [version]. Reuse it in every migration test, on the migrated database.
 *
 * @throws IllegalArgumentException if [version] has no expected set: add it to [EXPECTED_TRIGGERS] first.
 */
internal fun assertConstraints(db: SupportSQLiteDatabase, version: Int) {
    val expected = requireNotNull(EXPECTED_TRIGGERS[version]) { "no expected triggers for schema version $version" }
    val actual = triggersOf(db)
    val missing = (expected - actual).sorted()
    val unexpected = (actual - expected).sorted()
    if (missing.isNotEmpty() || unexpected.isNotEmpty()) {
        throw AssertionError(
            "constraints of schema version $version differ: missing $missing, unexpected $unexpected",
        )
    }
}
