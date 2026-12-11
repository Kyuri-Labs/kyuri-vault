package com.kyuri.vault.internal.storage

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import kotlinx.coroutines.withContext
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File

/**
 * Opens an encrypted SQLCipher database with a raw key (design D8).
 *
 * - `System.loadLibrary("sqlcipher")` runs once per process, before the first open.
 * - The helper comes from `SupportOpenHelperFactory(rawKey)`. `sqlcipher-android` keeps the array reference and
 *   keys every connection it opens with it, so [rawKey] stays alive while the database is open and is zeroed
 *   only after [EncryptedDatabase.close] returns.
 * - Opening with a wrong key fails with [VaultError.Storage] and [StorageProblem.DATABASE].
 *
 * Room arrives in a later change; the helper is a plain `SupportSQLiteOpenHelper`, which Room accepts.
 */
internal class SqlCipherFactory(
    private val dispatchers: VaultDispatchers,
) {
    /**
     * Opens (and creates, if absent) the database file [file] on `dispatchers.io`.
     *
     * [rawKey] is a 67-byte array from [RawDatabaseKey.from]. This call takes ownership of it: it is zeroed when
     * the returned [EncryptedDatabase] is closed, or right here if the open fails.
     *
     * @throws IllegalArgumentException if [rawKey] does not have [RawDatabaseKey.ENCODED_LENGTH] bytes.
     */
    suspend fun open(
        context: Context,
        file: File,
        rawKey: ByteArray,
        callback: SupportSQLiteOpenHelper.Callback,
    ): VaultResult<EncryptedDatabase> {
        require(rawKey.size == RawDatabaseKey.ENCODED_LENGTH) { "raw key must be 67 bytes" }
        var opened: EncryptedDatabase? = null
        var handedOver = false
        try {
            val database = withContext(dispatchers.io) {
                openBlocking(context, file, rawKey, callback).also { opened = it }
            }
            handedOver = database != null
            return if (database != null) {
                VaultResult.Success(database)
            } else {
                VaultResult.Failure(VaultError.Storage(StorageProblem.DATABASE))
            }
        } finally {
            // Not handed over: the open failed, or the caller was cancelled after it finished. Close what was
            // opened and zero the key; the caller never sees either.
            if (!handedOver) {
                opened?.close()
                rawKey.fill(0)
            }
        }
    }

    private fun openBlocking(
        context: Context,
        file: File,
        rawKey: ByteArray,
        callback: SupportSQLiteOpenHelper.Callback,
    ): EncryptedDatabase? {
        loadLibraryOnce()
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(file.path)
            .callback(callback)
            .build()
        val helper = SupportOpenHelperFactory(rawKey).create(configuration)
        return try {
            EncryptedDatabase(helper, helper.writableDatabase, rawKey)
        } catch (_: SQLiteException) {
            // Wrong key ("file is not a database") or a database that cannot be used: no detail is kept.
            helper.close()
            null
        } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
            // Any other failure is a programming error and propagates, but the helper is never left open.
            helper.close()
            throw e
        }
    }

    internal companion object {
        private val libraryLoaded: Unit by lazy { System.loadLibrary("sqlcipher") }

        /** Loads the native library once per process; every open path calls it before the first open. */
        fun loadLibraryOnce() = libraryLoaded
    }
}

/**
 * An open encrypted database. [close] closes the helper and then zeroes the raw key it was opened with.
 * Blocking: call it from the `io` dispatcher.
 */
internal class EncryptedDatabase(
    private val helper: SupportSQLiteOpenHelper,
    val database: SupportSQLiteDatabase,
    private val rawKey: ByteArray,
) : AutoCloseable {
    override fun close() {
        try {
            helper.close()
        } finally {
            rawKey.fill(0)
        }
    }

    override fun toString(): String = "EncryptedDatabase(***)"
}
