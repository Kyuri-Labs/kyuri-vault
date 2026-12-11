package com.kyuri.vault.internal

import com.kyuri.vault.internal.keys.VaultKeyHolder
import com.kyuri.vault.internal.storage.SessionStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * One unlocked session: the Vault Key holder, the `Job` that owns the session's coroutines (design D7) and the
 * [SessionStorage] of its database. Ending it refuses new storage leases and starts the close, cancels the job and
 * zeroes the key. The Vault Key goes last, which is safe: the storage derives its keys under a lease and treats a
 * released Vault Key as the lock.
 */
internal class ActiveSession(
    val epoch: Long,
    val job: Job,
    val keyHolder: VaultKeyHolder,
    val storage: SessionStorage,
) {
    fun end() {
        storage.end()
        job.cancel()
        keyHolder.release()
    }

    override fun toString(): String = "ActiveSession(epoch=$epoch)"
}

/**
 * Owns the current [ActiveSession] and the session epoch (design D7). The epoch changes every time a session starts
 * or ends, so an operation that began under an older epoch can tell that the vault was locked meanwhile.
 *
 * Creation starts the first session (task 2.6) and unlock starts later ones ([startIfUnchanged], task 2.7); lock and
 * auto-lock use [lock] (tasks 2.7 and 2.8). [start], [startIfUnchanged] and [end] are called with the vault `Mutex`
 * held, except a lock, which is synchronous and also ends the session. Every change of the session is serialized
 * on this object, so a lock and an unlock commit never interleave.
 */
internal class SessionHost(
    private val vaultScope: CoroutineScope,
    private val newStorage: (job: Job, keyHolder: VaultKeyHolder) -> SessionStorage,
) {
    private val epochCounter = AtomicLong()

    // Storages of ended sessions whose database is not closed yet; wipe and reset wait for them (design D2).
    private val closing: MutableSet<SessionStorage> = ConcurrentHashMap.newKeySet()

    @Volatile
    private var active: ActiveSession? = null

    /**
     * Called, inside [start]'s critical section, with every session that starts (the auto-lock idle timer hooks in
     * here). It must only launch work in the session's job: it must not block, suspend or take other locks. Set once
     * while the vault is built.
     */
    @Volatile
    var onStarted: (ActiveSession) -> Unit = {}

    /** The current epoch; changes on every [start] and [end]. */
    val epoch: Long get() = epochCounter.get()

    /** The running session, or `null` while the vault is not unlocked. */
    val current: ActiveSession? get() = active

    /**
     * Starts a session that takes ownership of [vaultKey] (the 32-byte array itself, not a copy): the holder zeroes
     * it when the session ends. A session that is still running is ended first.
     */
    @Synchronized
    fun start(vaultKey: ByteArray): ActiveSession {
        end()
        val job = Job(vaultScope.coroutineContext[Job])
        val keyHolder = VaultKeyHolder(vaultKey)
        val session = ActiveSession(
            epoch = epochCounter.incrementAndGet(),
            job = job,
            keyHolder = keyHolder,
            storage = newStorage(job, keyHolder),
        )
        active = session
        onStarted(session)
        return session
    }

    /** Ends the running session, if any: cancels its job and zeroes the key. */
    @Synchronized
    fun end() {
        val session = active ?: return
        active = null
        epochCounter.incrementAndGet()
        closing.removeAll { it.isClosed }
        closing += session.storage
        session.end()
    }

    /**
     * Suspends until the database of every ended session is closed and its keys are gone (at most the close deadline
     * after the end). Wipe and reset call it before they delete the database files.
     */
    suspend fun awaitStorageClosed() {
        for (storage in closing.toList()) {
            storage.awaitClosed()
            closing -= storage
        }
    }

    /**
     * Starts a session for [vaultKey] only if no session started or ended since [expectedEpoch] was read, then
     * runs [publish] (the state change) in the same critical section. Returns `false` when the epoch changed or
     * [publish] refused; the session is not left running and the caller still owns [vaultKey] and zeroes it.
     * Returns `true` when the session took ownership of the array.
     */
    @Synchronized
    fun startIfUnchanged(expectedEpoch: Long, vaultKey: ByteArray, publish: () -> Boolean): Boolean {
        if (epochCounter.get() != expectedEpoch) return false
        return startAndPublish(vaultKey, publish)
    }

    /**
     * Starts a session for [vaultKey] and runs [publish] (the state change) in the same critical section, so a
     * [lock] from another thread cannot end the session between the two and leave `Unlocked` over a zeroed key.
     * Returns `false` when [publish] refused; the session is then ended (zeroing the array).
     */
    @Synchronized
    fun startAndPublish(vaultKey: ByteArray, publish: () -> Boolean): Boolean {
        start(vaultKey)
        val published = publish()
        if (!published) end()
        return published
    }

    /**
     * Locks (design D7): always increments the epoch, even when no session runs (an unlock in flight must not
     * commit after the user locked), runs [moveState], which moves the state, and then ends the session if any
     * (zeroing the key), all inside the critical section. Synchronous; it never suspends or waits for the vault
     * `Mutex`.
     *
     * With [only] set (the idle timer and the background check pass the session they belong to), nothing happens
     * unless that session is still the running one, so a late timer cannot lock a newer session and cannot cancel
     * an unlock in flight by bumping the epoch. Returns `true` when the lock ran.
     */
    @Synchronized
    fun lock(only: ActiveSession? = null, moveState: () -> Unit): Boolean {
        if (only != null && active !== only) return false
        epochCounter.incrementAndGet()
        // The state moves first, so nothing observes `Unlocked` over a key that is already zero.
        moveState()
        end()
        return true
    }
}
