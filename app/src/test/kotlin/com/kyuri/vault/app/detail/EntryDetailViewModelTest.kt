package com.kyuri.vault.app.detail

import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.app.messages.UserMessage
import com.kyuri.vault.app.messages.UserMessages
import com.kyuri.vault.entries.EntryId
import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.session.LockReason
import com.kyuri.vault.session.UnlockResult
import com.kyuri.vault.session.VaultSession
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CancellationException

@OptIn(ExperimentalCoroutinesApi::class)
class EntryDetailViewModelTest {
    private class RecordingSession : VaultSession {
        var interactions = 0

        override suspend fun unlockWithPin(pin: PinInput): UnlockResult = error("not used by the detail screen")

        override fun lock(reason: LockReason) = Unit

        override fun onUserInteraction() {
            interactions++
        }

        override val lockoutCountdown: StateFlow<Duration?> = MutableStateFlow(null)
    }

    private val entries = FakeDetailEntries()
    private val session = RecordingSession()
    private val messages = UserMessages()
    private val vaultState = MutableStateFlow<VaultState>(VaultState.Unlocked)

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(id: String = "a") = EntryDetailViewModel(id, session, entries, messages, vaultState)

    private fun failure(error: VaultError) = VaultResult.Failure(error)

    // --- Loading -----------------------------------------------------------------------------------------------------

    @Test
    fun `it loads the entry it was created for`() = runTest {
        entries.detailResult = VaultResult.Success(loginDetail(id = "x"))

        val vm = viewModel("x")

        assertEquals(listOf(EntryId("x")), entries.detailCalls)
        assertEquals(DetailContent.Loaded(loginDetail(id = "x")), vm.state.value.content)
        assertFalse(vm.state.value.finished)
    }

    @Test
    fun `an entry that no longer exists finishes the screen without an error`() = runTest {
        entries.detailResult = failure(VaultError.NotFound)

        val vm = viewModel()

        assertTrue(vm.state.value.finished)
        assertEquals(DetailContent.Loading, vm.state.value.content)
        assertNull(vm.state.value.deleteError)
        assertNull(messages.pending.value)
    }

    @Test
    fun `a lock while loading shows no failure`() = runTest {
        entries.detailResult = failure(VaultError.Locked)

        val vm = viewModel()

        assertEquals(DetailContent.Loading, vm.state.value.content)
        assertFalse(vm.state.value.finished)
    }

    @Test
    fun `a storage failure shows the read failure and retry loads again`() = runTest {
        entries.detailResult = failure(VaultError.Storage(StorageProblem.DATABASE))
        val vm = viewModel()
        assertEquals(DetailContent.LoadFailed, vm.state.value.content)

        entries.detailResult = VaultResult.Success(noteDetail())
        vm.onRetry()

        assertEquals(DetailContent.Loaded(noteDetail()), vm.state.value.content)
        assertEquals(2, entries.detailCalls.size)
    }

    @Test
    fun `an integrity failure is a read failure and never an empty entry`() = runTest {
        entries.detailResult = failure(VaultError.IntegrityFailure)

        assertEquals(DetailContent.LoadFailed, viewModel().state.value.content)
    }

    @Test
    fun `retry does nothing unless the read failed`() = runTest {
        val vm = viewModel()

        vm.onRetry()

        assertEquals(1, entries.detailCalls.size)
    }

    @Test
    fun `a cancellation while loading is not turned into a failure`() = runTest {
        entries.detailFailure = CancellationException("cancelled")

        val vm = viewModel()

        assertEquals(DetailContent.Loading, vm.state.value.content)
        assertFalse(vm.state.value.finished)
    }

    // --- Deletion ----------------------------------------------------------------------------------------------------

    @Test
    fun `a confirmed deletion deletes that entry, posts the notice and finishes`() = runTest {
        val vm = viewModel("a")

        vm.onDelete()

        assertEquals(listOf(EntryId("a")), entries.deleteCalls)
        assertEquals(UserMessage.ENTRY_DELETED, messages.pending.value)
        assertTrue(vm.state.value.finished)
        assertFalse(vm.state.value.deleting)
        assertEquals(1, session.interactions)
    }

    @Test
    fun `while a delete runs the screen is deleting and a second delete is ignored`() = runTest {
        val gate = CompletableDeferred<Unit>()
        entries.deleteGate = gate
        val vm = viewModel()

        vm.onDelete()
        vm.onDelete()

        assertTrue(vm.state.value.deleting)
        assertEquals(1, entries.deleteCalls.size)
        assertNull(messages.pending.value)

        gate.complete(Unit)

        assertFalse(vm.state.value.deleting)
        assertTrue(vm.state.value.finished)
    }

    @Test
    fun `delete is ignored before the entry is loaded and after it finished`() = runTest {
        entries.detailResult = failure(VaultError.Storage(StorageProblem.DATABASE))
        val failed = viewModel()
        failed.onDelete()
        assertTrue(entries.deleteCalls.isEmpty())

        entries.detailResult = VaultResult.Success(loginDetail())
        val vm = viewModel()
        vm.onDelete()
        vm.onDelete()
        assertEquals(1, entries.deleteCalls.size)
    }

    @Test
    fun `an entry that is already gone on delete finishes silently`() = runTest {
        entries.deleteResult = failure(VaultError.NotFound)
        val vm = viewModel()

        vm.onDelete()

        assertTrue(vm.state.value.finished)
        assertNull(vm.state.value.deleteError)
        assertNull(messages.pending.value)
    }

    @Test
    fun `a storage failure on delete keeps the entry and allows another try`() = runTest {
        entries.deleteResult = failure(VaultError.Storage(StorageProblem.DISK_FULL))
        val vm = viewModel()

        vm.onDelete()

        assertEquals(DeleteError.FAILED, vm.state.value.deleteError)
        assertFalse(vm.state.value.finished)
        assertFalse(vm.state.value.deleting)
        assertNull(messages.pending.value)
        assertInstanceOf(DetailContent.Loaded::class.java, vm.state.value.content)

        entries.deleteResult = VaultResult.Success(Unit)
        vm.onDelete()

        assertNull(vm.state.value.deleteError)
        assertTrue(vm.state.value.finished)
        assertEquals(UserMessage.ENTRY_DELETED, messages.pending.value)
    }

    @Test
    fun `a lock during the delete is reported and posts no notice`() = runTest {
        entries.deleteResult = failure(VaultError.Locked)
        val vm = viewModel()

        vm.onDelete()

        assertEquals(DeleteError.LOCKED, vm.state.value.deleteError)
        assertNull(messages.pending.value)
    }

    @Test
    fun `a delete that succeeds after the vault locked posts no notice`() = runTest {
        val gate = CompletableDeferred<Unit>()
        entries.deleteGate = gate
        val vm = viewModel()
        vm.onDelete()

        vaultState.value = VaultState.Locked(biometricEnabled = false, biometricInvalidated = false, lockout = null)
        gate.complete(Unit)

        assertNull(messages.pending.value)
        assertTrue(vm.state.value.finished)
    }
}
