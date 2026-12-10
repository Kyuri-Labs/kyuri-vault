package com.kyuri.vault.internal.lockout

import com.kyuri.vault.internal.concurrency.VaultClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val TICK: Duration = 1.seconds
private val CHECKPOINT_INTERVAL: Duration = 30.seconds
private const val NANOS_PER_SECOND = 1_000_000_000L
private const val MILLIS_PER_SECOND = 1_000L

/** Outcome of one checkpoint write; a failure never affects the running wait. */
internal enum class CheckpointResult { WRITTEN, FAILED, NOT_WAITING }

/**
 * The running lockout wait. It is anchored to [VaultClock.elapsedRealtime] and never reads the wall clock, so
 * changing the date cannot shorten it.
 *
 * - [countdown] ticks once per second in [scope] and emits `null` when no wait runs.
 * - [persist] receives the remaining time in milliseconds, rounded up to a whole second so a checkpoint is never
 *   below the true remaining time. It runs when a wait starts, every 30 seconds and on [checkpoint]. It returns
 *   `true` when the value is durable. A `false` or a thrown exception is a failed checkpoint: the wait keeps
 *   running, and only `CancellationException` propagates.
 * - [onEnded] is called, in [scope], when a wait runs out.
 *
 * After a restart or reboot the caller [resume]s from the last checkpoint against the new monotonic anchor, so the
 * wait can be longer than the real remainder by at most one checkpoint interval and never shorter.
 *
 * [start], [resume] and [cancel] are meant to be called under the vault mutex; queries are safe from any thread.
 */
internal class LockoutTimer(
    private val clock: VaultClock,
    private val scope: CoroutineScope,
    private val persist: suspend (remainingMs: Long) -> Boolean,
    private val onEnded: () -> Unit,
) {
    private val mutableCountdown = MutableStateFlow<Duration?>(null)

    /** Remaining wait, refreshed every second; `null` when there is none. */
    val countdown: StateFlow<Duration?> = mutableCountdown.asStateFlow()

    // endsAt, generation and ticker change together under `stateLock`. The generation tells a ticker whose wait
    // was replaced (it may be past its last suspension point, where cancel() cannot stop it) that it must not end
    // the newer wait.
    private val stateLock = Any()

    @Volatile private var endsAt: Duration? = null
    private var generation = 0L
    private var ticker: Job? = null
    private val checkpointLock = Mutex()

    /** True while a wait is active. */
    val isWaiting: Boolean get() = remaining() != null

    /** Remaining wait, or `null` when there is none or it has run out. */
    fun remaining(): Duration? {
        val end = endsAt ?: return null
        val left = end - clock.elapsedRealtime()
        return if (left > Duration.ZERO) left else null
    }

    /** Starts a new [wait] and writes its first checkpoint before returning. Replaces any running wait. */
    suspend fun start(wait: Duration): CheckpointResult {
        require(wait > Duration.ZERO) { "wait must be positive" }
        begin(wait)
        return checkpoint()
    }

    /** Continues a wait from a persisted [remainingMs]; does nothing when it is zero or negative. */
    fun resume(remainingMs: Long) {
        if (remainingMs <= 0L) return
        begin(remainingMs.milliseconds)
    }

    /** Stops the wait without signalling its end. */
    fun cancel() {
        synchronized(stateLock) {
            generation++
            ticker?.cancel()
            ticker = null
            endsAt = null
            mutableCountdown.value = null
        }
    }

    /** Writes the remaining time now (for `ON_STOP`); a no-op when no wait runs. */
    suspend fun checkpoint(): CheckpointResult =
        checkpointLock.withLock {
            val left = remaining() ?: return CheckpointResult.NOT_WAITING
            if (write(roundUpToSecondMillis(left))) CheckpointResult.WRITTEN else CheckpointResult.FAILED
        }

    private fun begin(wait: Duration) {
        synchronized(stateLock) {
            ticker?.cancel()
            val begun = clock.elapsedRealtime()
            val current = ++generation
            endsAt = begun + wait
            mutableCountdown.value = wait
            ticker = scope.launch { tick(begun, current) }
        }
    }

    private suspend fun tick(begun: Duration, current: Long) {
        var lastCheckpoint = begun
        while (true) {
            val left = remaining()
            if (left == null) {
                finish(current)
                return
            }
            mutableCountdown.value = left
            delay(minOf(TICK, left))
            if (clock.elapsedRealtime() - lastCheckpoint >= CHECKPOINT_INTERVAL) {
                lastCheckpoint = clock.elapsedRealtime()
                checkpoint()
            }
        }
    }

    /** Ends the wait of [current]; does nothing if a newer wait or a cancel replaced it. */
    private fun finish(current: Long) {
        synchronized(stateLock) {
            if (generation != current) return
            endsAt = null
            ticker = null
            mutableCountdown.value = null
        }
        onEnded()
    }

    private suspend fun write(remainingMs: Long): Boolean =
        try {
            persist(remainingMs)
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception) {
            // A failed checkpoint must not shorten or lose the wait; the message is not inspected or logged.
            false
        }

    private fun roundUpToSecondMillis(left: Duration): Long {
        val seconds = (left.inWholeNanoseconds + NANOS_PER_SECOND - 1) / NANOS_PER_SECOND
        return seconds * MILLIS_PER_SECOND
    }
}
