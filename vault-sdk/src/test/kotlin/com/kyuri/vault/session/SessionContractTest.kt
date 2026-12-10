package com.kyuri.vault.session

import com.kyuri.vault.VaultError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

class SessionContractTest {
    @Test
    fun `every unlock result is reachable in an exhaustive when`() {
        val results: List<UnlockResult> =
            listOf(
                UnlockResult.Success,
                UnlockResult.WrongPin(attemptsBeforeLockout = 4, attemptsBeforeWipe = null),
                UnlockResult.LockedOut(30.seconds),
                UnlockResult.VaultWiped,
                UnlockResult.Failure(VaultError.InvalidState),
            )
        val names =
            results.map { result ->
                when (result) {
                    UnlockResult.Success -> "Success"
                    is UnlockResult.WrongPin -> "WrongPin"
                    is UnlockResult.LockedOut -> "LockedOut"
                    UnlockResult.VaultWiped -> "VaultWiped"
                    is UnlockResult.Failure -> "Failure"
                }
            }
        assertEquals(results.size, names.toSet().size)
    }

    @Test
    fun `every lock reason is reachable in an exhaustive when`() {
        val names =
            LockReason.entries.map { reason ->
                when (reason) {
                    LockReason.MANUAL -> "manual"
                    LockReason.IDLE_TIMEOUT -> "idle"
                    LockReason.BACKGROUND_TIMEOUT -> "background"
                    LockReason.TOO_MANY_ATTEMPTS -> "attempts"
                    LockReason.WIPED -> "wiped"
                }
            }
        assertEquals(5, names.toSet().size)
    }

    @Test
    fun `results print only their public fields`() {
        assertEquals(
            "WrongPin(attemptsBeforeLockout=4, attemptsBeforeWipe=null)",
            UnlockResult.WrongPin(4, null).toString(),
        )
        assertEquals("Failure(error=InvalidState)", UnlockResult.Failure(VaultError.InvalidState).toString())
    }
}
