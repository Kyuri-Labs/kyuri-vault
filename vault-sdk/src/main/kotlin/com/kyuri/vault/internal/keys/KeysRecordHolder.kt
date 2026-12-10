package com.kyuri.vault.internal.keys

import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.keystore.toVaultResult
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The current [KeysFileRecord] in memory, and the only path that changes `vault.keys` after the load.
 *
 * It exists because `vault.keys` is written from two places that do not share a lock: operations that hold the
 * vault `Mutex` (the failure counter, settings, the end of a wait) and the lockout checkpoints, which a ticker writes
 * every 30 seconds without the vault `Mutex`. Two read-modify-write cycles that interleave would lose one of the
 * changes, so every change goes through [update], serialized by this holder's own [Mutex]. That lock is never nested
 * with the vault `Mutex` (the holder takes no other lock), so an operation that holds the vault `Mutex` and triggers
 * a checkpoint cannot deadlock.
 *
 * A write that fails leaves the in-memory record at its previous value, which matches the file.
 */
internal class KeysRecordHolder(
    private val storage: KeysStorage,
    private val mac: AttemptsMac,
) {
    private val lock = Mutex()

    @Volatile
    private var record: KeysFileRecord? = null

    /** The current record, or `null` while no vault is loaded. Treat it as read-only. */
    val current: KeysFileRecord? get() = record

    /** Makes [loaded] the current record without writing it. Used after a load. */
    suspend fun adopt(loaded: KeysFileRecord) {
        lock.withLock { record = loaded }
    }

    /**
     * Forgets the record. After this every [update] fails, so a late checkpoint cannot bring back a file that a wipe
     * deleted; it also waits for a write already in flight.
     */
    suspend fun clear() {
        lock.withLock { record = null }
    }

    /**
     * Applies [transform] to the current record, seals its MAC and writes it. [transform] returns `null` to leave the
     * record as it is (nothing is written). `Failure(Storage(IO))` when no record is loaded or the write fails; a
     * Keystore failure while sealing is returned as is.
     */
    suspend fun update(transform: (KeysFileRecord) -> KeysFileRecord?): VaultResult<Unit> =
        lock.withLock {
            val before = record ?: return@withLock VaultResult.Failure(VaultError.Storage(StorageProblem.IO))
            val changed = transform(before) ?: return@withLock VaultResult.Success(Unit)
            when (val sealed = mac.seal(changed).toVaultResult()) {
                is VaultResult.Failure -> sealed
                is VaultResult.Success -> {
                    val written = storage.write(sealed.value)
                    if (written is VaultResult.Success) record = sealed.value
                    written
                }
            }
        }
}
