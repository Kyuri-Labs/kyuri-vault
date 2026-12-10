package com.kyuri.vault.app.unlock

import com.kyuri.vault.Lockout
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultState
import com.kyuri.vault.keypad.KeypadLayout
import com.kyuri.vault.keypad.KeypadMode
import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.keypad.PinKeypad
import com.kyuri.vault.session.LockReason
import com.kyuri.vault.session.UnlockResult
import com.kyuri.vault.session.VaultSession
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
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
            (0..9).toList().let { it.drop(modes.size % 10) + it.take(modes.size % 10) }
        }
        return newLayout(mode, digits)
    }

    override fun newInput(): PinInput = newPinInput(6).also { inputs += it }
}

private class FakeSession(initialCountdown: Duration? = null) : VaultSession {
    val countdown = MutableStateFlow(initialCountdown)
    val results = ArrayDeque<UnlockResult>()
    var gate: CompletableDeferred<Unit>? = null
    var unlockCalls = 0

    /** Whether the borrowed input was complete and open when the SDK was called. */
    val borrowedComplete = mutableListOf<Boolean>()

    override val lockoutCountdown: StateFlow<Duration?> get() = countdown

    override suspend fun unlockWithPin(pin: PinInput): UnlockResult {
        unlockCalls++
        borrowedComplete += pin.isComplete
        gate?.await()
        return results.removeFirstOrNull()
            ?: UnlockResult.WrongPin(attemptsBeforeLockout = 4, attemptsBeforeWipe = null)
    }

    override fun lock(reason: LockReason) = error("not used")

    override fun onUserInteraction() = Unit
}

private val locked = VaultState.Locked(biometricEnabled = false, biometricInvalidated = false, lockout = null)

@OptIn(ExperimentalCoroutinesApi::class)
class UnlockViewModelTest {
    private val keypad = FakeKeypad()
    private val vaultState = MutableStateFlow<VaultState>(locked)

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(session: FakeSession = FakeSession()) = UnlockViewModel(session, keypad, vaultState)

    private fun UnlockViewModel.type(count: Int) = repeat(count) { onDigit(it) }

    private fun UnlockViewModel.submitPin() {
        onAppear(touchExploration = false)
        type(6)
        onConfirm()
    }

    private val UnlockViewModel.ui get() = state.value

    private fun UnlockViewModel.clear() {
        javaClass.getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(this)
    }

    // --- appearance and layout -----------------------------------------------------------------------------

    @Test
    fun `the first appearance builds a shuffled layout and one empty input`() {
        val vm = viewModel()
        assertTrue(vm.ui.digits.isEmpty())

        vm.onAppear(touchExploration = false)

        assertEquals(10, vm.ui.digits.size)
        assertEquals(0, vm.ui.enteredCount)
        assertEquals(listOf(KeypadMode.SHUFFLED), keypad.modes)
        assertEquals(1, keypad.inputs.size)
        assertFalse(vm.ui.fixedKeypad)
    }

    @Test
    fun `every appearance builds a new layout and drops what was typed`() {
        val vm = viewModel()
        vm.onAppear(false)
        val first = vm.ui.digits
        vm.type(3)

        vm.onAppear(false) // returning from the background

        assertNotEquals(first, vm.ui.digits)
        assertEquals(0, vm.ui.enteredCount)
        assertEquals(1, keypad.inputs.size)
        assertEquals(0, keypad.inputs[0].length)
        assertFalse(keypad.inputs[0].isClosed())
    }

    @Test
    fun `TalkBack on at the first appearance uses the fixed order and the banner flag`() {
        val vm = viewModel()

        vm.onAppear(touchExploration = true)

        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0), vm.ui.digits)
        assertTrue(vm.ui.fixedKeypad)
        assertEquals(listOf(KeypadMode.FIXED), keypad.modes)
    }

    @Test
    fun `TalkBack changing later rebuilds the layout, and an unchanged flag does nothing`() {
        val vm = viewModel()
        vm.onAppear(false)

        vm.onTouchExploration(true)
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0), vm.ui.digits)
        assertTrue(vm.ui.fixedKeypad)
        vm.onTouchExploration(true)
        assertEquals(listOf(KeypadMode.SHUFFLED, KeypadMode.FIXED), keypad.modes)

        vm.onTouchExploration(false)
        assertFalse(vm.ui.fixedKeypad)
        assertEquals(KeypadMode.SHUFFLED, keypad.modes.last())
    }

    @Test
    fun `TalkBack before any appearance builds no layout`() {
        val vm = viewModel()

        vm.onTouchExploration(true)

        assertTrue(vm.ui.digits.isEmpty())
        assertTrue(vm.ui.fixedKeypad)
        assertTrue(keypad.inputs.isEmpty())
    }

    @Test
    fun `digits and delete only change the count, within the limits`() {
        val vm = viewModel()
        vm.onAppear(false)

        vm.type(3)
        vm.onDelete()
        assertEquals(2, vm.ui.enteredCount)
        repeat(5) { vm.onDelete() }
        assertEquals(0, vm.ui.enteredCount)
        vm.type(9)
        assertEquals(6, vm.ui.enteredCount)
    }

    @Test
    fun `input before the first appearance is ignored`() {
        val session = FakeSession()
        val vm = viewModel(session)

        vm.onDigit(1)
        vm.onDelete()
        vm.onConfirm()

        assertEquals(0, vm.ui.enteredCount)
        assertEquals(0, session.unlockCalls)
    }

    @Test
    fun `confirm before the PIN is complete does not call the SDK`() {
        val session = FakeSession()
        val vm = viewModel(session)
        vm.onAppear(false)
        vm.type(5)

        vm.onConfirm()

        assertEquals(0, session.unlockCalls)
        assertFalse(vm.ui.busy)
    }

    // --- wrong PIN -------------------------------------------------------------------------------------------

    @Test
    fun `a wrong PIN shows the attempts left, clears the dots and shows a new layout`() {
        val session = FakeSession()
        session.results += UnlockResult.WrongPin(attemptsBeforeLockout = 3, attemptsBeforeWipe = null)
        val vm = viewModel(session)
        vm.onAppear(false)
        val before = vm.ui.digits
        vm.type(6)

        vm.onConfirm()

        assertEquals(UnlockError.WrongPin(3), vm.ui.error)
        assertEquals(0, vm.ui.enteredCount)
        assertNotEquals(before, vm.ui.digits)
        assertFalse(vm.ui.busy)
        assertEquals(listOf(true), session.borrowedComplete)
        // The submitted input is closed and a fresh, open one replaces it.
        assertEquals(2, keypad.inputs.size)
        assertTrue(keypad.inputs[0].isClosed())
        assertFalse(keypad.inputs[1].isClosed())
        assertEquals(0, keypad.inputs[1].length)
    }

    @Test
    fun `typing again clears the wrong PIN chip`() {
        val vm = viewModel()
        vm.submitPin()
        assertEquals(UnlockError.WrongPin(4), vm.ui.error)

        vm.onDigit(1)

        assertNull(vm.ui.error)
        assertEquals(1, vm.ui.enteredCount)
    }

    @Test
    fun `the fifth wrong PIN shows the lockout instead of a chip`() {
        val session = FakeSession()
        // The SDK starts the wait while the call runs, before it returns the result.
        session.gate = CompletableDeferred()
        session.results += UnlockResult.WrongPin(attemptsBeforeLockout = 0, attemptsBeforeWipe = null)
        val vm = viewModel(session)
        vm.onAppear(false)
        vm.type(6)
        vm.onConfirm()
        session.countdown.value = 30.seconds
        session.gate?.complete(Unit)

        assertNull(vm.ui.error)
        assertEquals(30L, vm.ui.lockout?.remainingSeconds)
        assertEquals(0, vm.ui.enteredCount)
        assertTrue(keypad.inputs[0].isClosed())
    }

    @Test
    fun `no free attempt left and no countdown yet still reports the wrong PIN`() {
        val session = FakeSession()
        session.results += UnlockResult.WrongPin(attemptsBeforeLockout = 0, attemptsBeforeWipe = null)
        val vm = viewModel(session)

        vm.submitPin()

        assertEquals(UnlockError.WrongPin(0), vm.ui.error)
    }

    // --- lockout ---------------------------------------------------------------------------------------------

    @Test
    fun `an unlock that returns LockedOut disables the keypad and shows the remaining time`() {
        val session = FakeSession()
        session.gate = CompletableDeferred()
        session.results += UnlockResult.LockedOut(90.seconds)
        val vm = viewModel(session)
        vm.onAppear(false)
        vm.type(6)

        vm.onConfirm()
        session.countdown.value = 90.seconds
        session.gate?.complete(Unit)

        assertEquals(UnlockLockout(remainingSeconds = 90, failedAttempts = 0), vm.ui.lockout)
        assertNull(vm.ui.error)
        assertEquals(0, vm.ui.enteredCount)
        assertFalse(vm.ui.busy)
        assertTrue(keypad.inputs[0].isClosed())
        assertFalse(keypad.inputs.last().isClosed())
    }

    @Test
    fun `the failed attempts come from the vault state`() {
        val session = FakeSession(initialCountdown = 30.seconds)
        vaultState.value = VaultState.Locked(false, false, Lockout(7, waiting = true, 0, null))
        val vm = viewModel(session)

        assertEquals(UnlockLockout(30, failedAttempts = 7), vm.ui.lockout)

        vaultState.value = VaultState.Locked(false, false, Lockout(8, waiting = true, 0, null))
        assertEquals(8, vm.ui.lockout?.failedAttempts)
    }

    @Test
    fun `reopened during a wait the screen starts disabled with the remaining time`() {
        val session = FakeSession(initialCountdown = 4.minutes + 32.seconds)
        vaultState.value = VaultState.Locked(false, false, Lockout(7, waiting = true, 0, null))
        val vm = viewModel(session)

        vm.onAppear(false)

        assertEquals(UnlockLockout(272, 7), vm.ui.lockout)
        assertEquals(10, vm.ui.digits.size)
        assertFalse(vm.ui.waitEnded)
    }

    @Test
    fun `digits, delete and confirm do nothing while the wait runs`() {
        val session = FakeSession(initialCountdown = 30.seconds)
        val vm = viewModel(session)
        vm.onAppear(false)

        vm.type(6)
        vm.onDelete()
        vm.onConfirm()

        assertEquals(0, vm.ui.enteredCount)
        assertEquals(0, session.unlockCalls)
        assertEquals(0, keypad.inputs[0].length)
    }

    @Test
    fun `a wait that starts while typing discards the digits`() {
        val session = FakeSession()
        val vm = viewModel(session)
        vm.onAppear(false)
        vm.type(4)

        session.countdown.value = 30.seconds

        assertEquals(0, vm.ui.enteredCount)
        assertEquals(0, keypad.inputs[0].length)
    }

    @Test
    fun `the countdown follows the SDK flow once per second in virtual time`() = runTest {
        val session = FakeSession(initialCountdown = 5.seconds)
        val vm = viewModel(session)
        vm.onAppear(false)
        // The SDK ticks once per second; the fake does the same on the test clock.
        backgroundScopeTicker(session, from = 5)
        runCurrent()
        assertEquals(5L, vm.ui.lockout?.remainingSeconds)

        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(4L, vm.ui.lockout?.remainingSeconds)

        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(2L, vm.ui.lockout?.remainingSeconds)
    }

    private fun kotlinx.coroutines.test.TestScope.backgroundScopeTicker(session: FakeSession, from: Int) {
        backgroundScope.launch {
            for (left in from - 1 downTo 1) {
                kotlinx.coroutines.delay(1_000)
                session.countdown.value = left.seconds
            }
            kotlinx.coroutines.delay(1_000)
            session.countdown.value = null
        }
    }

    @Test
    fun `when the wait ends the keypad is enabled again with a new layout`() = runTest {
        val session = FakeSession(initialCountdown = 2.seconds)
        val vm = viewModel(session)
        vm.onAppear(false)
        val duringWait = vm.ui.digits
        backgroundScopeTicker(session, from = 2)
        runCurrent()
        assertEquals(2L, vm.ui.lockout?.remainingSeconds)

        advanceTimeBy(2_000)
        runCurrent()

        assertNull(vm.ui.lockout)
        assertNotEquals(duringWait, vm.ui.digits)
        assertEquals(10, vm.ui.digits.size)
        assertTrue(vm.ui.waitEnded)
        assertNull(vm.ui.error)
        // Usable again: the first input was replaced by an open, empty one.
        assertTrue(keypad.inputs[0].isClosed())
        vm.onDigit(1)
        assertEquals(1, vm.ui.enteredCount)
        assertFalse(vm.ui.waitEnded)
    }

    @Test
    fun `the wait ending with TalkBack on keeps the fixed order`() {
        val session = FakeSession(initialCountdown = 2.seconds)
        val vm = viewModel(session)
        vm.onAppear(touchExploration = true)

        session.countdown.value = null

        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0), vm.ui.digits)
        assertEquals(KeypadMode.FIXED, keypad.modes.last())
        assertTrue(vm.ui.waitEnded)
    }

    @Test
    fun `a wait ending before the first appearance builds nothing`() {
        val session = FakeSession(initialCountdown = 2.seconds)
        val vm = viewModel(session)

        session.countdown.value = null

        assertNull(vm.ui.lockout)
        assertTrue(vm.ui.digits.isEmpty())
        assertTrue(keypad.inputs.isEmpty())
    }

    @Test
    fun `the remaining time is rounded up to whole seconds and never shows zero while waiting`() {
        val session = FakeSession(initialCountdown = 29_500.milliseconds)
        val vm = viewModel(session)
        assertEquals(30L, vm.ui.lockout?.remainingSeconds)

        session.countdown.value = 1.milliseconds
        assertEquals(1L, vm.ui.lockout?.remainingSeconds)

        session.countdown.value = Duration.ZERO
        assertEquals(0L, vm.ui.lockout?.remainingSeconds)
    }

    // --- other failures --------------------------------------------------------------------------------------

    @Test
    fun `failures map to their chip, with the input replaced and a new layout`() {
        val cases = listOf(
            VaultError.Locked to UnlockError.DeviceLocked,
            VaultError.InsufficientMemory to UnlockError.OutOfMemory,
            VaultError.Storage(com.kyuri.vault.StorageProblem.IO) to UnlockError.Failed,
            VaultError.IntegrityFailure to UnlockError.Failed,
            VaultError.KeyInvalidated to null,
            VaultError.InvalidState to null,
        )
        for ((error, expected) in cases) {
            val session = FakeSession()
            session.results += UnlockResult.Failure(error)
            val vm = viewModel(session)
            val inputsBefore = keypad.inputs.size

            vm.submitPin()

            assertEquals(expected, vm.ui.error, "$error")
            assertFalse(vm.ui.busy, "$error")
            assertEquals(0, vm.ui.enteredCount, "$error")
            assertTrue(keypad.inputs[inputsBefore].isClosed(), "$error")
            assertFalse(keypad.inputs.last().isClosed(), "$error")
        }
    }

    // --- success and leaving ---------------------------------------------------------------------------------

    @Test
    fun `success closes the input and stays busy until the state moves, without navigating`() {
        val session = FakeSession()
        session.results += UnlockResult.Success
        val vm = viewModel(session)

        vm.submitPin()

        assertTrue(keypad.inputs.all { it.isClosed() })
        assertEquals(1, keypad.inputs.size)
        assertTrue(vm.ui.busy)
        // The pad cannot be used meanwhile.
        vm.onDigit(1)
        vm.onConfirm()
        assertEquals(1, session.unlockCalls)
    }

    @Test
    fun `a wipe closes the input`() {
        val session = FakeSession()
        session.results += UnlockResult.VaultWiped
        val vm = viewModel(session)

        vm.submitPin()
        vaultState.value = VaultState.NotCreated

        assertTrue(keypad.inputs.all { it.isClosed() })
        assertTrue(vm.ui.digits.isEmpty())
        assertFalse(vm.ui.busy)
    }

    @Test
    fun `the vault becoming Unlocked closes the input and drops the layout`() {
        val vm = viewModel()
        vm.onAppear(false)
        vm.type(3)

        vaultState.value = VaultState.Unlocked

        assertTrue(keypad.inputs.all { it.isClosed() })
        assertTrue(vm.ui.digits.isEmpty())
        assertEquals(0, vm.ui.enteredCount)
        // A late appearance does not reopen anything while the vault is not Locked.
        vm.onAppear(false)
        assertEquals(1, keypad.inputs.size)
    }

    @Test
    fun `the vault becoming Unrecoverable closes the input`() {
        val vm = viewModel()
        vm.onAppear(false)

        vaultState.value = VaultState.Unrecoverable(com.kyuri.vault.UnrecoverableReason.KEY_INVALIDATED)

        assertTrue(keypad.inputs.all { it.isClosed() })
    }

    @Test
    fun `a result that arrives after the vault left Locked is ignored`() {
        val session = FakeSession()
        session.gate = CompletableDeferred()
        session.results += UnlockResult.WrongPin(2, null)
        val vm = viewModel(session)
        vm.submitPin()
        assertTrue(vm.ui.busy)

        vaultState.value = VaultState.Unlocked
        session.gate?.complete(Unit)

        assertNull(vm.ui.error)
        assertTrue(vm.ui.digits.isEmpty())
        assertEquals(1, keypad.inputs.size)
        assertTrue(keypad.inputs[0].isClosed())
    }

    @Test
    fun `the PIN is checked once and the pad is ignored while the check runs`() {
        val session = FakeSession()
        session.gate = CompletableDeferred()
        val vm = viewModel(session)
        vm.submitPin()

        vm.onDigit(1)
        vm.onDelete()
        vm.onConfirm()

        assertTrue(vm.ui.busy)
        assertEquals(6, vm.ui.enteredCount)
        assertEquals(1, session.unlockCalls)
        assertFalse(keypad.inputs[0].isClosed())

        session.gate?.complete(Unit)
        assertFalse(vm.ui.busy)
    }

    @Test
    fun `an appearance while the check runs keeps the input being checked`() {
        val session = FakeSession()
        session.gate = CompletableDeferred()
        val vm = viewModel(session)
        vm.submitPin()

        vm.onAppear(touchExploration = true)

        assertEquals(1, keypad.inputs.size)
        assertEquals(6, keypad.inputs[0].length)
        assertFalse(keypad.inputs[0].isClosed())
        assertTrue(vm.ui.fixedKeypad)
    }

    @Test
    fun `clearing the ViewModel closes the input`() {
        val vm = viewModel()
        vm.onAppear(false)
        vm.type(2)

        vm.clear()

        assertTrue(keypad.inputs.all { it.isClosed() })
    }

    @Test
    fun `clearing the ViewModel while the check runs closes the input and shows nothing afterwards`() {
        val session = FakeSession()
        session.gate = CompletableDeferred()
        session.results += UnlockResult.WrongPin(2, null)
        val vm = viewModel(session)
        vm.submitPin()

        vm.clear()
        session.gate?.complete(Unit)

        assertTrue(keypad.inputs.all { it.isClosed() })
        assertEquals(1, keypad.inputs.size)
        assertNull(vm.ui.error)
    }
}
