package com.kyuri.vault.internal.storage

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.entries.WifiSecurity
import kotlinx.coroutines.flow.Flow

/**
 * One row of the vault list: the common columns plus the plaintext columns of the subtitle. It holds no blob, so the
 * list can never decrypt anything (design D6).
 */
internal data class SummaryRow(
    val id: String,
    val type: EntryType,
    val name: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    val username: String?,
    @ColumnInfo(name = "card_last4") val cardLast4: String?,
    val security: WifiSecurity?,
)

/**
 * One entry with the plaintext columns of its detail row. The `*_enc` blobs are never selected: [hasDetail] says the
 * detail row exists and [hasWifiPassword] says the Wi-Fi blob is not `NULL`. A column of another type is `null`.
 */
internal data class DetailRow(
    val id: String,
    val type: EntryType,
    val name: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "has_detail") val hasDetail: Boolean,
    val username: String?,
    @ColumnInfo(name = "holder_name") val holderName: String?,
    @ColumnInfo(name = "card_last4") val cardLast4: String?,
    @ColumnInfo(name = "expiry_month") val expiryMonth: Int?,
    @ColumnInfo(name = "expiry_year") val expiryYear: Int?,
    val security: WifiSecurity?,
    @ColumnInfo(name = "has_wifi_password") val hasWifiPassword: Boolean,
)

/**
 * The queries of the entries (design D4 to D6). One DAO because every operation touches `entries` and its detail
 * table together; each `insert*` writes the entry and its detail in one transaction, so an entry never exists
 * without its detail. Room runs every method on the query context set in [buildVaultDatabase], the `io` dispatcher.
 */
// A DAO per need: every entry operation touches `entries` and its detail table together, so the four inserts, the
// delete and the two reads share one class.
@Suppress("TooManyFunctions")
@Dao
internal abstract class EntryDao {
    @Insert
    protected abstract suspend fun insertEntry(entry: EntryEntity)

    @Insert
    protected abstract suspend fun insertLoginDetails(details: LoginDetailsEntity)

    @Insert
    protected abstract suspend fun insertCardDetails(details: CardDetailsEntity)

    @Insert
    protected abstract suspend fun insertWifiDetails(details: WifiDetailsEntity)

    @Insert
    protected abstract suspend fun insertNoteDetails(details: NoteDetailsEntity)

    @Transaction
    open suspend fun insertLogin(entry: EntryEntity, details: LoginDetailsEntity) {
        insertEntry(entry)
        insertLoginDetails(details)
    }

    @Transaction
    open suspend fun insertCard(entry: EntryEntity, details: CardDetailsEntity) {
        insertEntry(entry)
        insertCardDetails(details)
    }

    @Transaction
    open suspend fun insertWifi(entry: EntryEntity, details: WifiDetailsEntity) {
        insertEntry(entry)
        insertWifiDetails(details)
    }

    @Transaction
    open suspend fun insertNote(entry: EntryEntity, details: NoteDetailsEntity) {
        insertEntry(entry)
        insertNoteDetails(details)
    }

    /** Deletes the entry; the cascade deletes its detail row. Returns the number of entries deleted (0 or 1). */
    @Query("DELETE FROM entries WHERE id = :id")
    abstract suspend fun deleteById(id: String): Int

    /**
     * Every entry, newest change first (`created_at` and `rowid` break ties, so the order is stable). Observed: Room
     * emits again when any of the four tables changes.
     */
    @Query(
        "SELECT e.id AS id, e.type AS type, e.name AS name, e.created_at AS created_at, e.updated_at AS updated_at, " +
            "l.username AS username, c.card_last4 AS card_last4, w.security AS security " +
            "FROM entries e " +
            "LEFT JOIN login_details l ON l.entry_id = e.id " +
            "LEFT JOIN card_details c ON c.entry_id = e.id " +
            "LEFT JOIN wifi_details w ON w.entry_id = e.id " +
            "ORDER BY e.updated_at DESC, e.created_at DESC, e.rowid DESC",
    )
    abstract fun observeSummaryRows(): Flow<List<SummaryRow>>

    /** One entry with the plaintext columns of its detail, in a single statement; `null` when the id is unknown. */
    @Query(
        "SELECT e.id AS id, e.type AS type, e.name AS name, e.created_at AS created_at, e.updated_at AS updated_at, " +
            "COALESCE(l.entry_id, c.entry_id, w.entry_id, n.entry_id) IS NOT NULL AS has_detail, " +
            "l.username AS username, c.holder_name AS holder_name, c.card_last4 AS card_last4, " +
            "c.expiry_month AS expiry_month, c.expiry_year AS expiry_year, w.security AS security, " +
            "COALESCE(w.password_enc IS NOT NULL, 0) AS has_wifi_password " +
            "FROM entries e " +
            "LEFT JOIN login_details l ON l.entry_id = e.id " +
            "LEFT JOIN card_details c ON c.entry_id = e.id " +
            "LEFT JOIN wifi_details w ON w.entry_id = e.id " +
            "LEFT JOIN note_details n ON n.entry_id = e.id " +
            "WHERE e.id = :id",
    )
    abstract suspend fun findDetail(id: String): DetailRow?
}
