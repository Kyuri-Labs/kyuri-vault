package com.kyuri.vault.app.unrecoverable

import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.setup.PinValidation
import com.kyuri.vault.setup.VaultSetup
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UnrecoverableViewModelTest {
    private class FakeSetup : VaultSetup {
        val resets = mutableListOf<String>()
        var gate: CompletableDeferred<VaultResult<Unit>>? = null
        var result: VaultResult<Unit> = VaultResult.Success(Unit)

        override suspend fun resetUnrecoverable(confirmation: String): VaultResult<Unit> {
            resets += confirmation
            return gate?.await() ?: result
        }

        override fun validatePin(pin: PinInput): PinValidation = error("not used by the unrecoverable screens")

        override suspend fun create(
            pin: PinInput,
            confirmation: PinInput,
            acknowledgedUnrecoverable: Boolean,
        ): VaultResult<Unit> = error("not used by the unrecoverable screens")
    }

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val setup = FakeSetup()
    private val vm = UnrecoverableViewModel(setup)

    @Test
    fun `only the exact phrase enables the button`() {
        listOf("", "borrar", "Borrar", " BORRAR", "BORRAR ", "BORRA", "BORRARR", "BORRAR\n").forEach {
            vm.onConfirmationChange(it)
            assertFalse(vm.state.value.canErase, "'$it' must not enable the button")
        }
        vm.onConfirmationChange("BORRAR")
        assertTrue(vm.state.value.canErase)
    }

    @Test
    fun `erasing without the exact phrase calls nothing`() {
        listOf("", "borrar", " BORRAR", "BORRAR ", "BORRA").forEach {
            vm.onConfirmationChange(it)
            vm.onErase()
        }

        assertEquals(emptyList<String>(), setup.resets)
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun `a typed phrase alone deletes nothing`() {
        vm.onConfirmationChange("BORRAR")

        assertEquals(emptyList<String>(), setup.resets)
    }

    @Test
    fun `erase passes the typed phrase and stays busy on success`() {
        vm.onConfirmationChange("BORRAR")

        vm.onErase()

        assertEquals(listOf("BORRAR"), setup.resets)
        // The state flow moves the app; the screen stays busy until the root replaces it.
        assertTrue(vm.state.value.busy)
        assertFalse(vm.state.value.failed)
    }

    @Test
    fun `a failure shows the error and enables the button again`() {
        setup.result = VaultResult.Failure(VaultError.Storage(StorageProblem.IO))
        vm.onConfirmationChange("BORRAR")

        vm.onErase()

        assertTrue(vm.state.value.failed)
        assertFalse(vm.state.value.busy)
        assertTrue(vm.state.value.canErase)
    }

    @Test
    fun `editing the text clears the error and a retry can succeed`() {
        setup.result = VaultResult.Failure(VaultError.ConfirmationMismatch)
        vm.onConfirmationChange("BORRAR")
        vm.onErase()

        vm.onConfirmationChange("BORRAR")
        assertFalse(vm.state.value.failed)
        setup.result = VaultResult.Success(Unit)
        vm.onErase()

        assertEquals(listOf("BORRAR", "BORRAR"), setup.resets)
    }

    @Test
    fun `a double tap calls reset once`() {
        setup.gate = CompletableDeferred()
        vm.onConfirmationChange("BORRAR")

        vm.onErase()
        vm.onErase()

        assertEquals(1, setup.resets.size)
        assertTrue(vm.state.value.busy)
        assertFalse(vm.state.value.canErase)
    }

    @Test
    fun `the text is frozen while the reset runs`() {
        setup.gate = CompletableDeferred()
        vm.onConfirmationChange("BORRAR")
        vm.onErase()

        vm.onConfirmationChange("")

        assertEquals("BORRAR", vm.state.value.confirmation)
    }
}
