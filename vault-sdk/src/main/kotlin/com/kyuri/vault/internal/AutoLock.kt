package com.kyuri.vault.internal

import com.kyuri.vault.VaultState
import com.kyuri.vault.internal.concurrency.VaultClock
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.internal.lockout.LockoutTimer
import com.kyuri.vault.internal.state.VaultStateMachine
import com.kyuri.vault.session.LockReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds

private const val NONE = Long.MIN_VALUE

/**
 * Idle timeout, background timeout and interaction tracking (design D7). Times come from
 * [VaultClock.elapsedRealtime], never the wall clock.
 *
 * - **Interaction.** [onUserInteraction] stores the time in an [AtomicLong]: no allocation, no lock, no coroutine,
 *   so the app can call it on every touch or keystroke. It only records while a session runs. Starting a session
 *   counts as an interaction.
 * - **Idle timer.** [watch] launches one coroutine as a child of the session's job, so locking (which cancels the
 *   job) stops it. It sleeps until `lastInteraction + autoLock`, re-reads both, and loops while interactions move the
 *   deadline. At the deadline it locks with `IDLE_TIMEOUT`, restricted to its own session: a coroutine that is
 *   already past its last suspension point when the job is cancelled still cannot lock a newer session, because
 *   [VaultLocker.lock] compares the session instance, not only the job state.
 * - **Background.** [onStop] records the time, and writes the lockout checkpoint if a wait runs (off the main
 *   thread). [onStart] runs on the main thread, synchronously, and locks with `BACKGROUND_TIMEOUT` when the stay was
 *   at least `autoLock`; a shorter stay does nothing and leaves the idle deadline alone. It compares clock readings
 *   only, so it also works for a process that was frozen while in the background and ran no timer.
 *
 * [autoLock] reads the stored setting on each use (the policy default when there is no record or its MAC failed; the
 * loader has already substituted it then). It is only called while `Unlocked`, when the runtime exists, so it does
 * no disk work.
 */
@Suppress("LongParameterList") // one collaborator per concern of the auto-lock; each has its own test seam
internal class AutoLock(
    private val clock: VaultClock,
    private val scope: CoroutineScope,
    private val dispatchers: VaultDispatchers,
    private val machine: VaultStateMachine,
    private val timer: LockoutTimer,
    private val locker: VaultLocker,
    private val autoLock: () -> Duration,
) {
    private val lastInteraction = AtomicLong(NONE)
    private val backgroundAt = AtomicLong(NONE)

    /** Records an interaction; ignored when no session runs. */
    fun onUserInteraction(running: Boolean) {
        if (running) lastInteraction.set(clock.elapsedRealtime().inWholeNanoseconds)
    }

    /** Starts the idle timer of [session]; the start counts as an interaction. */
    fun watch(session: ActiveSession) {
        lastInteraction.set(clock.elapsedRealtime().inWholeNanoseconds)
        scope.launch(session.job) { idle(session) }
    }

    private suspend fun idle(session: ActiveSession) {
        while (true) {
            val deadline = lastInteraction.get().nanoseconds + autoLock()
            val left = deadline - clock.elapsedRealtime()
            if (left <= Duration.ZERO) {
                locker.lock(LockReason.IDLE_TIMEOUT, only = session)
                return
            }
            delay(left)
        }
    }

    /** `ON_STOP` of the process: remember when, and checkpoint a running lockout wait. */
    fun onStop() {
        backgroundAt.set(clock.elapsedRealtime().inWholeNanoseconds)
        if (timer.isWaiting) {
            // The checkpoint writes `vault.keys`, so it never runs on the main thread.
            scope.launch(dispatchers.io) { timer.checkpoint() }
        }
    }

    /** `ON_START` of the process, on the main thread: locks when the stay in the background reached `autoLock`. */
    fun onStart() {
        val stoppedAt = backgroundAt.getAndSet(NONE)
        if (stoppedAt == NONE || machine.state.value != VaultState.Unlocked) return
        val away = clock.elapsedRealtime() - stoppedAt.nanoseconds
        if (away >= autoLock()) locker.lock(LockReason.BACKGROUND_TIMEOUT)
    }
}
