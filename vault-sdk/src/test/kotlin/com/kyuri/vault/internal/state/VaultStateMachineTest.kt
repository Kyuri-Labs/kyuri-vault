package com.kyuri.vault.internal.state

import com.kyuri.vault.VaultState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VaultStateMachineTest {
    @Test
    fun `starts in Initializing`() {
        assertEquals(VaultState.Initializing, VaultStateMachine().state.value)
    }

    @Test
    fun `markNotCreated moves Initializing to NotCreated`() {
        val machine = VaultStateMachine()

        assertTrue(machine.markNotCreated())
        assertEquals(VaultState.NotCreated, machine.state.value)
    }

    @Test
    fun `markNotCreated twice is a no-op returning false`() {
        val machine = VaultStateMachine()
        machine.markNotCreated()

        assertFalse(machine.markNotCreated())
        assertEquals(VaultState.NotCreated, machine.state.value)
    }
}
