package com.kyuri.vault.internal

import com.kyuri.vault.internal.storage.DatabaseOpener
import com.kyuri.vault.internal.storage.SessionStorage
import com.kyuri.vault.internal.concurrency.VaultClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import com.kyuri.vault.VaultState

/**
 * A [SessionHost] whose sessions get a [SessionStorage] that never opens a database, for tests that only need a
 * repository or a vault object and never run an entry operation.
 */
internal fun unusedSessionHost(): SessionHost {
    val scope = CoroutineScope(SupervisorJob())
    return SessionHost(scope) { job, keyHolder ->
        SessionStorage(
            sessionJob = job,
            keyHolder = keyHolder,
            hierarchy = { error("unused") },
            opener = DatabaseOpener.Unavailable,
            scope = scope,
            dispatchers = UnusedDispatchers,
            clock = VaultClock.System,
        )
    }
}

@Suppress("InjectDispatcher")
private val UnusedDispatchers = TestDispatchers(Dispatchers.Unconfined)

/** A repository over [unusedSessionHost]: no session ever runs, so every entry operation is `Locked`. */
internal fun unusedEntryRepository(): DefaultEntryRepository =
    DefaultEntryRepository(
        unusedSessionHost(),
        MutableStateFlow<VaultState>(VaultState.NotCreated),
        UnusedDispatchers,
        VaultClock.System,
    )
