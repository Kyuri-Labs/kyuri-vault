package com.kyuri.vault.internal.lockout

import com.kyuri.vault.internal.concurrency.VaultClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class LockoutTimerTest {
    /** Monotonic time follows the test scheduler; the wall clock is movable and must not matter. */
    private class FakeClock(private val scope: TestScope) : VaultClock {
        var bootOffset: Duration = 5.seconds
        var wall: Instant = Instant.fromEpochMilliseconds(1_700_000_000_000)
        var wallReads = 0

        override fun elapsedRealtime(): Duration = bootOffset + scope.currentTime.milliseconds

        override fun now(): Instant {
            wallReads++
            return wall
        }
    }

    private class Harness(val test: TestScope, scope: CoroutineScope) {
        val clock = FakeClock(test)
        val written = mutableListOf<Long>()
        var ended = 0
        var persistResult: () -> Boolean = { true }
        val timer =
            LockoutTimer(
                clock = clock,
                scope = scope,
                persist = {
                    written += it
                    persistResult()
                },
                onEnded = { ended++ },
            )
    }

    private fun TestScope.harness(scope: CoroutineScope = backgroundScope) = Harness(this, scope)

    @Test
    fun `a wait counts down every second and ends with null and the end signal`() =
        runTest {
            val h = harness()
            h.timer.start(5.seconds)
            runCurrent()
            assertEquals(5.seconds, h.timer.countdown.value)
            assertTrue(h.timer.isWaiting)
            advanceTimeBy(1_001)
            assertEquals(4.seconds, h.timer.countdown.value)
            advanceTimeBy(2_000)
            assertEquals(2.seconds, h.timer.countdown.value)
            assertEquals(0, h.ended)
            advanceTimeBy(2_000)
            runCurrent()
            assertNull(h.timer.countdown.value)
            assertFalse(h.timer.isWaiting)
            assertNull(h.timer.remaining())
            assertEquals(1, h.ended)
        }

    @Test
    fun `every step of the default schedule runs for its full length`() =
        runTest {
            val h = harness()
            val schedule = listOf(30.seconds, 1.minutes, 5.minutes, 15.minutes, 60.minutes)
            for (wait in schedule) {
                h.timer.start(wait)
                runCurrent()
                advanceTimeBy(wait.inWholeMilliseconds - 1)
                assertTrue(h.timer.isWaiting, "still waiting 1 ms before $wait")
                advanceTimeBy(1)
                runCurrent()
                assertFalse(h.timer.isWaiting, "finished at $wait")
            }
            assertEquals(schedule.size, h.ended)
        }

    @Test
    fun `starting a wait writes the first checkpoint before returning`() =
        runTest {
            val h = harness()
            assertEquals(CheckpointResult.WRITTEN, h.timer.start(30.seconds))
            assertEquals(listOf(30_000L), h.written)
        }

    @Test
    fun `checkpoints are rounded up to the next whole second`() =
        runTest {
            val h = harness()
            h.timer.start(60.seconds)
            advanceTimeBy(30_999)
            h.written.clear() // drop the periodic checkpoint taken at 30 s
            h.timer.checkpoint()
            assertEquals(listOf(30_000L), h.written)
            h.written.clear()
            advanceTimeBy(1)
            h.timer.checkpoint()
            assertEquals(listOf(29_000L), h.written)
        }

    @Test
    fun `29001 ms remaining is written as 30000`() =
        runTest {
            val h = harness()
            h.timer.resume(60_000)
            advanceTimeBy(30_999)
            h.timer.checkpoint()
            assertEquals(29_001.milliseconds, h.timer.remaining())
            assertEquals(30_000L, h.written.last())
        }

    @Test
    fun `a checkpoint is never below the true remaining time`() =
        runTest {
            val h = harness()
            h.timer.start(2.minutes)
            for (step in 1..500) {
                advanceTimeBy(237)
                h.timer.checkpoint()
                val truth = h.timer.remaining()!!.inWholeMilliseconds
                val written = h.written.last()
                assertTrue(written >= truth, "step $step: $written < $truth")
                assertTrue(written - truth < 1_000, "step $step rounds by less than one second")
                assertEquals(0L, written % 1_000)
            }
        }

    @Test
    fun `a running wait writes a checkpoint every 30 seconds`() =
        runTest {
            val h = harness()
            h.timer.start(5.minutes)
            assertEquals(listOf(300_000L), h.written)
            advanceTimeBy(29_999)
            assertEquals(1, h.written.size)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(listOf(300_000L, 270_000L), h.written)
            advanceTimeBy(30_000)
            runCurrent()
            assertEquals(listOf(300_000L, 270_000L, 240_000L), h.written)
        }

    @Test
    fun `checkpoint without a wait writes nothing`() =
        runTest {
            val h = harness()
            assertEquals(CheckpointResult.NOT_WAITING, h.timer.checkpoint())
            assertTrue(h.written.isEmpty())
        }

    @Test
    fun `a checkpoint that returns false keeps the wait running`() =
        runTest {
            val h = harness()
            h.persistResult = { false }
            assertEquals(CheckpointResult.FAILED, h.timer.start(40.seconds))
            advanceTimeBy(30_000)
            runCurrent()
            assertTrue(h.timer.isWaiting)
            assertEquals(10.seconds, h.timer.remaining())
            advanceTimeBy(10_000)
            runCurrent()
            assertFalse(h.timer.isWaiting)
            assertEquals(1, h.ended)
        }

    @Test
    fun `a checkpoint that throws keeps the wait and a later one succeeds`() =
        runTest {
            val h = harness()
            var calls = 0
            val timer =
                LockoutTimer(
                    clock = h.clock,
                    scope = backgroundScope,
                    persist = {
                        calls++
                        if (calls <= 2) error("disk full") else true
                    },
                    onEnded = { h.ended++ },
                )
            assertEquals(CheckpointResult.FAILED, timer.start(2.minutes))
            advanceTimeBy(30_000)
            runCurrent()
            assertEquals(2, calls)
            assertEquals(90.seconds, timer.remaining())
            assertEquals(CheckpointResult.WRITTEN, timer.checkpoint())
            assertTrue(timer.isWaiting)
        }

    // the test expects exactly this CancellationException and asserts on it
    @Suppress("SuspendFunSwallowedCancellation")
    @Test
    fun `cancellation inside the persister is rethrown`() =
        runTest {
            val h = harness()
            val timer =
                LockoutTimer(
                    clock = h.clock,
                    scope = backgroundScope,
                    persist = { throw CancellationException("cancelled") },
                    onEnded = {},
                )
            timer.resume(10_000)
            var thrown: Throwable? = null
            try {
                timer.checkpoint()
            } catch (e: CancellationException) {
                thrown = e
            }
            assertTrue(thrown is CancellationException)
        }

    @Test
    fun `cancelling the scope stops the ticking`() =
        runTest {
            val owner = Job()
            val h = harness(CoroutineScope(owner + StandardTestDispatcher(testScheduler)))
            h.timer.start(2.minutes)
            runCurrent()
            advanceTimeBy(5_000)
            val before = h.timer.countdown.value
            owner.cancel()
            runCurrent()
            advanceTimeBy(20_000)
            assertEquals(before, h.timer.countdown.value)
            assertEquals(0, h.ended)
            assertEquals(1, h.written.size)
        }

    @Test
    fun `cancel stops the wait without the end signal`() =
        runTest {
            val h = harness()
            h.timer.start(1.minutes)
            h.timer.cancel()
            advanceTimeBy(120_000)
            assertNull(h.timer.countdown.value)
            assertFalse(h.timer.isWaiting)
            assertEquals(0, h.ended)
        }

    @Test
    fun `a restart resumes from the checkpoint and is never shorter`() =
        runTest {
            val first = harness()
            first.timer.start(5.minutes)
            advanceTimeBy(100_500)
            first.timer.checkpoint()
            val checkpointed = first.written.last()
            first.timer.cancel()
            advanceTimeBy(40_000) // process dead; the real remainder keeps shrinking

            val second = harness()
            second.timer.resume(checkpointed)
            assertEquals(checkpointed.milliseconds, second.timer.remaining())
            assertTrue(second.timer.remaining()!! >= (5.minutes - 140_500.milliseconds))
            advanceTimeBy(checkpointed - 1)
            assertTrue(second.timer.isWaiting)
            advanceTimeBy(1)
            runCurrent()
            assertFalse(second.timer.isWaiting)
            assertEquals(1, second.ended)
        }

    @Test
    fun `a reboot with a new monotonic anchor never shortens the checkpointed wait`() =
        runTest {
            val first = harness()
            first.clock.bootOffset = 1_000_000.seconds
            first.timer.start(15.minutes)
            advanceTimeBy(61_000)
            first.timer.checkpoint()
            val checkpointed = first.written.last()
            first.timer.cancel()

            val second = harness()
            second.clock.bootOffset = 2.seconds // the device booted again, so elapsedRealtime restarted
            second.timer.resume(checkpointed)
            assertEquals(checkpointed.milliseconds, second.timer.remaining())
            assertTrue(second.timer.remaining()!! >= 15.minutes - 61.seconds)
            advanceTimeBy(checkpointed - 1)
            assertTrue(second.timer.isWaiting)
        }

    @Test
    fun `resuming with nothing remaining starts no wait`() =
        runTest {
            val h = harness()
            h.timer.resume(0)
            h.timer.resume(-5)
            assertFalse(h.timer.isWaiting)
            assertNull(h.timer.countdown.value)
            assertEquals(0, h.ended)
        }

    @Test
    fun `moving the wall clock a day either way has no effect`() =
        runTest {
            val h = harness()
            h.timer.start(2.minutes)
            advanceTimeBy(10_000)
            h.clock.wall = h.clock.wall + 1.days
            advanceTimeBy(10_000)
            assertEquals(100.seconds, h.timer.remaining())
            h.clock.wall = h.clock.wall - 2.days
            advanceTimeBy(10_000)
            runCurrent()
            assertEquals(90.seconds, h.timer.remaining())
            assertEquals(90.seconds, h.timer.countdown.value)
            advanceTimeBy(90_000)
            runCurrent()
            assertFalse(h.timer.isWaiting)
            assertEquals(0, h.clock.wallReads)
        }

    @Test
    fun `starting a new wait replaces the running one`() =
        runTest {
            val h = harness()
            h.timer.start(1.minutes)
            advanceTimeBy(10_000)
            h.timer.start(30.seconds)
            runCurrent()
            assertEquals(30.seconds, h.timer.countdown.value)
            advanceTimeBy(30_000)
            runCurrent()
            assertEquals(1, h.ended)
            advanceTimeBy(60_000)
            assertEquals(1, h.ended)
        }

    @Test
    fun `a non positive wait is rejected`() =
        runTest {
            val h = harness()
            var rejected = false
            try {
                h.timer.start(Duration.ZERO)
            } catch (_: IllegalArgumentException) {
                rejected = true
            }
            assertTrue(rejected)
        }
}
