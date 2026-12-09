package com.kyuri.vault.internal

import com.kyuri.vault.VaultConfig
import com.kyuri.vault.VaultState
import com.kyuri.vault.internal.storage.VaultFiles
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultKyuriVaultTest {
    @TempDir
    lateinit var dir: File

    private fun createVault(
        scope: kotlinx.coroutines.test.TestScope,
    ): DefaultKyuriVault =
        DefaultKyuriVault(
            dispatchers = TestDispatchers(StandardTestDispatcher(scope.testScheduler)),
            clock = TestClock(),
            config = VaultConfig(),
            vaultFiles = { VaultFiles(File(dir, "vault.keys"), File(dir, "kyuri_vault.db")) },
        )

    @Test
    fun `state is Initializing before the scheduler runs and NotCreated after`() =
        runTest {
            val vault = createVault(this)

            assertEquals(VaultState.Initializing, vault.state.value)
            advanceUntilIdle()
            assertEquals(VaultState.NotCreated, vault.state.value)
        }

    @Test
    fun `state stays Initializing when vault files exist until change 3 handles them`() =
        runTest {
            File(dir, "vault.keys").writeText("x")
            val vault = createVault(this)

            advanceUntilIdle()

            assertEquals(VaultState.Initializing, vault.state.value)
        }

    @Test
    fun `existing database file alone also prevents NotCreated`() =
        runTest {
            File(dir, "kyuri_vault.db").writeText("x")
            val vault = createVault(this)

            advanceUntilIdle()

            assertEquals(VaultState.Initializing, vault.state.value)
        }
}
