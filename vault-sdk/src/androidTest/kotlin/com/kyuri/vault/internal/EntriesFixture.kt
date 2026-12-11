package com.kyuri.vault.internal

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.internal.concurrency.VaultClock
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.internal.crypto.Argon2Kdf
import com.kyuri.vault.internal.crypto.FieldCipher
import com.kyuri.vault.internal.crypto.KeyHierarchy
import com.kyuri.vault.internal.keys.VaultKeyHolder
import com.kyuri.vault.internal.keystore.DeviceSecretProvider
import com.kyuri.vault.internal.keystore.KeystoreOutcome
import com.kyuri.vault.internal.storage.RawDatabaseKey
import com.kyuri.vault.internal.storage.RoomDatabaseOpener
import com.kyuri.vault.internal.storage.SessionStorage
import com.kyuri.vault.internal.storage.buildVaultDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import com.kyuri.vault.entries.EntryQuery
import com.kyuri.vault.entries.EntrySummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeout
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File
import java.time.YearMonth
import kotlin.time.Duration.Companion.seconds

/**
 * A real vault over Room and `sqlcipher-android` for the instrumented tests of the entries: a [SessionHost] whose
 * sessions open the database file [file], a state flow the test moves, and a [DefaultEntryRepository] over both.
 * [cipherOf] replaces the field cipher of the sessions (a test seam of `SessionStorage`).
 */
internal class EntriesFixture(
    private val context: Context,
    name: String,
    cipherOf: (VaultKeyHolder) -> FieldCipher = { FieldCipher(it) },
) {
    val file = File(context.cacheDir, "$name.db")
    val vaultKey = ByteArray(32) { (it * 11 + 5).toByte() }
    val state = MutableStateFlow<VaultState>(VaultState.Unlocked)
    var month: YearMonth = YearMonth.of(2026, 12)

    private val dispatchers = VaultDispatchers.Platform
    private val scope = CoroutineScope(SupervisorJob())
    private val hierarchy =
        KeyHierarchy(
            Argon2Kdf(dispatchers),
            object : DeviceSecretProvider {
                override suspend fun compute(salt: ByteArray): KeystoreOutcome<ByteArray> = error("unused")
            },
        )
    private val opener = RoomDatabaseOpener(context, file, dispatchers)

    val host =
        SessionHost(scope) { job, keyHolder ->
            SessionStorage(
                sessionJob = job,
                keyHolder = keyHolder,
                hierarchy = { hierarchy },
                opener = opener,
                scope = scope,
                dispatchers = dispatchers,
                clock = VaultClock.System,
                cipherOf = cipherOf,
            )
        }

    val repository = DefaultEntryRepository(host, state, dispatchers, VaultClock.System) { month }

    init {
        System.loadLibrary("sqlcipher")
        deleteFiles()
    }

    /** A cipher over the field key of this vault, to check blobs written by the repository. */
    fun fieldCipher(): FieldCipher = FieldCipher(VaultKeyHolder(hierarchy.deriveFieldKey(vaultKey)))

    /** Starts a session and moves the state to `Unlocked`, as an unlock does. */
    fun unlock(key: ByteArray = vaultKey) {
        host.startAndPublish(key.copyOf()) {
            state.value = VaultState.Unlocked
            true
        }
    }

    /** Locks like the SDK does (state first, then the session) and waits until the database is closed. */
    suspend fun lock() {
        host.lock { state.value = LOCKED }
        withTimeout(10.seconds) { host.awaitStorageClosed() }
    }

    /**
     * Runs [block] with the open database on the connection that writes (inside a transaction). `Locked` when no
     * session runs.
     */
    suspend fun <T> sql(block: (SupportSQLiteDatabase) -> T): T =
        (
            repository.withStorage {
                // Room's own transaction, so its invalidation tracker sees the writes and observed queries refresh.
                VaultResult.Success(it.database.runInTransaction<T> { block(it.database.openHelper.writableDatabase) })
            } as VaultResult.Success
        ).value

    suspend fun count(table: String): Long = sql { db -> scalar(db, "SELECT count(*) FROM $table") }

    /** Reads the file with the vault closed, with the key of this vault. */
    fun rowCounts(vararg tables: String): List<Long> {
        val raw = RawDatabaseKey.from(hierarchy.deriveDbKey(vaultKey))
        val database = buildVaultDatabase(context, file, SupportOpenHelperFactory(raw), dispatchers)
        try {
            val db = database.openHelper.writableDatabase
            return tables.map { table -> scalar(db, "SELECT count(*) FROM $table") }
        } finally {
            database.close()
            raw.fill(0)
        }
    }

    fun deleteFiles() {
        for (suffix in listOf("", "-journal", "-wal", "-shm")) File(file.path + suffix).delete()
    }

    suspend fun close() {
        host.end()
        withTimeout(10.seconds) { host.awaitStorageClosed() }
        scope.cancel()
        deleteFiles()
    }

    companion object {
        val LOCKED = VaultState.Locked(biometricEnabled = false, biometricInvalidated = false, lockout = null)
    }
}

/** The first column of the first row of [sql], as a number. */
internal fun scalar(db: SupportSQLiteDatabase, sql: String): Long =
    db.query(sql).use {
        it.moveToFirst()
        it.getLong(0)
    }

/** The lists of [DefaultEntryRepository.observeSummaries], for tests that expect no failure: a failure throws. */
internal fun DefaultEntryRepository.lists(query: EntryQuery = EntryQuery()): Flow<List<EntrySummary>> =
    observeSummaries(query).map { (it as VaultResult.Success).value }
