package com.kyuri.vault.internal.entries

import com.kyuri.vault.entries.DraftField
import com.kyuri.vault.entries.EntryDraft
import com.kyuri.vault.entries.WifiSecurity
import com.kyuri.vault.internal.crypto.FieldCipher
import com.kyuri.vault.internal.storage.CardDetailsEntity
import com.kyuri.vault.internal.storage.EntryDao
import com.kyuri.vault.internal.storage.EntryEntity
import com.kyuri.vault.internal.storage.LoginDetailsEntity
import com.kyuri.vault.internal.storage.NoteDetailsEntity
import com.kyuri.vault.internal.storage.WifiDetailsEntity
import com.kyuri.vault.secrets.SecretValue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

// The write path of a validated draft (design D5). The names of the encrypted columns are part of the AAD
// (`oss-local-database.md` section 3).
private class Column(val name: String, val field: DraftField)

private val LOGIN_PASSWORD = Column("password_enc", DraftField.PASSWORD)
private val WIFI_PASSWORD = Column("password_enc", DraftField.WIFI_PASSWORD)
private val CARD_CVV = Column("cvv_enc", DraftField.CARD_CVV)
private val NOTE_CONTENT = Column("content_enc", DraftField.NOTE_CONTENT)
private const val CARD_NUMBER = "card_number_enc"
private const val LAST_DIGITS = 4

/**
 * A secret that [encodeUtf8] refused as malformed text, after validation should have caught it (design D12). It names
 * the the column's field only: no message, no content, no position. Nothing was written when it is thrown.
 */
internal class InvalidTextException(val field: DraftField) : Exception()

/**
 * Encrypts the secrets of the validated [draft] on [cpu] and writes the entry with id [id] and its detail in one
 * transaction (the DAO's, which Room runs on `io`). The name and the holder are stored trimmed and an empty username
 * is stored as `NULL`. Both timestamps are [now].
 *
 * Plaintext buffers: each secret is read inside `SecretValue.useChars` into one `ByteArray` (see [encrypt]), which is
 * zeroed in `finally`; the encryption result is ciphertext. Every encryption happens before the transaction opens.
 *
 * @throws InvalidTextException if a secret is malformed UTF-16 although the draft validated.
 */
internal suspend fun EntryDao.insertDraft(
    draft: EntryDraft,
    id: String,
    now: Long,
    fields: FieldCipher,
    cpu: CoroutineDispatcher,
) {
    fun entry(name: String) = EntryEntity(id, draft.type, name.trim(), now, now)
    when (draft) {
        is EntryDraft.Login -> {
            val password = withContext(cpu) { encrypt(fields, id, LOGIN_PASSWORD, draft.password) }
            val username = draft.username?.takeIf { it.isNotEmpty() }
            insertLogin(entry(draft.name), LoginDetailsEntity(id, username, password))
        }
        is EntryDraft.Card -> insertCard(entry(draft.name), withContext(cpu) { cardDetails(fields, id, draft) })
        is EntryDraft.Wifi -> insertWifi(entry(draft.name), withContext(cpu) { wifiDetails(fields, id, draft) })
        is EntryDraft.Note -> {
            val content = withContext(cpu) { encrypt(fields, id, NOTE_CONTENT, draft.content) }
            insertNote(entry(draft.title), NoteDetailsEntity(id, content))
        }
    }
}

private fun cardDetails(fields: FieldCipher, id: String, draft: EntryDraft.Card): CardDetailsEntity {
    // Validated: the expiry parses and the number has 12 to 19 digits.
    val expiry = checkNotNull(EntryValidator.parseExpiry(draft.expiry)) { "expiry was validated" }
    val digits = draft.number.useChars(::cardDigits)
    try {
        val last4 = String(digits, digits.size - LAST_DIGITS, LAST_DIGITS, Charsets.US_ASCII)
        val number = fields.encrypt(id, CARD_NUMBER, digits)
        val cvv = encrypt(fields, id, CARD_CVV, draft.cvv, ::cardDigits)
        return CardDetailsEntity(id, draft.holder.trim(), number, last4, expiry.month, expiry.year, cvv)
    } finally {
        digits.fill(0)
    }
}

private fun wifiDetails(fields: FieldCipher, id: String, draft: EntryDraft.Wifi): WifiDetailsEntity {
    val security = checkNotNull(draft.security) { "security was validated" }
    // An open network stores no password, whatever the draft holds.
    val password = if (security == WifiSecurity.OPEN) null else draft.password
    val blob = password?.let { encrypt(fields, id, WIFI_PASSWORD, it) }
    return WifiDetailsEntity(id, security, blob)
}

/**
 * Encrypts one secret. The only plaintext buffer is the array [encode] returns (UTF-8 by default); it is zeroed in
 * `finally` whether the encryption works or not. The returned blob is ciphertext. Malformed text becomes an
 * [InvalidTextException] for the column's field, with nothing of the text in it.
 */
private fun encrypt(
    fields: FieldCipher,
    id: String,
    column: Column,
    secret: SecretValue,
    encode: (CharArray) -> ByteArray = { encodeUtf8(it) },
): ByteArray {
    val plaintext =
        try {
            secret.useChars(encode)
        } catch (@Suppress("SwallowedException") e: MalformedTextException) {
            throw InvalidTextException(column.field)
        }
    try {
        return fields.encrypt(id, column.name, plaintext)
    } finally {
        plaintext.fill(0)
    }
}
