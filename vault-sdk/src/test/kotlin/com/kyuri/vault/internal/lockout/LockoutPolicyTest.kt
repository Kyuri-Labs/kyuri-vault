package com.kyuri.vault.internal.lockout

import com.kyuri.vault.policy.SecurityPolicy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class LockoutPolicyTest {
    private val default = LockoutPolicy(SecurityPolicy.DEFAULT)

    @Test
    fun `failures 1 to 4 start no wait`() {
        for (failed in 1..4) {
            val decision = default.onFailure(failed)
            assertNull(decision.wait, "failure $failed")
            assertEquals(0, decision.step)
        }
    }

    @Test
    fun `failures 5 to 8 walk the schedule step by step`() {
        val expected = listOf(30.seconds, 1.minutes, 5.minutes, 15.minutes)
        expected.forEachIndexed { index, wait ->
            val decision = default.onFailure(5 + index)
            assertEquals(wait, decision.wait)
            assertEquals(index, decision.step)
        }
    }

    @Test
    fun `from the 9th failure the last wait repeats`() {
        for (failed in 9..200) {
            val decision = default.onFailure(failed)
            assertEquals(1.hours, decision.wait, "failure $failed")
            assertEquals(4, decision.step)
        }
    }

    @Test
    fun `fewer free attempts start the wait earlier`() {
        val policy = LockoutPolicy(SecurityPolicy(freeAttempts = 3, wipeAtAttempt = 10))
        assertNull(policy.onFailure(2).wait)
        assertEquals(30.seconds, policy.onFailure(3).wait)
        assertEquals(1.minutes, policy.onFailure(4).wait)
        assertEquals(5.minutes, policy.onFailure(5).wait)
        assertEquals(15.minutes, policy.onFailure(6).wait)
        assertEquals(1.hours, policy.onFailure(7).wait)
        assertEquals(1.hours, policy.onFailure(9).wait)
    }

    @Test
    fun `a single free attempt waits from the first failure`() {
        val policy = LockoutPolicy(SecurityPolicy(freeAttempts = 1, wipeAtAttempt = 10))
        assertEquals(30.seconds, policy.onFailure(1).wait)
        assertEquals(1.hours, policy.onFailure(5).wait)
    }

    @Test
    fun `a longer schedule is followed and its last entry repeats`() {
        val schedule = listOf(1.minutes, 2.minutes, 10.minutes, 30.minutes, 2.hours)
        val policy = LockoutPolicy(SecurityPolicy(lockoutSchedule = schedule))
        assertEquals(1.minutes, policy.onFailure(5).wait)
        assertEquals(30.minutes, policy.onFailure(8).wait)
        assertEquals(2.hours, policy.onFailure(9).wait)
        assertEquals(2.hours, policy.onFailure(50).wait)
        assertEquals(2.hours, policy.maximumWait)
        assertEquals(4, policy.maximumStep)
    }

    @Test
    fun `maximum wait is the last step of the default schedule`() {
        assertEquals(1.hours, default.maximumWait)
        assertEquals(4, default.maximumStep)
    }

    @Test
    fun `attempts before lockout count down to zero and stay there`() {
        assertEquals(5, default.attemptsBeforeLockout(0))
        assertEquals(4, default.attemptsBeforeLockout(1))
        assertEquals(1, default.attemptsBeforeLockout(4))
        assertEquals(0, default.attemptsBeforeLockout(5))
        assertEquals(0, default.attemptsBeforeLockout(12))
        assertEquals(1, LockoutPolicy(SecurityPolicy(freeAttempts = 3)).attemptsBeforeLockout(2))
    }

    @Test
    fun `a counter below one is rejected`() {
        assertThrows(IllegalArgumentException::class.java) { default.onFailure(0) }
    }
}
