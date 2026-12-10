package com.kyuri.vault.internal.lockout

import com.kyuri.vault.policy.SecurityPolicy
import kotlin.time.Duration

/** The wait started by a failed attempt, and the step that records it in `vault.keys`. */
internal data class LockoutDecision(
    /** The wait to start, or `null` when the failure is still within the free attempts. */
    val wait: Duration?,
    /** Index into the schedule of the active or next wait (`lockout_step`). */
    val step: Int,
)

/**
 * Pure function of the failed-attempts counter over a [SecurityPolicy]; it holds no state and reads no clock.
 *
 * With the default policy, failures 1 to 4 have no wait, failure 5 starts `schedule[0]`, failure 6 `schedule[1]`
 * and so on, and from the 9th failure the last entry repeats. The step is a function of the counter, so it never
 * needs to be fed back in.
 */
internal class LockoutPolicy(policy: SecurityPolicy) {
    private val freeAttempts: Int = policy.freeAttempts
    private val schedule: List<Duration> = policy.lockoutSchedule.toList()
    private val lastStep: Int = schedule.lastIndex

    /** The step of the longest wait; used when the attempts counter fails its MAC check. */
    val maximumStep: Int = lastStep

    /** The longest wait; used when the attempts counter fails its MAC check. */
    val maximumWait: Duration = schedule[lastStep]

    /** The decision after [failedAttempts] failures in total, this one included. */
    fun onFailure(failedAttempts: Int): LockoutDecision {
        require(failedAttempts >= 1) { "failedAttempts must be positive" }
        if (failedAttempts < freeAttempts) return LockoutDecision(wait = null, step = 0)
        val step = minOf(failedAttempts - freeAttempts, lastStep)
        return LockoutDecision(wait = schedule[step], step = step)
    }

    /** Attempts that can still fail before a wait starts; 0 once the free attempts are used. */
    fun attemptsBeforeLockout(failedAttempts: Int): Int = maxOf(freeAttempts - failedAttempts, 0)
}
