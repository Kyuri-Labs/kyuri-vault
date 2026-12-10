package com.kyuri.vault.internal.keys

import com.kyuri.vault.VaultResult

/**
 * Storage of `vault.keys` and its recovery copy. Test seam: [KeysFileStore] uses `android.util.AtomicFile`, which
 * does not run on the JVM, so unit tests of the loader, the record holder and the eraser use a fake; the only
 * production implementation is [KeysFileStore].
 */
internal interface KeysStorage {
    /** Reads the record, falling back to the recovery copy. */
    suspend fun read(): KeysFileLoad

    /** Writes [record], keeping the previous valid content as the recovery copy. */
    suspend fun write(record: KeysFileRecord): VaultResult<Unit>

    /** Deletes the current file and the recovery copy, in that order. Missing files are fine. */
    suspend fun delete(): VaultResult<Unit>

    /** Whether either file exists, valid or not. */
    suspend fun anyFileExists(): Boolean
}
