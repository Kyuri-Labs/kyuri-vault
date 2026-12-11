package com.kyuri.vault.internal.storage

import android.database.sqlite.SQLiteException
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultClock
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.internal.crypto.FieldCipher
import com.kyuri.vault.internal.crypto.KeyHierarchy
import com.kyuri.vault.internal.keys.VaultKeyHolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What an entry operation works on: the open database and the cipher of the sensitive fields. */
internal class OpenStorage(private val handle: DatabaseHandle, val fields: FieldCipher) {
    val database: VaultDatabase get() = handle.database

    /** The queries of the entries. */
    val entries: EntryDao get() = database.entries()

    override fun toString(): String = "OpenStorage(***)"
}

/**
 * The database of one unlocked session (change `entries-core`, design D2). It exists so that the database, its key and
 * the field key live exactly as long as the session, and so that a lock never has to wait for, or race with, a running
 * query. One instance per [com.kyuri.vault.internal.ActiveSession].
 *
 * - **Open:** lazily, on the first [withStorage] of the session, under a `Mutex`. The DB key and the field key are
 *   derived from the session's Vault Key holder. `sqlcipher-android` keeps the reference to the raw key array and keys
 *   every connection with it, so the array lives until the close.
 * - **Leases:** every operation holds a lease until it ends. [end] (the session ended) refuses new leases and starts
 *   the close.
 * - **Close:** runs in [scope] on `io`, after the last lease returns or after [CLOSE_DEADLINE], whichever comes first.
 *   Then the raw key is zeroed and the field key released. At the deadline the database is closed with a lease still
 *   held: the connection pool closes idle connections at once and a busy one when it is released, an uncommitted
 *   transaction on it is rolled back, and a closed pool opens no new connection (checked on `sqlcipher-android` by
 *   `CloseWithBusyConnectionInstrumentedTest`). SQLCipher uses the key only when a connection opens, so zeroing it does
 *   not disturb a connection that is already open.
 * - **Lock during an operation (review H15):** every operation that is running when the session ends returns
 *   `Failure(Locked)`, also one whose commit had already finished. Its entry is stored whole, never partially.
 *
 * Key arrays (see the lifecycle notes at [openOnce]): the 32-byte DB key exists only inside [RawDatabaseKey.from]; the
 * 67-byte raw key is held in [rawKey] and zeroed by [finishClose]; the field key is held by [fieldKeys] and released
 * there.
 */
// One dependency per seam (keys, opener, scope, dispatchers, clock, cipher), and one class that owns the lease and
// close
// state: the operations and the observed flows share it, so they are not split.
@Suppress("LongParameterList", "TooManyFunctions")
internal class SessionStorage(
    private val sessionJob: Job,
    private val keyHolder: VaultKeyHolder,
    private val hierarchy: () -> KeyHierarchy,
    private val opener: DatabaseOpener,
    private val scope: CoroutineScope,
    private val dispatchers: VaultDispatchers,
    private val clock: VaultClock,
    // A seam for tests: a cipher that fails on any use proves that a code path never encrypts or decrypts.
    private val cipherOf: (VaultKeyHolder) -> FieldCipher = { FieldCipher(it) },
) {
    private val lock = Any()
    private val openMutex = Mutex()

    // Operations are children of the session job, so ending the session cancels them. The session job owns this scope.
    private val operations = CoroutineScope(sessionJob + dispatchers.default)

    private val drained = CompletableDeferred<Unit>()
    private val closed = CompletableDeferred<Unit>()

    // Completed by `end()`; watched by the flows that hold a lease.
    private val ended = CompletableDeferred<Unit>()

    // Guarded by `lock`.
    private var leases = 0
    private var sealed = false
    private var opened: OpenStorage? = null
    private var handle: DatabaseHandle? = null
    private var rawKey: ByteArray? = null
    private var fieldKeys: VaultKeyHolder? = null

    @Volatile
    private var ending = false

    /**
     * Runs [block] with the open database, as a child of the session job, holding a lease. Returns `Failure(Locked)`
     * without touching the database once the session has ended, and also for an operation that was running when it
     * ended, even if its work finished. A cancellation of the caller is rethrown. The block must not keep [OpenStorage]
     * after it returns.
     */
    suspend fun <T> withStorage(block: suspend (OpenStorage) -> VaultResult<T>): VaultResult<T> {
        if (!tryAcquire()) return locked()
        val operation = operations.async { run(block) }
        // The lease belongs to the operation, not to its caller: a hung operation keeps it after the caller left.
        operation.invokeOnCompletion { release() }
        return when (val outcome = awaitOutcome(operation)) {
            is Outcome.Done -> outcome.result
            is Outcome.Crashed -> throw outcome.error
        }
    }

    /**
     * The flow counterpart of [withStorage] (design D6): a cold flow that holds a lease for as long as it is collected.
     * Each item of the flow [block] returns is emitted as `Success`. The flow ends, with no error raised, when the
     * session ends (the collection is cancelled, which returns the lease so the close can go on) or when the
     * collector stops. A refused lease or a failed open emits one `Failure` and ends: `Locked` for a session that
     * ended, the typed storage error otherwise. A storage error while collecting emits one `Failure` and ends too.
     *
     * The key derivation and the open run on `default` and `io`; [block]'s flow is collected on `default`.
     */
    fun <T> observe(block: (OpenStorage) -> Flow<T>): Flow<VaultResult<T>> =
        channelFlow {
            if (!tryAcquire()) {
                send(locked())
                return@channelFlow
            }
            try {
                when (val storage = withContext(dispatchers.default) { openOnce() }) {
                    is VaultResult.Failure -> send(if (ending) locked() else storage)
                    is VaultResult.Success -> collectUntilEnded(storage.value, block)
                }
            } finally {
                release()
            }
        }

    @Suppress("TooGenericExceptionCaught") // see the comments on each catch
    private suspend fun <T> ProducerScope<VaultResult<T>>.collectUntilEnded(
        storage: OpenStorage,
        block: (OpenStorage) -> Flow<T>,
    ) {
        val collecting =
            launch(dispatchers.default) {
                try {
                    block(storage).collect { send(VaultResult.Success(it)) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SQLiteException) {
                    if (!ending) send(VaultResult.Failure(storageErrorOf(e)))
                } catch (@Suppress("SwallowedException") e: Exception) {
                    // After the end a closed database fails in many ways, and all are the lock; the message is not
                    // inspected or logged.
                    if (!ending) send(VaultResult.Failure(VaultError.Storage(StorageProblem.IO)))
                }
            }
        val watcher =
            launch {
                ended.await()
                collecting.cancel()
            }
        try {
            collecting.join()
        } finally {
            watcher.cancel()
        }
    }

    // Not an error path: the split between the lock and the caller's own cancellation (same as the unlock flow).
    @Suppress("SuspendFunSwallowedCancellation")
    private suspend fun <T> awaitOutcome(operation: Deferred<Outcome<T>>): Outcome<T> =
        try {
            operation.await()
        } catch (e: CancellationException) {
            operation.cancel()
            // The caller is still active, so the session cancelled the operation; otherwise the caller itself was
            // cancelled and the cancellation goes on.
            if (coroutineContext.isActive && (ending || !sessionJob.isActive)) Outcome.Done(locked()) else throw e
        }

    /**
     * Called when the session ends (synchronous, never blocks): refuses new leases and starts the close in [scope].
     * Idempotent.
     */
    fun end() {
        synchronized(lock) {
            if (ending) return
            ending = true
            if (leases == 0) drained.complete(Unit)
        }
        ended.complete(Unit)
        scope.launch(dispatchers.io) { closeWhenDrained() }
    }

    /** Whether the database is closed and both keys are gone. */
    val isClosed: Boolean get() = closed.isCompleted

    /** Completes once the database is closed and both keys are gone. Only completes after [end]. */
    suspend fun awaitClosed() = closed.await()

    private fun tryAcquire(): Boolean =
        synchronized(lock) {
            if (ending) return false
            leases++
            true
        }

    private fun release() {
        synchronized(lock) {
            leases--
            if (ending && leases == 0) drained.complete(Unit)
        }
    }

    @Suppress("TooGenericExceptionCaught") // see the comments on each catch
    private suspend fun <T> run(block: suspend (OpenStorage) -> VaultResult<T>): Outcome<T> =
        try {
            when (val storage = openOnce()) {
                is VaultResult.Failure -> Outcome.Done(if (ending) locked() else storage)
                is VaultResult.Success -> {
                    if (ending) {
                        Outcome.Done(locked())
                    } else {
                        val result = block(storage.value)
                        Outcome.Done(if (ending) locked() else result)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SQLiteException) {
            Outcome.Done(if (ending) locked() else VaultResult.Failure(storageErrorOf(e)))
        } catch (@Suppress("SwallowedException") e: Exception) {
            // After the session ended, a closed database or a released key fails in many ways: all are the lock.
            // Otherwise it is a storage failure; the message is not inspected or logged, it could carry anything.
            Outcome.Done(if (ending) locked() else VaultResult.Failure(VaultError.Storage(StorageProblem.IO)))
        } catch (e: Error) {
            // Returned instead of thrown: a failing child would cancel the session job, and with it every operation.
            Outcome.Crashed(e)
        }

    /**
     * Opens the database on the first call and returns it on every later one.
     *
     * Key lifecycle:
     * 1. [KeyHierarchy.deriveDbKey] returns a 32-byte array that [RawDatabaseKey.from] zeroes;
     * 2. `from` returns the 67-byte raw key, which is stored in [rawKey] on success and zeroed in the `finally` below
     *    on any failure, or by [finishClose] after the close;
     * 3. [KeyHierarchy.deriveFieldKey] returns a 32-byte array that the [VaultKeyHolder] in [fieldKeys] owns and zeroes
     *    on `release`.
     */
    private suspend fun openOnce(): VaultResult<OpenStorage> =
        openMutex.withLock {
            synchronized(lock) { opened }?.let { return@withLock VaultResult.Success(it) }
            if (ending) return@withLock locked()
            var raw: ByteArray? = null
            var fields: VaultKeyHolder? = null
            var handedOver = false
            try {
                val (rawNow, fieldsNow) = deriveKeys(keyHolder, hierarchy())
                raw = rawNow
                fields = fieldsNow
                // Not cancellable: a handle that Room finished opening must reach `handle` or be closed here.
                val result = withContext(NonCancellable) { opener.open(rawNow) }
                if (result is VaultResult.Failure) return@withLock result
                val database = (result as VaultResult.Success).value
                val storage = OpenStorage(database, cipherOf(fieldsNow))
                val discard =
                    synchronized(lock) {
                        if (sealed) {
                            true
                        } else {
                            opened = storage
                            handle = database
                            rawKey = rawNow
                            fieldKeys = fieldsNow
                            false
                        }
                    }
                if (discard) {
                    // The deadline passed while the database was opening: nobody will close it but us.
                    withContext(NonCancellable + dispatchers.io) { closeQuietly(database) }
                    return@withLock locked()
                }
                handedOver = true
                VaultResult.Success(storage)
            } finally {
                if (!handedOver) {
                    raw?.fill(0)
                    fields?.release()
                }
            }
        }

    private suspend fun closeWhenDrained() {
        try {
            val start = clock.elapsedRealtime()
            while (!drained.isCompleted) {
                val remaining = CLOSE_DEADLINE - (clock.elapsedRealtime() - start)
                if (remaining <= Duration.ZERO) break
                withTimeoutOrNull(remaining) { drained.await() }
            }
        } finally {
            // Also when the scope is cancelled: the keys never outlive the close.
            withContext(NonCancellable) { finishClose() }
        }
    }

    /** Closes the database, then zeroes the raw key and releases the field key, whatever the close did. */
    private fun finishClose() {
        val database: DatabaseHandle?
        val raw: ByteArray?
        val fields: VaultKeyHolder?
        synchronized(lock) {
            sealed = true
            database = handle
            raw = rawKey
            fields = fieldKeys
            handle = null
            rawKey = null
            fieldKeys = null
            opened = null
        }
        try {
            database?.let { closeQuietly(it) }
        } finally {
            raw?.fill(0)
            fields?.release()
            closed.complete(Unit)
        }
    }

    override fun toString(): String = "SessionStorage(***)"

    private sealed interface Outcome<out T> {
        class Done<T>(val result: VaultResult<T>) : Outcome<T>

        class Crashed(val error: Error) : Outcome<Nothing>
    }

    internal companion object {
        /** How long the close waits for the leases, on the monotonic clock, before it closes anyway. */
        val CLOSE_DEADLINE: Duration = 2.seconds
    }
}

private fun <T> locked(): VaultResult<T> = VaultResult.Failure(VaultError.Locked)

/**
 * The raw SQLCipher key and the holder of the field key, both derived from [vaultKey]. The caller owns both: it
 * zeroes the raw key and releases the holder. The 32-byte DB key never leaves [RawDatabaseKey.from], which zeroes it.
 */
private fun deriveKeys(vaultKey: VaultKeyHolder, derivation: KeyHierarchy): Pair<ByteArray, VaultKeyHolder> {
    val dbKey = vaultKey.use { derivation.deriveDbKey(it) }
    val raw = RawDatabaseKey.from(dbKey)
    try {
        return raw to VaultKeyHolder(vaultKey.use { derivation.deriveFieldKey(it) })
    } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
        raw.fill(0)
        throw e
    }
}

private fun closeQuietly(database: DatabaseHandle) {
    try {
        database.close()
    } catch (@Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception) {
        // The database is gone either way, and the keys are zeroed by the caller; nothing from the message is kept.
    }
}
