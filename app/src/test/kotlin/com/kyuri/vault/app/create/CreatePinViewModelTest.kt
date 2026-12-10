package com.kyuri.vault.app.create

import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.keypad.KeypadLayout
import com.kyuri.vault.keypad.KeypadMode
import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.keypad.PinKeypad
import com.kyuri.vault.setup.PinValidation
import com.kyuri.vault.setup.TrivialPinReason
import com.kyuri.vault.setup.VaultSetup
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * `PinInput` and `KeypadLayout` have SDK-internal constructors (the app cannot make its own), and the SDK
 * test doubles are not shared, so the fakes build them by reflection. The constructors are public in bytecode.
 */
private fun newPinInput(length: Int): PinInput =
    PinInput::class.java.getDeclaredConstructor(Int::class.javaPrimitiveType).newInstance(length)

private fun newLayout(mode: KeypadMode, digits: List<Int>): KeypadLayout =
    KeypadLayout::class.java.getDeclaredConstructor(KeypadMode::class.java, List::class.java).newInstance(mode, digits)

// removeLast() throws only on a closed input and changes nothing on an empty open one.
private fun PinInput.isClosed(): Boolean = runCatching { removeLast() }.exceptionOrNull() is IllegalStateException

private class FakeKeypad : PinKeypad {
    val inputs = mutableListOf<PinInput>()
    val modes = mutableListOf<KeypadMode>()

    override fun newLayout(mode: KeypadMode): KeypadLayout {
        modes += mode
        // A distinct, recognisable order per call; FIXED is the real fixed order.
        val digits = if (mode == KeypadMode.FIXED) {
            listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0)
        } else {
            (0..9).toList().rotated(modes.size)
        }
        return newLayout(mode, digits)
    }

    override fun newInput(): PinInput = newPinInput(6).also { inputs += it }

    private fun List<Int>.rotated(by: Int) = drop(by % size) + take(by % size)
}

private class FakeSetup : VaultSetup {
    var validation: PinValidation = PinValidation.Valid
    val createCalls = mutableListOf<Boolean>()
    val createResults = ArrayDeque<VaultResult<Unit>>()
    var gate: CompletableDeferred<Unit>? = null

    override fun validatePin(pin: PinInput): PinValidation = validation

    override suspend fun create(
        pin: PinInput,
        confirmation: PinInput,
        acknowledgedUnrecoverable: Boolean,
    ): VaultResult<Unit> {
        createCalls += acknowledgedUnrecoverable
        gate?.await()
        return createResults.removeFirstOrNull() ?: VaultResult.Failure(VaultError.UnrecoverableNotAcknowledged)
    }

    override suspend fun resetUnrecoverable(confirmation: String): VaultResult<Unit> = error("not used")
}

@OptIn(ExperimentalCoroutinesApi::class)
class CreatePinViewModelTest {
    private val keypad = FakeKeypad()
    private val setup = FakeSetup()
    private val vaultState = MutableStateFlow<VaultState>(VaultState.NotCreated)
    private lateinit var vm: CreatePinViewModel
    private val events = mutableListOf<CreatePinEvent>()
    private lateinit var eventScope: CoroutineScope

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        vm = CreatePinViewModel(setup, keypad, vaultState)
        // Mirrors the route: events are collected for the whole life of the ViewModel.
        eventScope = CoroutineScope(UnconfinedTestDispatcher())
        eventScope.launch { vm.events.collect { events += it } }
    }

    @AfterEach
    fun tearDown() {
        eventScope.cancel()
        Dispatchers.resetMain()
    }

    private fun type(count: Int) = repeat(count) { vm.onDigit(it) }

    private fun reachConfirm() {
        vm.onAppear(CreateStep.ENTER)
        type(6)
        vm.onConfirm()
    }

    private fun reachWarning() {
        reachConfirm()
        type(6)
        vm.onConfirm()
    }

    private val state get() = vm.state.value

    @Test
    fun `the first appearance builds a layout and an empty input`() {
        vm.onAppear(CreateStep.ENTER)

        assertEquals(CreateStep.ENTER, state.step)
        assertEquals(10, state.digits.size)
        assertEquals(0, state.enteredCount)
        assertEquals(1, keypad.inputs.size)
    }

    @Test
    fun `digits and delete only change the count`() {
        vm.onAppear(CreateStep.ENTER)

        type(3)
        vm.onDelete()
        assertEquals(2, state.enteredCount)
        // Limit: nothing below zero, nothing above the PIN length.
        repeat(5) { vm.onDelete() }
        assertEquals(0, state.enteredCount)
        type(9)
        assertEquals(6, state.enteredCount)
    }

    @Test
    fun `a valid PIN moves to the confirm step with a new layout and a second input`() {
        vm.onAppear(CreateStep.ENTER)
        val first = state.digits
        type(6)

        vm.onConfirm()

        assertEquals(CreateStep.CONFIRM, state.step)
        assertNotEquals(first, state.digits)
        assertEquals(0, state.enteredCount)
        assertEquals(2, keypad.inputs.size)
        assertEquals(listOf(CreatePinEvent.TO_CONFIRM), events)
        assertTrue(setup.createCalls.isEmpty())
    }

    @Test
    fun `confirm before the PIN is complete does nothing`() {
        vm.onAppear(CreateStep.ENTER)
        type(5)

        vm.onConfirm()

        assertEquals(CreateStep.ENTER, state.step)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `a trivial PIN shows the error, clears the dots, changes the layout and stays`() {
        setup.validation = PinValidation.Trivial(TrivialPinReason.SEQUENCE)
        vm.onAppear(CreateStep.ENTER)
        val first = state.digits
        type(6)

        vm.onConfirm()

        assertEquals(CreateStep.ENTER, state.step)
        assertEquals(CreatePinError.TRIVIAL, state.error)
        assertEquals(0, state.enteredCount)
        assertNotEquals(first, state.digits)
        assertTrue(events.isEmpty())
        // The same input was cleared, not replaced, and it is still usable.
        assertEquals(1, keypad.inputs.size)
        assertFalse(keypad.inputs[0].isClosed())
        assertEquals(0, keypad.inputs[0].length)
    }

    @Test
    fun `typing again clears the error`() {
        setup.validation = PinValidation.Trivial(TrivialPinReason.ALL_SAME)
        vm.onAppear(CreateStep.ENTER)
        type(6)
        vm.onConfirm()

        vm.onDigit(4)

        assertEquals(null, state.error)
        assertEquals(1, state.enteredCount)
    }

    @Test
    fun `matching confirmation goes to the warning without creating anything`() {
        reachWarning()

        assertEquals(CreateStep.WARNING, state.step)
        // The probe passes acknowledged = false, so the SDK creates nothing.
        assertEquals(listOf(false), setup.createCalls)
        assertEquals(listOf(CreatePinEvent.TO_CONFIRM, CreatePinEvent.TO_WARNING), events)
        assertFalse(state.busy)
        assertFalse(state.acknowledged)
    }

    @Test
    fun `a mismatch discards both entries and returns to the first step with a new layout`() {
        reachConfirm()
        val confirmDigits = state.digits
        setup.createResults += VaultResult.Failure(VaultError.PinMismatch)
        type(6)

        vm.onConfirm()

        assertEquals(CreateStep.ENTER, state.step)
        assertEquals(CreatePinError.MISMATCH, state.error)
        assertEquals(0, state.enteredCount)
        assertNotEquals(confirmDigits, state.digits)
        assertEquals(CreatePinEvent.TO_START, events.last())
        // Both old inputs are closed and a fresh one is open.
        assertTrue(keypad.inputs[0].isClosed())
        assertTrue(keypad.inputs[1].isClosed())
        assertFalse(keypad.inputs[2].isClosed())
        // The first screen reappearing keeps the message instead of starting over.
        vm.onAppear(CreateStep.ENTER)
        assertEquals(CreatePinError.MISMATCH, state.error)
        assertEquals(3, keypad.inputs.size)
    }

    @Test
    fun `back to the first step discards both entries and builds a new layout`() {
        reachWarning()
        val warningDigits = state.digits

        vm.onAppear(CreateStep.ENTER) // the route of the first step appears again after back

        assertEquals(CreateStep.ENTER, state.step)
        assertEquals(0, state.enteredCount)
        assertNotEquals(warningDigits, state.digits)
        assertTrue(keypad.inputs[0].isClosed())
        assertTrue(keypad.inputs[1].isClosed())
        assertFalse(keypad.inputs[2].isClosed())
    }

    @Test
    fun `a later step appearing without its state starts over and asks to go back`() {
        vm.onAppear(CreateStep.WARNING)

        assertEquals(CreateStep.ENTER, state.step)
        assertEquals(listOf(CreatePinEvent.TO_START), events)
    }

    @Test
    fun `an appearance of the current step keeps the entry`() {
        vm.onAppear(CreateStep.ENTER)
        type(3)

        vm.onAppear(CreateStep.ENTER)

        assertEquals(3, state.enteredCount)
        assertEquals(1, keypad.inputs.size)
    }

    @Test
    fun `the create button needs the acknowledgement`() {
        reachWarning()

        vm.onCreate()

        assertEquals(listOf(false), setup.createCalls)
        assertFalse(state.busy)
    }

    @Test
    fun `acknowledging and creating calls the SDK with true and does not navigate`() {
        reachWarning()
        setup.createResults += VaultResult.Success(Unit)
        vm.onAcknowledgedChange(true)

        vm.onCreate()

        assertEquals(listOf(false, true), setup.createCalls)
        // No navigation event beyond the two steps: the vault state replaces the flow.
        assertEquals(listOf(CreatePinEvent.TO_CONFIRM, CreatePinEvent.TO_WARNING), events)
        assertTrue(keypad.inputs.all { it.isClosed() })
        assertTrue(state.busy)
    }

    @Test
    fun `the vault leaving NotCreated closes the inputs and resets the flow`() {
        reachWarning()

        vaultState.value = VaultState.Unlocked

        assertTrue(keypad.inputs.all { it.isClosed() })
        assertEquals(CreatePinUiState(), state)
    }

    @Test
    fun `a create failure closes the inputs and returns to the first step with a message`() {
        val cases = mapOf(
            VaultError.InsufficientMemory to CreatePinError.OUT_OF_MEMORY,
            VaultError.Locked to CreatePinError.DEVICE_LOCKED,
            VaultError.AlreadyCreated to CreatePinError.FAILED,
            VaultError.Storage(com.kyuri.vault.StorageProblem.IO) to CreatePinError.FAILED,
        )
        for ((error, expected) in cases) {
            val before = keypad.inputs.size
            events.clear()
            if (state.step != CreateStep.ENTER || before == 0) vm.onAppear(CreateStep.ENTER)
            reachWarning()
            setup.createResults += VaultResult.Failure(error)
            vm.onAcknowledgedChange(true)

            vm.onCreate()

            assertEquals(CreateStep.ENTER, state.step, "$error")
            assertEquals(expected, state.error, "$error")
            assertFalse(state.busy)
            assertEquals(CreatePinEvent.TO_START, events.last())
            assertTrue(keypad.inputs.dropLast(1).all { it.isClosed() }, "$error")
            assertFalse(keypad.inputs.last().isClosed())
        }
    }

    @Test
    fun `the keypad ignores input while creating`() {
        reachWarning()
        vm.onAcknowledgedChange(true)
        setup.gate = CompletableDeferred()
        vm.onCreate()
        assertTrue(state.busy)

        vm.onAcknowledgedChange(false)
        vm.onAppear(CreateStep.ENTER)
        vm.onConfirm()
        vm.onCreate()

        assertTrue(state.acknowledged)
        assertEquals(CreateStep.WARNING, state.step)
        assertEquals(listOf(false, true), setup.createCalls)
        assertTrue(keypad.inputs.none { it.isClosed() })
    }

    @Test
    fun `touch exploration selects the fixed layout and rebuilds an existing one`() {
        vm.onTouchExploration(true)
        vm.onAppear(CreateStep.ENTER)
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0), state.digits)
        assertTrue(state.fixedKeypad)

        vm.onTouchExploration(false)

        assertEquals(KeypadMode.SHUFFLED, keypad.modes.last())
        assertFalse(state.fixedKeypad)
        assertNotEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0), state.digits)
    }

    @Test
    fun `clearing the ViewModel closes every input`() {
        reachConfirm()
        type(2)

        vm.javaClass.getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(vm)

        assertTrue(keypad.inputs.all { it.isClosed() })
    }

    @Test
    fun `cancelling the creation scope closes the inputs on clearing and never navigates`() {
        reachWarning()
        vm.onAcknowledgedChange(true)
        setup.gate = CompletableDeferred()
        vm.onCreate()

        // The ViewModel scope is cancelled when it is cleared, which also runs onCleared.
        vm.javaClass.getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(vm)
        setup.gate?.cancel()

        assertTrue(keypad.inputs.all { it.isClosed() })
        assertEquals(listOf(CreatePinEvent.TO_CONFIRM, CreatePinEvent.TO_WARNING), events)
    }
}
