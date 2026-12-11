package com.kyuri.vault.internal.storage

import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError

/**
 * Maps a SQLite failure to the typed error (design D5): a full disk is [StorageProblem.DISK_FULL], every other SQLite
 * error is [StorageProblem.DATABASE]. Nothing from the exception (message, SQL, path) reaches the error: the driver's
 * text could carry file names or data.
 */
internal fun storageErrorOf(exception: SQLiteException): VaultError.Storage =
    VaultError.Storage(
        if (exception is SQLiteFullException) StorageProblem.DISK_FULL else StorageProblem.DATABASE,
    )
