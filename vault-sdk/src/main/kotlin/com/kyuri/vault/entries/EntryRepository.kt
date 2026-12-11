package com.kyuri.vault.entries

import com.kyuri.vault.VaultResult
import kotlinx.coroutines.flow.Flow

/**
 * Entries of the vault: list, search, read, validate, create and delete. Reached through `KyuriVault.entries`.
 *
 * Editing (`loadForEdit` and `update`) arrives with the re-authentication change.
 *
 * Threading: every `suspend` function is main-safe, and [observeSummaries] is cold and main-safe to collect. If the
 * vault locks while an operation runs, the operation returns `VaultError.Locked`. Cancelling the caller propagates
 * `CancellationException`; it is never returned as a result.
 *
 * Ownership: [EntryDraft] arguments are borrowed. The SDK never closes them; the caller closes them.
 */
public interface EntryRepository {
    /**
     * Emits the entries that match [query], newest change first, and emits again whenever they change. Each
     * emission is `Success(list)`, or `Failure(Storage(...))` when the database cannot be opened or read (never an
     * empty list in its place); after a failure the flow ends, and a new attempt starts on the next unlock.
     *
     * Does not decrypt anything: it reads only plaintext columns. While the vault is not `Unlocked` it emits
     * `Success(emptyList())`, which is not an error, and stops reading the database; it emits the list again after
     * the next unlock. Matching ignores case and diacritics, and treats every character of [EntryQuery.text]
     * literally.
     */
    public fun observeSummaries(query: EntryQuery = EntryQuery()): Flow<VaultResult<List<EntrySummary>>>

    /**
     * Reads one entry without decrypting it: secrets come back as [SecretRef]s.
     *
     * Errors: `NotFound`, `Locked`, `Storage`, `InvalidState`.
     */
    public suspend fun getDetail(id: EntryId): VaultResult<EntryDetail>

    /**
     * Checks [draft] against the rules of its type and returns every error and warning. Pure and fast: it does no
     * I/O, never suspends, and is safe to call on every keystroke. It does not close [draft].
     */
    public fun validate(draft: EntryDraft): ValidationReport

    /**
     * Validates [draft] and stores it as a new entry, atomically: an entry is never left without its detail.
     * Returns the new [EntryId]. The SDK borrows [draft] and does not close it.
     *
     * Errors: `Validation` (with the report), `Locked`, `Storage`, `InvalidState`.
     */
    public suspend fun create(draft: EntryDraft): VaultResult<EntryId>

    /**
     * Deletes the entry and its detail permanently.
     *
     * Errors: `NotFound`, `Locked`, `Storage`, `InvalidState`.
     */
    public suspend fun delete(id: EntryId): VaultResult<Unit>
}
