package com.kyuri.vault.app.navigation

import com.kyuri.vault.Lockout
import com.kyuri.vault.UnrecoverableReason
import com.kyuri.vault.VaultState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RootViewModelTest {
    private val locked = VaultState.Locked(biometricEnabled = false, biometricInvalidated = false, lockout = null)
    private val unrecoverable = VaultState.Unrecoverable(UnrecoverableReason.KEYS_FILE_CORRUPTED)

    @BeforeEach
    fun setUp() {
        // viewModelScope runs on Dispatchers.Main; an unconfined test dispatcher applies emissions at once.
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(initial: VaultState): Pair<RootViewModel, MutableStateFlow<VaultState>> {
        val state = MutableStateFlow(initial)
        return RootViewModel(state) to state
    }

    @Test
    fun `the initial stack matches the current state`() {
        assertEquals(listOf(Splash), viewModel(VaultState.Initializing).first.backStack)
        assertEquals(listOf(Unlock), viewModel(locked).first.backStack)
        assertEquals(listOf(Vault), viewModel(VaultState.Unlocked).first.backStack)
    }

    @Test
    fun `initializing resolves to creation on a fresh device`() {
        val (vm, state) = viewModel(VaultState.Initializing)

        state.value = VaultState.NotCreated

        assertEquals(listOf(CreateEnterPin), vm.backStack)
    }

    @Test
    fun `a lock while unlocked replaces the stack`() {
        val (vm, state) = viewModel(VaultState.Unlocked)

        state.value = locked

        assertEquals(listOf(Unlock), vm.backStack)
    }

    @Test
    fun `a lock deep inside a flow drops every entry`() {
        val (vm, state) = viewModel(VaultState.NotCreated)
        vm.navigate(CreateConfirmPin)
        vm.navigate(CreateWarning)

        state.value = locked

        assertEquals(listOf(Unlock), vm.backStack)
    }

    @Test
    fun `a new lockout inside the same locked state keeps the stack`() {
        val (vm, state) = viewModel(locked)
        val before = vm.backStack.toList()

        state.value = locked.copy(
            lockout = Lockout(failedAttempts = 5, waiting = true, attemptsBeforeLockout = 0, wipeAtAttempt = null),
        )
        state.value = locked.copy(lockout = null)

        assertEquals(before, vm.backStack)
    }

    @Test
    fun `a state change inside the same top level keeps the flow position`() {
        val (vm, state) = viewModel(unrecoverable)
        vm.navigate(UnrecoverableErase)

        state.value = VaultState.Unrecoverable(UnrecoverableReason.KEY_INVALIDATED)

        assertEquals(listOf(Unrecoverable, UnrecoverableErase), vm.backStack)
    }

    @Test
    fun `creating the vault replaces the creation flow with the vault`() {
        val (vm, state) = viewModel(VaultState.NotCreated)
        vm.navigate(CreateConfirmPin)
        vm.navigate(CreateWarning)

        state.value = VaultState.Unlocked

        assertEquals(listOf(Vault), vm.backStack)
    }

    @Test
    fun `erasing an unrecoverable vault returns to creation`() {
        val (vm, state) = viewModel(unrecoverable)
        vm.navigate(UnrecoverableErase)

        state.value = VaultState.NotCreated

        assertEquals(listOf(CreateEnterPin), vm.backStack)
    }

    @Test
    fun `creation flow pushes enter then confirm then warning`() {
        val (vm, _) = viewModel(VaultState.NotCreated)

        vm.navigate(CreateConfirmPin)
        vm.navigate(CreateWarning)

        assertEquals(listOf(CreateEnterPin, CreateConfirmPin, CreateWarning), vm.backStack)
    }

    @Test
    fun `back on confirm or warning returns to the first creation step`() {
        val (vm, _) = viewModel(VaultState.NotCreated)
        vm.navigate(CreateConfirmPin)
        vm.back()
        assertEquals(listOf(CreateEnterPin), vm.backStack)

        vm.navigate(CreateConfirmPin)
        vm.navigate(CreateWarning)
        vm.back()
        assertEquals(listOf(CreateEnterPin), vm.backStack)
    }

    @Test
    fun `back inside the unrecoverable flow pops one entry`() {
        val (vm, _) = viewModel(unrecoverable)
        vm.navigate(RestorePending)

        vm.back()

        assertEquals(listOf(Unrecoverable), vm.backStack)
    }

    @Test
    fun `back on a root entry leaves the stack so the activity can finish`() {
        listOf(VaultState.Initializing, VaultState.NotCreated, locked, VaultState.Unlocked, unrecoverable).forEach {
            val (vm, _) = viewModel(it)
            val before = vm.backStack.toList()

            vm.back()

            assertEquals(before, vm.backStack)
        }
    }

    @Test
    fun `a key from another top level is ignored`() {
        val (vm, _) = viewModel(locked)

        vm.navigate(CreateConfirmPin)
        vm.navigate(UnrecoverableErase)
        vm.navigate(Vault)

        assertEquals(listOf(Unlock), vm.backStack)
    }

    @Test
    fun `a late push after the vault locked is ignored`() {
        val (vm, state) = viewModel(VaultState.NotCreated)
        state.value = locked

        vm.navigate(CreateWarning)

        assertEquals(listOf(Unlock), vm.backStack)
    }

    @Test
    fun `pushing the same key twice keeps one entry`() {
        val (vm, _) = viewModel(VaultState.NotCreated)

        vm.navigate(CreateConfirmPin)
        vm.navigate(CreateConfirmPin)

        assertEquals(listOf(CreateEnterPin, CreateConfirmPin), vm.backStack)
    }

    @Test
    fun `no state ever leaves the stack empty`() {
        val (vm, state) = viewModel(VaultState.Initializing)
        listOf(VaultState.NotCreated, locked, VaultState.Unlocked, unrecoverable, VaultState.Initializing).forEach {
            state.value = it
            assertEquals(1, vm.backStack.size)
        }
    }
}
