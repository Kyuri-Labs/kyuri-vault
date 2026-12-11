package com.kyuri.vault.app.vault

import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.entries.EntryDetail
import com.kyuri.vault.entries.EntryDraft
import com.kyuri.vault.entries.EntryId
import com.kyuri.vault.entries.EntryQuery
import com.kyuri.vault.entries.EntryRepository
import com.kyuri.vault.entries.EntrySubtitle
import com.kyuri.vault.entries.EntrySummary
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.entries.ValidationReport
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.map

/** Test double of the SDK list: emits what the test sets and filters by type and by name, ignoring case. */
internal class FakeEntryRepository : EntryRepository {
    private val source = MutableSharedFlow<VaultResult<List<EntrySummary>>>(replay = 1)

    fun emit(vararg entries: EntrySummary) {
        source.tryEmit(VaultResult.Success(entries.toList()))
    }

    fun fail() {
        source.tryEmit(VaultResult.Failure(VaultError.Storage(StorageProblem.DATABASE)))
    }

    override fun observeSummaries(query: EntryQuery): Flow<VaultResult<List<EntrySummary>>> = source.map { result ->
        when (result) {
            is VaultResult.Failure -> result
            is VaultResult.Success -> VaultResult.Success(
                result.value.filter {
                    (query.type == null || it.type == query.type) && it.name.contains(query.text, ignoreCase = true)
                },
            )
        }
    }

    override suspend fun getDetail(id: EntryId): VaultResult<EntryDetail> = error("not used by the list")

    override fun validate(draft: EntryDraft): ValidationReport = error("not used by the list")

    override suspend fun create(draft: EntryDraft): VaultResult<EntryId> = error("not used by the list")

    override suspend fun delete(id: EntryId): VaultResult<Unit> = error("not used by the list")
}

internal fun summary(
    id: String,
    type: EntryType,
    name: String,
    subtitle: EntrySubtitle? = null,
    updatedAtMillis: Long = DEFAULT_UPDATED_AT,
) = EntrySummary(
    id = EntryId(id),
    type = type,
    name = name,
    subtitle = subtitle,
    createdAt = Instant.fromEpochMilliseconds(updatedAtMillis),
    updatedAt = Instant.fromEpochMilliseconds(updatedAtMillis),
)

/** 3 December 2026, 12:00 UTC: the same calendar day in every time zone. */
internal const val DEFAULT_UPDATED_AT = 1_796_299_200_000L
