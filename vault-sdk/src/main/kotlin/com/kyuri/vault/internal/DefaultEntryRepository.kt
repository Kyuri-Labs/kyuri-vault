package com.kyuri.vault.internal

import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.entries.EntryDetail
import com.kyuri.vault.entries.EntryDraft
import com.kyuri.vault.entries.EntryId
import com.kyuri.vault.entries.EntryQuery
import com.kyuri.vault.entries.EntryRepository
import com.kyuri.vault.entries.EntrySummary
import com.kyuri.vault.entries.FieldError
import com.kyuri.vault.entries.ValidationError
import com.kyuri.vault.entries.ValidationReport
import com.kyuri.vault.internal.concurrency.VaultClock
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.internal.entries.EntryValidator
import com.kyuri.vault.internal.entries.InvalidTextException
import com.kyuri.vault.internal.entries.insertDraft
import com.kyuri.vault.internal.entries.summariesOf
import com.kyuri.vault.internal.entries.toDetail
import com.kyuri.vault.internal.storage.OpenStorage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/**
 * The entries of the vault (change `entries-core`): validation, the write path, the read path and the observed list,
 * all on the session database of [SessionStorage][com.kyuri.vault.internal.storage.SessionStorage].
 *
 * - **Listing, searching and reading never decrypt.** Only [create] uses the field cipher, to encrypt.
 * - **Write path (design D5):** validate, draw a UUID v4 id, then `insertDraft` encrypts each secret on `default` and
 *   writes the entry and its detail in one transaction (the DAO's, run by Room on `io`).
 * - **Timestamps** come from [clock] and are informational. The card expiry is measured against `currentMonth`, the
 *   device date, which tests replace.
 */
internal class DefaultEntryRepository(
    private val sessions: SessionHost,
    private val state: StateFlow<VaultState>,
    private val dispatchers: VaultDispatchers,
    private val clock: VaultClock,
    currentMonth: () -> YearMonth = { deviceMonth(clock.now()) },
) : EntryRepository {
    private val validator = EntryValidator(currentMonth)

    /**
     * Runs [block] with the open database of the running session, under a lease (design D2). `Failure(Locked)` when no
     * session runs, when it ended, or when it ends while [block] runs.
     */
    internal suspend fun <T> withStorage(block: suspend (OpenStorage) -> VaultResult<T>): VaultResult<T> {
        val storage = sessions.current?.storage ?: return VaultResult.Failure(VaultError.Locked)
        return storage.withStorage(block)
    }

    /**
     * While `Unlocked`, the list of the session database, filtered (design D6), as `Success`; while not, `Success` of
     * an empty list, which is not an error. A database that cannot be opened or read is `Failure(Storage(...))`, never
     * an empty list: the flow then ends, and the next unlock starts a new attempt.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeSummaries(query: EntryQuery): Flow<VaultResult<List<EntrySummary>>> =
        state
            .map { it == VaultState.Unlocked }
            .distinctUntilChanged()
            .flatMapLatest { unlocked ->
                if (unlocked) unlockedSummaries(query) else flowOf(VaultResult.Success(emptyList()))
            }

    /**
     * The list of the running session. When that session ends the flow ends, and a session that replaced it without the
     * state ever being seen as `Locked` (a state flow conflates) is picked up by the loop. A lock is not a failure: the
     * `Locked` of an ended session is dropped, and the state brings the empty list.
     */
    private fun unlockedSummaries(query: EntryQuery): Flow<VaultResult<List<EntrySummary>>> =
        flow {
            var served: ActiveSession? = null
            while (true) {
                val session = sessions.current?.takeIf { it !== served } ?: break
                served = session
                session.storage.observe { it.entries.observeSummaryRows().map { rows -> summariesOf(rows, query) } }
                    .collect { result ->
                        if (result !is VaultResult.Failure || result.error != VaultError.Locked) emit(result)
                    }
            }
        }.distinctUntilChanged()

    override suspend fun getDetail(id: EntryId): VaultResult<EntryDetail> =
        withStorage { storage ->
            storage.entries.findDetail(id.value)?.toDetail(validator::isExpired)
                ?: VaultResult.Failure(VaultError.NotFound)
        }

    override fun validate(draft: EntryDraft): ValidationReport = validator.validate(draft)

    override suspend fun create(draft: EntryDraft): VaultResult<EntryId> {
        val report = validator.validate(draft)
        if (!report.canSave) return VaultResult.Failure(VaultError.Validation(report))
        return withStorage { storage ->
            val id = UUID.randomUUID().toString()
            val now = clock.now().toEpochMilliseconds()
            try {
                storage.entries.insertDraft(draft, id, now, storage.fields, dispatchers.default)
                VaultResult.Success(EntryId(id))
            } catch (@Suppress("SwallowedException") e: InvalidTextException) {
                // Unreachable after validation; nothing was written, and the error names only the field.
                val error = FieldError(e.field, ValidationError.InvalidCharacters)
                VaultResult.Failure(VaultError.Validation(ValidationReport(listOf(error), emptyList())))
            }
        }
    }

    override suspend fun delete(id: EntryId): VaultResult<Unit> =
        withStorage { storage ->
            if (storage.entries.deleteById(id.value) == 0) {
                VaultResult.Failure(VaultError.NotFound)
            } else {
                VaultResult.Success(Unit)
            }
        }
}

/** The calendar month of [now] in the device's time zone. */
private fun deviceMonth(now: Instant): YearMonth = YearMonth.from(now.toJavaInstant().atZone(ZoneId.systemDefault()))
