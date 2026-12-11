package com.kyuri.vault.internal.storage

import android.content.Context
import android.database.sqlite.SQLiteException
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import kotlinx.coroutines.withContext
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File

/** An open [VaultDatabase]. [close] is blocking: call it from the `io` dispatcher. */
internal interface DatabaseHandle : AutoCloseable {
    val database: VaultDatabase
}

/**
 * Opens the vault database with the raw key [SessionStorage] holds. It exists as a seam because the SQLCipher native
 * library does not run on the JVM, so the unit tests of the session lifecycle use a fake; the production
 * implementation is [RoomDatabaseOpener].
 *
 * Contract: the opener never zeroes or keeps [rawKey] beyond the helper that needs it (the caller owns it and zeroes it
 * after [DatabaseHandle.close]). A successful result owns an open database that the caller must close; the caller
 * runs the open under `NonCancellable`, so a handle is never dropped half way.
 */
internal fun interface DatabaseOpener {
    suspend fun open(rawKey: ByteArray): VaultResult<DatabaseHandle>

    companion object {
        /** For a vault built without a database location (tests that never touch entries). */
        val Unavailable: DatabaseOpener =
            DatabaseOpener { VaultResult.Failure(VaultError.Storage(StorageProblem.DATABASE)) }
    }
}

/**
 * The production opener: Room over `sqlcipher-android` (design D1). The first open creates the file and the schema; a
 * wrong key, a damaged file or a full disk becomes a typed failure through [storageErrorOf], and the database is never
 * left open.
 */
internal class RoomDatabaseOpener(
    private val context: Context,
    private val file: File,
    private val dispatchers: VaultDispatchers,
) : DatabaseOpener {
    /** @throws IllegalArgumentException if [rawKey] does not have [RawDatabaseKey.ENCODED_LENGTH] bytes. */
    override suspend fun open(rawKey: ByteArray): VaultResult<DatabaseHandle> {
        require(rawKey.size == RawDatabaseKey.ENCODED_LENGTH) { "raw key must be 67 bytes" }
        return withContext(dispatchers.io) { openBlocking(rawKey) }
    }

    private fun openBlocking(rawKey: ByteArray): VaultResult<DatabaseHandle> {
        SqlCipherFactory.loadLibraryOnce()
        val database = buildVaultDatabase(context, file, SupportOpenHelperFactory(rawKey), dispatchers)
        return try {
            // Room opens lazily; touching the writable database creates the file and validates the key now.
            database.openHelper.writableDatabase
            VaultResult.Success(RoomHandle(database))
        } catch (e: SQLiteException) {
            database.close()
            VaultResult.Failure(storageErrorOf(e))
        } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
            // Any other failure is a programming error and propagates, but the database is never left open.
            database.close()
            throw e
        }
    }

    private class RoomHandle(override val database: VaultDatabase) : DatabaseHandle {
        override fun close() = database.close()

        override fun toString(): String = "DatabaseHandle(***)"
    }
}
