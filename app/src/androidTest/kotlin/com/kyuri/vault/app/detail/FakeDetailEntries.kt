package com.kyuri.vault.app.detail

import com.kyuri.vault.VaultResult
import com.kyuri.vault.entries.CardExpiry
import com.kyuri.vault.entries.EntryDetail
import com.kyuri.vault.entries.EntryDraft
import com.kyuri.vault.entries.EntryId
import com.kyuri.vault.entries.EntryQuery
import com.kyuri.vault.entries.EntryRepository
import com.kyuri.vault.entries.EntrySummary
import com.kyuri.vault.entries.SecretField
import com.kyuri.vault.entries.SecretRef
import com.kyuri.vault.entries.ValidationReport
import com.kyuri.vault.entries.WifiSecurity
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** Test double of the SDK for the Detail screen: returns what the test sets, optionally after a gate opens. */
internal class FakeDetailEntries : EntryRepository {
    var detailResult: VaultResult<EntryDetail> = VaultResult.Success(loginDetail())
    var deleteResult: VaultResult<Unit> = VaultResult.Success(Unit)

    /** When set, `delete` waits for it, so a test can look at the state while a delete runs. */
    var deleteGate: CompletableDeferred<Unit>? = null

    /** When set, `getDetail` throws it (a cancellation, in the tests that need one). */
    var detailFailure: Throwable? = null

    val detailCalls = mutableListOf<EntryId>()
    val deleteCalls = mutableListOf<EntryId>()

    override suspend fun getDetail(id: EntryId): VaultResult<EntryDetail> {
        detailCalls += id
        detailFailure?.let { throw it }
        return detailResult
    }

    override suspend fun delete(id: EntryId): VaultResult<Unit> {
        deleteCalls += id
        deleteGate?.await()
        return deleteResult
    }

    override fun observeSummaries(query: EntryQuery): Flow<VaultResult<List<EntrySummary>>> = emptyFlow()

    override fun validate(draft: EntryDraft): ValidationReport = error("not used by the detail screen")

    override suspend fun create(draft: EntryDraft): VaultResult<EntryId> = error("not used by the detail screen")
}

private val UPDATED = Instant.fromEpochMilliseconds(1_796_299_200_000L)

internal fun loginDetail(id: String = "a", name: String = "Banco", username: String? = "ana") = EntryDetail.Login(
    id = EntryId(id),
    name = name,
    createdAt = UPDATED,
    updatedAt = UPDATED,
    username = username,
    password = SecretRef(EntryId(id), SecretField.LOGIN_PASSWORD),
)

internal fun cardDetail(id: String = "c", expiredFlag: Boolean = false) = EntryDetail.Card(
    id = EntryId(id),
    name = "Visa",
    createdAt = UPDATED,
    updatedAt = UPDATED,
    holder = "Ana Pérez",
    last4 = "1234",
    expiry = CardExpiry(month = 4, year = 2031),
    isExpired = expiredFlag,
    number = SecretRef(EntryId(id), SecretField.CARD_NUMBER),
    cvv = SecretRef(EntryId(id), SecretField.CARD_CVV),
)

internal fun wifiDetail(id: String = "w", security: WifiSecurity = WifiSecurity.WPA2, withPassword: Boolean = true) =
    EntryDetail.Wifi(
        id = EntryId(id),
        name = "Casa",
        createdAt = UPDATED,
        updatedAt = UPDATED,
        security = security,
        password = if (withPassword) SecretRef(EntryId(id), SecretField.WIFI_PASSWORD) else null,
    )

internal fun noteDetail(id: String = "n") = EntryDetail.Note(
    id = EntryId(id),
    name = "Diario",
    createdAt = UPDATED,
    updatedAt = UPDATED,
    content = SecretRef(EntryId(id), SecretField.NOTE_CONTENT),
)
