package com.kyuri.vault.internal.storage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import java.io.File

/**
 * The vault database, schema version 1 (`oss-local-database.md` sections 4 and 8): the common `entries` table and one
 * detail table per entry type.
 *
 * - Internal: the app never sees it, and the SDK never exposes its entities.
 * - `exportSchema = true`: the schema JSON goes to `vault-sdk/schemas/` (Room Gradle plugin) and is committed.
 * - [VaultDatabaseCallback] creates the constraint triggers ([VaultConstraints]) and sets the pragmas on every open.
 * - No destructive migration is ever configured: losing data on an update is unacceptable.
 */
@Database(
    entities = [
        EntryEntity::class,
        LoginDetailsEntity::class,
        CardDetailsEntity::class,
        WifiDetailsEntity::class,
        NoteDetailsEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
internal abstract class VaultDatabase : RoomDatabase() {
    abstract fun entries(): EntryDao
}

/**
 * Builds the [VaultDatabase] at [file] on top of [openHelperFactory], which is the SQLCipher factory in production
 * (`SupportOpenHelperFactory` with the raw database key). Room runs its queries on `dispatchers.io`, so no Room
 * executor escapes the injected dispatchers. Nothing is opened until the first query.
 *
 * The caller owns the returned database and closes it; the raw key behind [openHelperFactory] must stay alive until
 * then.
 */
internal fun buildVaultDatabase(
    context: Context,
    file: File,
    openHelperFactory: SupportSQLiteOpenHelper.Factory,
    dispatchers: VaultDispatchers,
): VaultDatabase =
    Room.databaseBuilder(context, VaultDatabase::class.java, file.path)
        .openHelperFactory(openHelperFactory)
        .addCallback(VaultDatabaseCallback())
        .setQueryCoroutineContext(dispatchers.io)
        .build()
