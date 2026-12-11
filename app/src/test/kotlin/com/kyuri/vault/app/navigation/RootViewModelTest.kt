package com.kyuri.vault.app.navigation

import com.kyuri.vault.Lockout
import com.kyuri.vault.UnrecoverableReason
import com.kyuri.vault.VaultState
import com.kyuri.vault.app.messages.UserMessage
import com.kyuri.vault.app.messages.UserMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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

    private val messages = UserMessages()

    private fun viewModel(initial: VaultState): Pair<RootViewModel, MutableStateFlow<VaultState>> {
        val state = MutableStateFlow(initial)
        return RootViewModel(state, messages) to state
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

    @Test
    fun `the vault stack holds the create form and a detail above the list`() {
        val (vm, _) = viewModel(VaultState.Unlocked)

        vm.navigate(EntryCreate)
        assertEquals(listOf(Vault, EntryCreate), vm.backStack)

        vm.back()
        vm.navigate(EntryDetail("a"))
        assertEquals(listOf(Vault, EntryDetail("a")), vm.backStack)
    }

    @Test
    fun `back from a form or a detail returns to the vault list`() {
        val (vm, _) = viewModel(VaultState.Unlocked)
        vm.navigate(EntryCreate)
        vm.back()
        assertEquals(listOf(Vault), vm.backStack)

        vm.navigate(EntryDetail("a"))
        vm.back()
        assertEquals(listOf(Vault), vm.backStack)
    }

    @Test
    fun `a lock while registering replaces the stack with the unlock screen`() {
        val (vm, state) = viewModel(VaultState.Unlocked)
        vm.navigate(EntryCreate)

        state.value = locked

        assertEquals(listOf(Unlock), vm.backStack)
    }

    @Test
    fun `a lock while viewing a detail replaces the stack with the unlock screen`() {
        val (vm, state) = viewModel(VaultState.Unlocked)
        vm.navigate(EntryDetail("a"))

        state.value = locked

        assertEquals(listOf(Unlock), vm.backStack)
    }

    @Test
    fun `the unlock after a discarded form shows the vault list, never the form`() {
        val (vm, state) = viewModel(VaultState.Unlocked)
        vm.navigate(EntryCreate)
        state.value = locked

        state.value = VaultState.Unlocked

        assertEquals(listOf(Vault), vm.backStack)
    }

    @Test
    fun `the unlock after a discarded detail shows the vault list, never the detail`() {
        val (vm, state) = viewModel(VaultState.Unlocked)
        vm.navigate(EntryDetail("a"))
        state.value = locked

        state.value = VaultState.Unlocked

        assertEquals(listOf(Vault), vm.backStack)
    }

    @Test
    fun `entry keys are ignored while the vault is locked`() {
        val (vm, _) = viewModel(locked)

        vm.navigate(EntryCreate)
        vm.navigate(EntryDetail("a"))

        assertEquals(listOf(Unlock), vm.backStack)
    }

    @Test
    fun `a late push of an entry key after the lock is ignored`() {
        val (vm, state) = viewModel(VaultState.Unlocked)
        state.value = locked

        vm.navigate(EntryDetail("a"))

        assertEquals(listOf(Unlock), vm.backStack)
    }

    @Test
    fun `opening the same detail twice keeps one entry and another id stacks`() {
        val (vm, _) = viewModel(VaultState.Unlocked)

        vm.navigate(EntryDetail("a"))
        vm.navigate(EntryDetail("a"))
        assertEquals(listOf(Vault, EntryDetail("a")), vm.backStack)

        vm.navigate(EntryDetail("b"))
        assertEquals(listOf(Vault, EntryDetail("a"), EntryDetail("b")), vm.backStack)
    }

    // --- A notice never survives a lock ----------------------------------------------------------------------------

    @Test
    fun `a pending notice survives while the vault stays unlocked`() {
        val (vm, _) = viewModel(VaultState.Unlocked)
        vm.navigate(EntryDetail("a"))

        messages.post(UserMessage.ENTRY_DELETED)
        vm.back()

        assertEquals(UserMessage.ENTRY_DELETED, messages.pending.value)
    }

    @Test
    fun `a lock drops the pending notice so it cannot show after the next unlock`() {
        val (_, state) = viewModel(VaultState.Unlocked)
        messages.post(UserMessage.ENTRY_DELETED)

        state.value = locked
        assertNull(messages.pending.value)

        state.value = VaultState.Unlocked
        assertNull(messages.pending.value)
    }

    @Test
    fun `leaving unlocked for any other state drops the pending notice`() {
        listOf(locked, unrecoverable, VaultState.NotCreated, VaultState.Initializing).forEach { next ->
            val (_, state) = viewModel(VaultState.Unlocked)
            messages.post(UserMessage.ENTRY_DELETED)

            state.value = next

            assertNull(messages.pending.value, "after $next")
        }
    }

    @Test
    fun `a lockout update inside locked also leaves nothing pending`() {
        val (_, state) = viewModel(locked)
        messages.post(UserMessage.ENTRY_DELETED)

        state.value = locked.copy(biometricInvalidated = true)

        assertNull(messages.pending.value)
    }

    @Test
    fun `a notice posted after the unlock is kept`() {
        val (_, state) = viewModel(VaultState.Unlocked)
        state.value = locked
        state.value = VaultState.Unlocked

        messages.post(UserMessage.ENTRY_DELETED)

        assertEquals(UserMessage.ENTRY_DELETED, messages.pending.value)
    }
}
