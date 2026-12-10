package com.kyuri.vault.internal

import com.kyuri.vault.VaultConfig
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.internal.keys.AttemptsMac
import com.kyuri.vault.internal.keys.KeysFileLoad
import com.kyuri.vault.internal.keystore.KeystoreOutcome
import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.policy.AutoLockTimeout
import com.kyuri.vault.session.LockReason
import com.kyuri.vault.session.UnlockResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Lock, idle timeout, background timeout and memory cleared (design D7, task 2.8), in virtual time. Tests that
 * simulate a frozen process use a [TestClock] that jumps without any scheduler time passing; they never call
 * `advanceUntilIdle` while a session runs, because the idle timer then re-arms forever against a frozen clock.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LargeClass")
class AutoLockTest {
    @TempDir
    lateinit var dir: File

    private val good = "385386"
    private val bad = "385395"

    private fun input(digits: String): PinInput = PinInput(6).also { pin -> digits.forEach { pin.append(it - '0') } }

    private fun TestScope.fixture(clock: TestClock? = null): VaultFixture =
        VaultFixture(this, dir, VaultConfig(), clockOverride = clock).also {
            it.pinKey.present = false
            it.attemptsKey.present = false
            runCurrent()
        }

    /** Creates the vault, which leaves it `Unlocked` with a running session. */
    private fun TestScope.created(clock: TestClock? = null): VaultFixture {
        val fx = fixture(clock)
        var result: VaultResult<Unit>? = null
        backgroundScope.launch {
            result = input(good).use { p -> input(good).use { c -> fx.vault.setup.create(p, c, true) } }
        }
        runCurrent()
        assertEquals(VaultResult.Success(Unit), result)
        assertEquals(VaultState.Unlocked, fx.vault.state.value)
        return fx
    }

    private suspend fun TestScope.unlock(vault: DefaultKyuriVault): UnlockResult {
        var result: UnlockResult? = null
        backgroundScope.launch { result = input(good).use { vault.session.unlockWithPin(it) } }
        runCurrent()
        return checkNotNull(result)
    }

    /** A vault created and then locked by hand: state `Locked`, nothing running. */
    private fun TestScope.locked(clock: TestClock? = null): VaultFixture =
        created(clock).also {
            it.vault.session.lock()
            assertTrue(it.vault.state.value is VaultState.Locked)
        }

    /** The stored record gets [autoLock], then a second vault starts over the same storage, as after a restart. */
    private suspend fun TestScope.restartWith(fx: VaultFixture, autoLock: AutoLockTimeout): DefaultKyuriVault {
        val record = (fx.keys.load as KeysFileLoad.Valid).record.copy(autoLock = autoLock)
        fx.keys.stored((AttemptsMac(fx.attemptsKey).seal(record) as KeystoreOutcome.Success).value)
        val vault = DefaultKyuriVault(
            dispatchers = fx.dispatchers,
            clock = fx.clock,
            config = VaultConfig(),
            lifecycle = fx.lifecycle,
            resources = {
                VaultResources(
                    fx.keys,
                    com.kyuri.vault.internal.storage.VaultFiles(fx.databaseFile, fx.dispatchers),
                    fx.pinKey,
                    fx.attemptsKey,
                    fx.hierarchy,
                    fx.wrapper,
                )
            },
        )
        runCurrent()
        return vault
    }

    private fun TestScope.passes(time: kotlin.time.Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    // --- Idle timeout ---

    @Test
    fun `the default idle time is 1 minute, not before`() =
        runTest {
            val fx = created()

            passes(59_999.milliseconds)
            assertEquals(VaultState.Unlocked, fx.vault.state.value)
            passes(1.milliseconds)

            assertTrue(fx.vault.state.value is VaultState.Locked)
            assertNull(fx.vault.sessions.current)
        }

    @Test
    fun `interactions keep pushing the idle deadline`() =
        runTest {
            val fx = created()

            passes(50.seconds)
            fx.vault.session.onUserInteraction()
            passes(59_999.milliseconds)
            assertEquals(VaultState.Unlocked, fx.vault.state.value)
            fx.vault.session.onUserInteraction()
            passes(59_999.milliseconds)
            assertEquals(VaultState.Unlocked, fx.vault.state.value)
            passes(1.milliseconds)

            assertTrue(fx.vault.state.value is VaultState.Locked)
        }

    @Test
    fun `a stored auto-lock of 5 minutes is honored`() =
        runTest {
            val fx = locked()
            val vault = restartWith(fx, AutoLockTimeout.MINUTES_5)
            assertEquals(UnlockResult.Success, unlock(vault))

            passes(5.minutes - 1.milliseconds)
            assertEquals(VaultState.Unlocked, vault.state.value)
            passes(1.milliseconds)

            assertTrue(vault.state.value is VaultState.Locked)
        }

    @Test
    fun `an unlock starts the idle count again from the unlock`() =
        runTest {
            val fx = locked()
            passes(10.minutes)
            assertEquals(UnlockResult.Success, unlock(fx.vault))

            passes(59_999.milliseconds)
            assertEquals(VaultState.Unlocked, fx.vault.state.value)
            passes(1.milliseconds)
            assertTrue(fx.vault.state.value is VaultState.Locked)
        }

    @Test
    fun `onUserInteraction outside Unlocked has no effect`() =
        runTest {
            val fx = fixture()
            val epoch = fx.vault.sessions.epoch
            fx.vault.session.onUserInteraction()
            assertEquals(VaultState.NotCreated, fx.vault.state.value)
            assertEquals(epoch, fx.vault.sessions.epoch)

            val locked = locked()
            val before = locked.vault.state.value
            locked.vault.session.onUserInteraction()
            passes(10.minutes)
            assertEquals(before, locked.vault.state.value)
            assertNull(locked.vault.sessions.current)
        }

    // --- Background ---

    @Test
    fun `a return after the auto-lock time locks before anything else, with the process frozen`() =
        runTest {
            val clock = TestClock()
            val fx = created(clock)

            fx.lifecycle.stop()
            clock.elapsed += 1.minutes // frozen: no virtual time passes and no timer runs
            fx.lifecycle.start()

            assertTrue(fx.vault.state.value is VaultState.Locked)
            assertNull(fx.vault.sessions.current)
        }

    @Test
    fun `a short background stay does not lock and leaves the idle deadline alone`() =
        runTest {
            val fx = created()

            passes(10.seconds)
            fx.lifecycle.stop()
            passes(49.seconds)
            fx.lifecycle.start()
            assertEquals(VaultState.Unlocked, fx.vault.state.value)
            passes(999.milliseconds)
            assertEquals(VaultState.Unlocked, fx.vault.state.value)
            passes(1.milliseconds)

            // The deadline is still 1 minute after the unlock, not after the return.
            assertTrue(fx.vault.state.value is VaultState.Locked)
        }

    @Test
    fun `59999 ms in background does not lock and 60 s does`() =
        runTest {
            val clock = TestClock()
            val fx = created(clock)

            fx.lifecycle.stop()
            clock.elapsed += 59_999.milliseconds
            fx.lifecycle.start()
            assertEquals(VaultState.Unlocked, fx.vault.state.value)

            fx.lifecycle.stop()
            clock.elapsed += 1.minutes
            fx.lifecycle.start()
            assertTrue(fx.vault.state.value is VaultState.Locked)
        }

    @Test
    fun `ON_START without a previous ON_STOP does nothing, and so does a second ON_START`() =
        runTest {
            val clock = TestClock()
            val fx = created(clock)

            clock.elapsed += 10.minutes
            fx.lifecycle.start()
            assertEquals(VaultState.Unlocked, fx.vault.state.value)

            fx.lifecycle.stop()
            fx.lifecycle.start() // a short stay, which consumes the stop
            clock.elapsed += 10.minutes
            fx.lifecycle.start()
            assertEquals(VaultState.Unlocked, fx.vault.state.value)
        }

    @Test
    fun `the background check uses the stored auto-lock time`() =
        runTest {
            val clock = TestClock()
            val fx = locked(clock)
            val vault = restartWith(fx, AutoLockTimeout.MINUTES_5)
            assertEquals(UnlockResult.Success, unlock(vault))

            fx.lifecycle.stop()
            clock.elapsed += 4.minutes
            fx.lifecycle.start()
            assertEquals(VaultState.Unlocked, vault.state.value)

            fx.lifecycle.stop()
            clock.elapsed += 5.minutes
            fx.lifecycle.start()
            assertTrue(vault.state.value is VaultState.Locked)
        }

    @Test
    fun `ON_START in a state that is not Unlocked does nothing and builds nothing`() =
        runTest {
            val fx = VaultFixture(this, dir)
            fx.lifecycle.stop()
            fx.lifecycle.start() // still Initializing: the runtime must not be built on the main thread
            assertEquals(0, fx.resourcesCalls)
            runCurrent()

            fx.lifecycle.stop()
            fx.lifecycle.start()
            assertEquals(VaultState.NotCreated, fx.vault.state.value)
        }

    @Test
    fun `the observer is registered once, after the scheduler runs and not on the caller`() =
        runTest {
            val fx = VaultFixture(this, dir)
            assertEquals(0, fx.lifecycle.registrations)
            runCurrent()
            assertEquals(1, fx.lifecycle.registrations)
        }

    // --- ON_STOP checkpoint ---

    @Test
    fun `ON_STOP writes a checkpoint while a lockout wait runs`() =
        runTest {
            val fx = locked()
            repeat(5) { assertNotNull(unlockWith(fx.vault, bad)) }
            val writes = fx.keys.written.size
            passes(2.seconds)

            fx.lifecycle.stop()
            runCurrent()

            assertEquals(writes + 1, fx.keys.written.size)
            assertEquals(28_000L, fx.keys.written.last().lockoutRemainingMs)
        }

    @Test
    fun `ON_STOP writes nothing when there is no wait`() =
        runTest {
            val fx = locked()
            val writes = fx.keys.written.size

            fx.lifecycle.stop()
            runCurrent()

            assertEquals(writes, fx.keys.written.size)
        }

    private suspend fun TestScope.unlockWith(vault: DefaultKyuriVault, digits: String): UnlockResult {
        var result: UnlockResult? = null
        backgroundScope.launch { result = input(digits).use { vault.session.unlockWithPin(it) } }
        runCurrent()
        return checkNotNull(result)
    }

    // --- Lock ---

    @Test
    fun `a manual lock is instant, closes the session job and zeroes the Vault Key`() =
        runTest {
            val fx = created()
            val session = checkNotNull(fx.vault.sessions.current)
            val key = session.keyHolder.use { it }

            fx.vault.session.lock(LockReason.MANUAL)

            assertTrue(fx.vault.state.value is VaultState.Locked)
            assertTrue(session.job.isCancelled)
            assertTrue(key.all { it == 0.toByte() }, "the Vault Key was not zeroed")
            assertThrows(IllegalStateException::class.java) { session.keyHolder.use { } }
        }

    @Test
    fun `lock is a no-op in NotCreated, Locked, Initializing and Unrecoverable`() =
        runTest {
            val initializing = VaultFixture(this, dir)
            initializing.vault.session.lock()
            assertEquals(VaultState.Initializing, initializing.vault.state.value)
            assertEquals(0, initializing.resourcesCalls)
            runCurrent()
            initializing.vault.session.lock()
            assertEquals(VaultState.NotCreated, initializing.vault.state.value)

            val locked = locked()
            val state = locked.vault.state.value
            locked.vault.session.lock()
            assertEquals(state, locked.vault.state.value)

            val broken = VaultFixture(this, dir, startVault = false)
            broken.keys.filesExist = true
            broken.keys.load = KeysFileLoad.Unreadable
            broken.vault
            runCurrent()
            val unrecoverable = broken.vault.state.value
            assertTrue(unrecoverable is VaultState.Unrecoverable)
            broken.vault.session.lock()
            assertEquals(unrecoverable, broken.vault.state.value)
        }

    @Test
    fun `no timer of an ended session locks a newer one`() =
        runTest {
            val fx = created()
            passes(30.seconds)
            fx.vault.session.lock()
            assertEquals(UnlockResult.Success, unlock(fx.vault))

            passes(30.seconds) // the first session's deadline
            assertEquals(VaultState.Unlocked, fx.vault.state.value)
            passes(29_999.milliseconds)
            assertEquals(VaultState.Unlocked, fx.vault.state.value)
            passes(1.milliseconds)
            assertTrue(fx.vault.state.value is VaultState.Locked)
        }

    @Test
    fun `a lock restricted to an old session does nothing to the running one`() =
        runTest {
            val fx = created()
            val old = checkNotNull(fx.vault.sessions.current)
            fx.vault.session.lock()
            assertEquals(UnlockResult.Success, unlock(fx.vault))
            val epoch = fx.vault.sessions.epoch

            assertFalse(fx.vault.sessions.lock(only = old) { error("must not run") })

            assertEquals(epoch, fx.vault.sessions.epoch)
            assertEquals(VaultState.Unlocked, fx.vault.state.value)
        }

    // --- Memory cleared ---

    @Test
    fun `an open PinInput is closed and zeroed when the vault locks`() =
        runTest {
            val fx = created()
            val reauth = fx.vault.keypad.newInput().also { pin -> "123".forEach { pin.append(it - '0') } }
            val other = fx.vault.keypad.newInput()

            fx.vault.session.lock()

            assertEquals(0, reauth.length)
            assertThrows(IllegalStateException::class.java) { reauth.append(1) }
            assertThrows(IllegalStateException::class.java) { other.append(1) }
        }

    @Test
    fun `the idle timeout and the background timeout close open inputs too`() =
        runTest {
            val clock = TestClock()
            val frozen = created(clock)
            val first = frozen.vault.keypad.newInput().also { it.append(1) }
            frozen.lifecycle.stop()
            clock.elapsed += 1.minutes
            frozen.lifecycle.start()
            assertThrows(IllegalStateException::class.java) { first.append(1) }

            val idle = created()
            val second = idle.vault.keypad.newInput().also { it.append(1) }
            passes(1.minutes)
            assertThrows(IllegalStateException::class.java) { second.append(1) }
        }

    @Test
    fun `an input in use on the unlock screen is untouched by a lock while Locked`() =
        runTest {
            val fx = locked()
            val onUnlockScreen = fx.vault.keypad.newInput().also { pin -> good.forEach { pin.append(it - '0') } }

            fx.vault.session.lock()
            fx.lifecycle.stop()
            fx.lifecycle.start()
            passes(10.minutes)

            assertEquals(6, onUnlockScreen.length)
            onUnlockScreen.removeLast() // still open
            assertEquals(5, onUnlockScreen.length)
        }

    @Test
    fun `an input the app already closed is not a problem, and later inputs survive the next unlock`() =
        runTest {
            val fx = created()
            fx.vault.keypad.newInput().close()
            fx.vault.session.lock()

            val later = fx.vault.keypad.newInput().also { it.append(4) }
            assertEquals(UnlockResult.Success, unlock(fx.vault))
            assertEquals(1, later.length)
        }
}
