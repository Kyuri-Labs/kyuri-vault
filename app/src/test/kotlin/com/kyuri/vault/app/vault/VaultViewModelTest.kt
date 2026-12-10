package com.kyuri.vault.app.vault

import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.session.LockReason
import com.kyuri.vault.session.UnlockResult
import com.kyuri.vault.session.VaultSession
import kotlin.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class VaultViewModelTest {
    private class RecordingSession : VaultSession {
        val locks = mutableListOf<LockReason>()

        override suspend fun unlockWithPin(pin: PinInput): UnlockResult = error("not used by the vault screen")

        override fun lock(reason: LockReason) {
            locks += reason
        }

        override fun onUserInteraction() = Unit

        override val lockoutCountdown: StateFlow<Duration?> = MutableStateFlow(null)
    }

    @Test
    fun `the lock button locks the session manually`() {
        val session = RecordingSession()

        VaultViewModel(session).onLock()

        assertEquals(listOf(LockReason.MANUAL), session.locks)
    }
}
