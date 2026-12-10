package com.kyuri.vault.app.navigation

import com.kyuri.vault.Lockout
import com.kyuri.vault.UnrecoverableReason
import com.kyuri.vault.VaultState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RootBackStackTest {
    private val locked = VaultState.Locked(biometricEnabled = false, biometricInvalidated = false, lockout = null)

    @Test
    fun `every vault state maps to its root stack`() {
        assertEquals(listOf(Splash), backStackFor(VaultState.Initializing))
        assertEquals(listOf(CreateEnterPin), backStackFor(VaultState.NotCreated))
        assertEquals(listOf(Unlock), backStackFor(locked))
        assertEquals(listOf(Vault), backStackFor(VaultState.Unlocked))
        UnrecoverableReason.entries.forEach { reason ->
            assertEquals(listOf(Unrecoverable), backStackFor(VaultState.Unrecoverable(reason)))
        }
    }

    @Test
    fun `locked states with different lockouts share the same root key`() {
        val waiting = locked.copy(
            lockout = Lockout(failedAttempts = 5, waiting = true, attemptsBeforeLockout = 0, wipeAtAttempt = null),
        )
        val biometric = locked.copy(biometricEnabled = true, biometricInvalidated = true)

        assertEquals(rootKeyFor(locked), rootKeyFor(waiting))
        assertEquals(rootKeyFor(locked), rootKeyFor(biometric))
    }

    @Test
    fun `distinct vault states never share a root key`() {
        val roots = listOf(
            VaultState.Initializing,
            VaultState.NotCreated,
            locked,
            VaultState.Unlocked,
            VaultState.Unrecoverable(UnrecoverableReason.KEY_INVALIDATED),
        ).map(::rootKeyFor)

        assertEquals(roots.size, roots.toSet().size)
    }

    @Test
    fun `flow keys belong to the top level that owns them`() {
        assertEquals(TopLevel.CREATE, CreateConfirmPin.topLevel)
        assertEquals(TopLevel.CREATE, CreateWarning.topLevel)
        assertEquals(TopLevel.UNRECOVERABLE, UnrecoverableErase.topLevel)
        assertEquals(TopLevel.UNRECOVERABLE, RestorePending.topLevel)
        assertTrue(listOf(Splash, CreateEnterPin, Unlock, Vault, Unrecoverable).map { it.topLevel }.toSet().size == 5)
    }
}
