package com.kyuri.vault.internal.storage

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.entries.WifiSecurity

// Room entities of schema version 1 (`oss-local-database.md` sections 4 and 8). They are internal: the app never sees
// them. The enum columns use Room's built-in enum support, which stores the constant name as TEXT, the same
// strings as the `CHECK` triggers of change `entries-core` (group 2) expect. The public enums are the stored ones,
// so renaming a constant is a schema change and needs a migration.
//
// The `*_enc` columns hold `ver || IV || ciphertext || tag` (section 3). The generated `equals` of a data class
// compares ByteArray properties by reference: entities are never compared with `==`; tests use `contentEquals`.

/** Common row of every entry, visible in the list. No secret lives here. */
@Entity(
    tableName = "entries",
    indices = [Index("type"), Index("name"), Index("updated_at")],
)
internal data class EntryEntity(
    @PrimaryKey val id: String,
    val type: EntryType,
    val name: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** Detail of a login. */
@Suppress("ArrayInDataClass")
@Entity(
    tableName = "login_details",
    foreignKeys = [
        ForeignKey(
            entity = EntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["entry_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
internal data class LoginDetailsEntity(
    @PrimaryKey @ColumnInfo(name = "entry_id") val entryId: String,
    val username: String?,
    @ColumnInfo(name = "password_enc") val passwordEnc: ByteArray,
)

/** Detail of a card. `card_last4` is the only plaintext part of the number. */
@Suppress("ArrayInDataClass")
@Entity(
    tableName = "card_details",
    foreignKeys = [
        ForeignKey(
            entity = EntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["entry_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
internal data class CardDetailsEntity(
    @PrimaryKey @ColumnInfo(name = "entry_id") val entryId: String,
    @ColumnInfo(name = "holder_name") val holderName: String,
    @ColumnInfo(name = "card_number_enc") val cardNumberEnc: ByteArray,
    @ColumnInfo(name = "card_last4") val cardLast4: String,
    @ColumnInfo(name = "expiry_month") val expiryMonth: Int,
    @ColumnInfo(name = "expiry_year") val expiryYear: Int,
    @ColumnInfo(name = "cvv_enc") val cvvEnc: ByteArray,
)

/** Detail of a Wi-Fi network. The password is `null` exactly when the security is `OPEN`. */
@Suppress("ArrayInDataClass")
@Entity(
    tableName = "wifi_details",
    foreignKeys = [
        ForeignKey(
            entity = EntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["entry_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
internal data class WifiDetailsEntity(
    @PrimaryKey @ColumnInfo(name = "entry_id") val entryId: String,
    val security: WifiSecurity,
    @ColumnInfo(name = "password_enc") val passwordEnc: ByteArray?,
)

/** Detail of a secure note. */
@Suppress("ArrayInDataClass")
@Entity(
    tableName = "note_details",
    foreignKeys = [
        ForeignKey(
            entity = EntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["entry_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
internal data class NoteDetailsEntity(
    @PrimaryKey @ColumnInfo(name = "entry_id") val entryId: String,
    @ColumnInfo(name = "content_enc") val contentEnc: ByteArray,
)
