package com.kyuri.vault.internal.state

import com.kyuri.vault.Lockout
import com.kyuri.vault.UnrecoverableReason
import com.kyuri.vault.VaultState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VaultStateMachineTest {
    private val lockout = Lockout(failedAttempts = 5, waiting = true, attemptsBeforeLockout = 0, wipeAtAttempt = null)
    private val locked = VaultState.Locked(biometricEnabled = false, biometricInvalidated = false, lockout = null)
    private val lockedWithLockout = locked.copy(lockout = lockout)
    private val unrecoverable = VaultState.Unrecoverable(UnrecoverableReason.KEY_INVALIDATED)

    private fun inInitializing() = VaultStateMachine()

    private fun inNotCreated() = VaultStateMachine().also { it.markNotCreated() }

    private fun inLocked(withLockout: Lockout? = null) = VaultStateMachine().also { it.resolveLocked(withLockout) }

    private fun inUnlocked() = inNotCreated().also { it.markUnlockedByCreation() }

    private fun inUnrecoverable() =
        VaultStateMachine().also { it.resolveUnrecoverable(UnrecoverableReason.KEY_INVALIDATED) }

    private fun VaultStateMachine.current() = state.value

    // --- Allowed transitions ---

    @Test
    fun `starts in Initializing`() {
        assertEquals(VaultState.Initializing, inInitializing().current())
    }

    @Test
    fun `Initializing to NotCreated`() {
        val machine = inInitializing()
        assertTrue(machine.markNotCreated())
        assertEquals(VaultState.NotCreated, machine.current())
    }

    @Test
    fun `Initializing to Locked carries the lockout`() {
        val machine = inInitializing()
        assertTrue(machine.resolveLocked(lockout))
        assertEquals(lockedWithLockout, machine.current())
    }

    @Test
    fun `Initializing to Unrecoverable carries the reason`() {
        val machine = inInitializing()
        assertTrue(machine.resolveUnrecoverable(UnrecoverableReason.ATTEMPTS_MAC_UNVERIFIABLE))
        assertEquals(VaultState.Unrecoverable(UnrecoverableReason.ATTEMPTS_MAC_UNVERIFIABLE), machine.current())
    }

    @Test
    fun `NotCreated to Unlocked by creation`() {
        val machine = inNotCreated()
        assertTrue(machine.markUnlockedByCreation())
        assertEquals(VaultState.Unlocked, machine.current())
    }

    @Test
    fun `Locked to Unlocked by unlock`() {
        val machine = inLocked()
        assertTrue(machine.markUnlocked())
        assertEquals(VaultState.Unlocked, machine.current())
    }

    @Test
    fun `Unlocked to Locked by lock`() {
        val machine = inUnlocked()
        assertTrue(machine.markLocked(null))
        assertEquals(locked, machine.current())
    }

    @Test
    fun `Locked to Locked with an updated lockout`() {
        val machine = inLocked()
        assertTrue(machine.updateLockout(lockout))
        assertEquals(lockedWithLockout, machine.current())
        assertTrue(machine.updateLockout(null))
        assertEquals(locked, machine.current())
    }

    @Test
    fun `a wait ending clears waiting and keeps the counts`() {
        val machine = inLocked(lockout)
        assertTrue(machine.endWait())
        assertEquals(locked.copy(lockout = lockout.copy(waiting = false)), machine.current())
    }

    @Test
    fun `a wait ending without a lockout leaves Locked as it is`() {
        val machine = inLocked(null)
        assertTrue(machine.endWait())
        assertEquals(locked, machine.current())
    }

    @Test
    fun `Locked to NotCreated by wipe`() {
        val machine = inLocked()
        assertTrue(machine.markWiped())
        assertEquals(VaultState.NotCreated, machine.current())
    }

    @Test
    fun `Unlocked to NotCreated by wipe`() {
        val machine = inUnlocked()
        assertTrue(machine.markWiped())
        assertEquals(VaultState.NotCreated, machine.current())
    }

    @Test
    fun `Locked to Unrecoverable found during unlock`() {
        val machine = inLocked()
        assertTrue(machine.markUnrecoverableFromLocked(UnrecoverableReason.KEY_INVALIDATED))
        assertEquals(unrecoverable, machine.current())
    }

    @Test
    fun `Unrecoverable to NotCreated by reset`() {
        val machine = inUnrecoverable()
        assertTrue(machine.markReset())
        assertEquals(VaultState.NotCreated, machine.current())
    }

    // --- Invalid calls change nothing ---

    private fun assertRejected(machine: VaultStateMachine, call: (VaultStateMachine) -> Boolean) {
        val before = machine.current()
        assertFalse(call(machine))
        assertEquals(before, machine.current())
    }

    @Test
    fun `markNotCreated is invalid outside Initializing`() {
        listOf(inNotCreated(), inLocked(), inUnlocked(), inUnrecoverable()).forEach {
            assertRejected(it) { m -> m.markNotCreated() }
        }
    }

    @Test
    fun `resolveLocked and resolveUnrecoverable are invalid outside Initializing`() {
        listOf(inNotCreated(), inLocked(), inUnlocked(), inUnrecoverable()).forEach {
            assertRejected(it) { m -> m.resolveLocked(lockout) }
            assertRejected(it) { m -> m.resolveUnrecoverable(UnrecoverableReason.KEYS_FILE_CORRUPTED) }
        }
    }

    @Test
    fun `markUnlockedByCreation is valid only in NotCreated`() {
        listOf(inInitializing(), inLocked(), inUnlocked(), inUnrecoverable()).forEach {
            assertRejected(it) { m -> m.markUnlockedByCreation() }
        }
    }

    @Test
    fun `markUnlocked is valid only in Locked`() {
        listOf(inInitializing(), inNotCreated(), inUnlocked(), inUnrecoverable()).forEach {
            assertRejected(it) { m -> m.markUnlocked() }
        }
    }

    @Test
    fun `markLocked is valid only in Unlocked`() {
        listOf(inInitializing(), inNotCreated(), inLocked(), inUnrecoverable()).forEach {
            assertRejected(it) { m -> m.markLocked(null) }
        }
    }

    @Test
    fun `lockout updates are valid only in Locked`() {
        listOf(inInitializing(), inNotCreated(), inUnlocked(), inUnrecoverable()).forEach {
            assertRejected(it) { m -> m.updateLockout(lockout) }
            assertRejected(it) { m -> m.endWait() }
        }
    }

    @Test
    fun `markWiped is valid only in Locked or Unlocked`() {
        listOf(inInitializing(), inNotCreated(), inUnrecoverable()).forEach {
            assertRejected(it) { m -> m.markWiped() }
        }
    }

    @Test
    fun `markUnrecoverableFromLocked is valid only in Locked`() {
        listOf(inInitializing(), inNotCreated(), inUnlocked(), inUnrecoverable()).forEach {
            assertRejected(it) { m -> m.markUnrecoverableFromLocked(UnrecoverableReason.KEY_INVALIDATED) }
        }
    }

    @Test
    fun `markReset is valid only in Unrecoverable`() {
        listOf(inInitializing(), inNotCreated(), inLocked(), inUnlocked()).forEach {
            assertRejected(it) { m -> m.markReset() }
        }
    }

    @Test
    fun `a second call of a transition is rejected`() {
        val machine = inInitializing()
        machine.markNotCreated()
        assertRejected(machine) { m -> m.markNotCreated() }
    }
}
