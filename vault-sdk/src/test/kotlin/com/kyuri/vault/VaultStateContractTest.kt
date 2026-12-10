package com.kyuri.vault

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class VaultStateContractTest {
    @Test
    fun `every state is reachable in an exhaustive when`() {
        val states: List<VaultState> =
            listOf(
                VaultState.Initializing,
                VaultState.NotCreated,
                VaultState.Locked(biometricEnabled = false, biometricInvalidated = false, lockout = null),
                VaultState.Unlocked,
                VaultState.Unrecoverable(UnrecoverableReason.KEY_INVALIDATED),
            )
        // No else branch: adding a subtype breaks compilation here until it is handled.
        val names =
            states.map { state ->
                when (state) {
                    VaultState.Initializing -> "Initializing"
                    VaultState.NotCreated -> "NotCreated"
                    is VaultState.Locked -> "Locked"
                    VaultState.Unlocked -> "Unlocked"
                    is VaultState.Unrecoverable -> "Unrecoverable"
                }
            }
        assertEquals(states.size, names.toSet().size)
    }

    @Test
    fun `every unrecoverable reason is reachable in an exhaustive when`() {
        val names =
            UnrecoverableReason.entries.map { reason ->
                when (reason) {
                    UnrecoverableReason.KEYS_FILE_CORRUPTED -> "keys"
                    UnrecoverableReason.KEY_INVALIDATED -> "key"
                    UnrecoverableReason.ATTEMPTS_MAC_UNVERIFIABLE -> "mac"
                }
            }
        assertEquals(3, names.toSet().size)
    }

    @Test
    fun `states and lockout compare by value and print only public fields`() {
        val lockout = Lockout(failedAttempts = 5, waiting = true, attemptsBeforeLockout = 0, wipeAtAttempt = null)

        assertEquals(lockout, Lockout(5, true, 0, null))
        assertNotEquals(lockout, lockout.copy(wipeAtAttempt = 10))
        assertEquals(
            "Lockout(failedAttempts=5, waiting=true, attemptsBeforeLockout=0, wipeAtAttempt=null)",
            lockout.toString(),
        )
        assertEquals(
            "Locked(biometricEnabled=false, biometricInvalidated=false, lockout=null)",
            VaultState.Locked(false, false, null).toString(),
        )
        assertEquals(
            "Unrecoverable(reason=KEYS_FILE_CORRUPTED)",
            VaultState.Unrecoverable(UnrecoverableReason.KEYS_FILE_CORRUPTED).toString(),
        )
    }
}
