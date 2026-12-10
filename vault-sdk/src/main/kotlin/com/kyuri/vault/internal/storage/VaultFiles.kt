package com.kyuri.vault.internal.storage

import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The database file of the vault and its `-wal` and `-shm` siblings (`oss-local-database.md`). `vault.keys` is not
 * here: [com.kyuri.vault.internal.keys.KeysStorage] owns it. All disk access runs on `dispatchers.io`.
 */
internal class VaultFiles(
    databaseFile: File,
    private val dispatchers: VaultDispatchers,
) {
    private val files: List<File> =
        listOf(databaseFile, File(databaseFile.path + "-wal"), File(databaseFile.path + "-shm"))

    /** Whether the database or either sibling exists. */
    suspend fun databaseExists(): Boolean = withContext(dispatchers.io) { files.any { it.exists() } }

    /** Deletes the database and its siblings. Missing files are fine; `Failure(Storage(IO))` if one remains. */
    suspend fun deleteDatabase(): VaultResult<Unit> =
        withContext(dispatchers.io) {
            files.forEach { it.delete() }
            if (files.any { it.exists() }) {
                VaultResult.Failure(VaultError.Storage(StorageProblem.IO))
            } else {
                VaultResult.Success(Unit)
            }
        }
}
