package com.kyuri.vault.internal

import com.kyuri.vault.VaultState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DefaultKyuriVaultTest {
    @Test
    fun `initial state is NotCreated`() {
        val vault = DefaultKyuriVault()

        assertEquals(VaultState.NotCreated, vault.state.value)
    }
}
