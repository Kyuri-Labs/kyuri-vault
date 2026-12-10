package com.kyuri.vault.internal

import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultClock
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.setup.PinValidation
import com.kyuri.vault.setup.VaultSetup
import com.kyuri.vault.session.LockReason
import com.kyuri.vault.session.UnlockResult
import com.kyuri.vault.session.VaultSession
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Duration
import kotlin.time.Instant

internal class TestDispatchers(
    dispatcher: CoroutineDispatcher,
) : VaultDispatchers {
    override val default: CoroutineDispatcher = dispatcher
    override val io: CoroutineDispatcher = dispatcher
    override val main: CoroutineDispatcher = dispatcher
}

internal class TestClock(
    var elapsed: Duration = Duration.ZERO,
    var wall: Instant = Instant.fromEpochMilliseconds(0),
) : VaultClock {
    override fun elapsedRealtime(): Duration = elapsed

    override fun now(): Instant = wall
}

/** A `VaultSetup` for tests that only need a `KyuriVault` instance and never call it. */
internal class UnusedVaultSetup : VaultSetup {
    override fun validatePin(pin: PinInput): PinValidation =
        error("unused")

    override suspend fun create(
        pin: PinInput,
        confirmation: PinInput,
        acknowledgedUnrecoverable: Boolean,
    ): VaultResult<Unit> = error("unused")

    override suspend fun resetUnrecoverable(confirmation: String): VaultResult<Unit> = error("unused")
}

/** A `VaultSession` for tests that only need a `KyuriVault` instance and never call it. */
internal class UnusedVaultSession : VaultSession {
    override suspend fun unlockWithPin(pin: PinInput): UnlockResult = error("unused")

    override fun lock(reason: LockReason) = error("unused")

    override fun onUserInteraction() = error("unused")

    override val lockoutCountdown: StateFlow<Duration?> = MutableStateFlow<Duration?>(null)
}
