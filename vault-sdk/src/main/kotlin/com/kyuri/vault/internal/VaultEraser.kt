package com.kyuri.vault.internal

import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.keys.KeysRecordHolder
import com.kyuri.vault.internal.keys.KeysStorage
import com.kyuri.vault.internal.keystore.KeystoreKey
import com.kyuri.vault.internal.storage.VaultFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Destroys the vault on this device, in the order of design D9 so that an interruption always leaves something the
 * next start recognises as a leftover (design D8, step 1):
 * 1. `vault.keys` and its recovery copy;
 * 2. the database file and its `-wal` and `-shm` siblings, once the database of the last session is closed;
 * 3. both Keystore keys.
 *
 * It runs under [NonCancellable]: once started it is not cancelled half way. Every step runs even if an earlier one
 * failed, so a failed deletion never keeps the rest of the data alive; the first failure is returned.
 *
 * The in-memory record is dropped first, so a lockout checkpoint cannot write `vault.keys` back after step 1. The
 * callers (wipe and reset, task 2.9) also cancel the lockout timer and zero the session keys.
 */
internal class VaultEraser(
    private val keys: KeysStorage,
    private val files: VaultFiles,
    private val pinKey: KeystoreKey,
    private val attemptsKey: KeystoreKey,
    private val holder: KeysRecordHolder,
    private val awaitStorageClosed: suspend () -> Unit = {},
) {
    /** `Success` when everything is gone, otherwise the first `Failure(Storage(IO))` or Keystore failure. */
    suspend fun erase(): VaultResult<Unit> =
        withContext(NonCancellable) {
            holder.clear()
            val results =
                listOf(
                    step { keys.delete() },
                    // An open database is never deleted: wait for the close of the last session (design D2).
                    step {
                        awaitStorageClosed()
                        files.deleteDatabase()
                    },
                    step { pinKey.delete() },
                    step { attemptsKey.delete() },
                )
            results.firstOrNull { it is VaultResult.Failure } ?: VaultResult.Success(Unit)
        }

    private suspend fun step(block: suspend () -> VaultResult<Unit>): VaultResult<Unit> =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception) {
            // The message is not inspected or logged; the step is reported as an I/O failure.
            VaultResult.Failure(VaultError.Storage(StorageProblem.IO))
        }
}
