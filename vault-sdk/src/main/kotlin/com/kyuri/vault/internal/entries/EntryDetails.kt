package com.kyuri.vault.internal.entries

import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.entries.CardExpiry
import com.kyuri.vault.entries.EntryDetail
import com.kyuri.vault.entries.EntryId
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.entries.SecretField
import com.kyuri.vault.entries.SecretRef
import com.kyuri.vault.internal.storage.DetailRow
import kotlin.time.Instant

/**
 * The [EntryDetail] of a row, with its secrets as [SecretRef]s: nothing is decrypted (design D6). [isExpired] decides
 * whether a card expired, against the injected date. A row without its detail, or with a column of the wrong shape,
 * cannot come out of the SDK (one transaction, database rules); it is reported as `Storage(DATABASE)`, not a crash.
 */
internal fun DetailRow.toDetail(isExpired: (CardExpiry) -> Boolean): VaultResult<EntryDetail> {
    val detail = if (hasDetail) detailOf(isExpired) else null
    return detail?.let { VaultResult.Success(it) } ?: VaultResult.Failure(VaultError.Storage(StorageProblem.DATABASE))
}

private fun DetailRow.detailOf(isExpired: (CardExpiry) -> Boolean): EntryDetail? {
    val entry = EntryId(id)
    val created = Instant.fromEpochMilliseconds(createdAt)
    val updated = Instant.fromEpochMilliseconds(updatedAt)
    return when (type) {
        EntryType.LOGIN ->
            EntryDetail.Login(entry, name, created, updated, username, SecretRef(entry, SecretField.LOGIN_PASSWORD))
        EntryType.CARD -> cardOf(entry, created, updated, isExpired)
        EntryType.WIFI ->
            security?.let {
                val password = if (hasWifiPassword) SecretRef(entry, SecretField.WIFI_PASSWORD) else null
                EntryDetail.Wifi(entry, name, created, updated, it, password)
            }
        EntryType.NOTE ->
            EntryDetail.Note(entry, name, created, updated, SecretRef(entry, SecretField.NOTE_CONTENT))
    }
}

private fun DetailRow.cardOf(
    entry: EntryId,
    created: Instant,
    updated: Instant,
    isExpired: (CardExpiry) -> Boolean,
): EntryDetail? {
    val expiry = if (expiryMonth != null && expiryYear != null) CardExpiry(expiryMonth, expiryYear) else null
    return if (expiry == null || holderName == null || cardLast4 == null) {
        null
    } else {
        EntryDetail.Card(
            id = entry,
            name = name,
            createdAt = created,
            updatedAt = updated,
            holder = holderName,
            last4 = cardLast4,
            expiry = expiry,
            isExpired = isExpired(expiry),
            number = SecretRef(entry, SecretField.CARD_NUMBER),
            cvv = SecretRef(entry, SecretField.CARD_CVV),
        )
    }
}
