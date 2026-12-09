package com.kyuri.vault.internal

import com.kyuri.vault.internal.concurrency.VaultClock
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlin.time.Duration
import kotlin.time.Instant

internal class TestDispatchers(
    dispatcher: CoroutineDispatcher,
) : VaultDispatchers {
    override val default: CoroutineDispatcher = dispatcher
    override val io: CoroutineDispatcher = dispatcher
}

internal class TestClock(
    var elapsed: Duration = Duration.ZERO,
    var wall: Instant = Instant.fromEpochMilliseconds(0),
) : VaultClock {
    override fun elapsedRealtime(): Duration = elapsed

    override fun now(): Instant = wall
}
