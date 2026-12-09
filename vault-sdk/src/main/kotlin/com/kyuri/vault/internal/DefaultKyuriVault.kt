package com.kyuri.vault.internal

import android.content.Context
import com.kyuri.vault.KyuriVault
import com.kyuri.vault.VaultConfig
import com.kyuri.vault.VaultState
import com.kyuri.vault.internal.concurrency.VaultClock
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.internal.state.VaultStateMachine
import com.kyuri.vault.internal.storage.VaultFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

internal class DefaultKyuriVault(
    private val dispatchers: VaultDispatchers,
    @Suppress("unused") private val clock: VaultClock,
    @Suppress("unused") private val config: VaultConfig,
    // Resolved on `io` inside initialize(): building the paths can create directories.
    private val vaultFiles: () -> VaultFiles,
) : KyuriVault {
    private val stateMachine = VaultStateMachine()

    // Process-lifetime scope owned by this single instance (see VaultInstanceHolder).
    private val vaultScope = CoroutineScope(SupervisorJob() + dispatchers.default)

    override val state: StateFlow<VaultState> = stateMachine.state

    init {
        vaultScope.launch(dispatchers.io) { initialize() }
    }

    private fun initialize() {
        if (!vaultFiles().anyExists()) {
            stateMachine.markNotCreated()
        }
        // When vault files exist the state stays Initializing: Locked and Unrecoverable are
        // introduced by change 3 (pin-and-unlock).
    }

    internal companion object {
        fun create(applicationContext: Context, config: VaultConfig): DefaultKyuriVault =
            DefaultKyuriVault(
                dispatchers = VaultDispatchers.Platform,
                clock = VaultClock.System,
                config = config,
                vaultFiles = {
                    VaultFiles(
                        keysFile = File(applicationContext.noBackupFilesDir, "vault.keys"),
                        databaseFile = applicationContext.getDatabasePath(config.databaseName),
                    )
                },
            )
    }
}
