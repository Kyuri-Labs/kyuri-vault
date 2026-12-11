package com.kyuri.vault.app.register

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.entries.DraftField
import com.kyuri.vault.entries.EntryDraft
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.entries.FieldError
import com.kyuri.vault.entries.ValidationError
import com.kyuri.vault.entries.ValidationReport
import com.kyuri.vault.entries.ValidationWarning
import com.kyuri.vault.entries.WifiSecurity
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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EntryFormViewModelTest {
    private class RecordingSession : VaultSession {
        var interactions = 0

        override suspend fun unlockWithPin(pin: PinInput): UnlockResult = error("not used by the form")

        override fun lock(reason: LockReason) = Unit

        override fun onUserInteraction() {
            interactions++
        }

        override val lockoutCountdown: StateFlow<Duration?> = MutableStateFlow(null)
    }

    private val dispatcher = UnconfinedTestDispatcher()
    private val session = RecordingSession()
    private val entries = FakeFormEntries()
    private val vaultState = MutableStateFlow<VaultState>(VaultState.Unlocked)

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = EntryFormViewModel(session, entries, vaultState)

    /** Types into a secret field the way the user would and lets the snapshot observers run. */
    private fun TextFieldState.type(text: String) {
        setTextAndPlaceCursorAtEnd(text)
        Snapshot.sendApplyNotifications()
    }

    private fun TextFieldState.clearAndNotify() {
        clearText()
        Snapshot.sendApplyNotifications()
    }

    private fun EntryFormViewModel.fillLogin(name: String = "Banco", password: String = "s3cret") {
        onNameChange(name)
        secrets.loginPassword.type(password)
    }

    private fun assertEveryDraftClosed() {
        assertTrue(entries.drafts.isNotEmpty())
        entries.drafts.forEach { draft -> draft.secretValues().forEach { assertTrue(it.isClosed()) } }
    }

    // --- Validation on every change -------------------------------------------------------------------------------

    @Test
    fun `a fresh form cannot be saved and shows no error`() = runTest(dispatcher) {
        val vm = viewModel()

        val state = vm.state.value
        assertFalse(state.canSave)
        assertFalse(state.isDirty)
        EntryFormUiState().errors.keys.forEach { assertNull(state.visibleError(it)) }
        assertTrue(state.touched.isEmpty())
    }

    @Test
    fun `errors of an untouched field stay hidden and a touched field shows its error`() = runTest(dispatcher) {
        val vm = viewModel()

        // The SDK reports NameRequired and PasswordRequired, but nothing was edited yet.
        assertEquals(ValidationError.NameRequired, vm.state.value.errors[DraftField.NAME])
        assertNull(vm.state.value.visibleError(DraftField.NAME))

        vm.onNameChange(" ")

        assertEquals(ValidationError.NameRequired, vm.state.value.visibleError(DraftField.NAME))
        assertNull(vm.state.value.visibleError(DraftField.PASSWORD))
    }

    @Test
    fun `a valid login can be saved and a typed value reaches the SDK as characters`() = runTest(dispatcher) {
        val vm = viewModel()

        vm.fillLogin(password = "s3cret")

        assertTrue(vm.state.value.canSave)
        assertTrue(entries.seenSecrets.any { it.contentEquals("s3cret".toCharArray()) })
    }

    @Test
    fun `every draft built to validate is closed`() = runTest(dispatcher) {
        val vm = viewModel()

        vm.fillLogin()
        vm.onNameChange("Banco 2")
        vm.secrets.loginPassword.type("otra")
        vm.onTypeSelected(EntryType.CARD)
        vm.secrets.cardNumber.type(FakeFormEntries.VALID_CARD)

        assertTrue(entries.validateCalls >= 5)
        assertEveryDraftClosed()
    }

    @Test
    fun `the draft is closed also when validate throws`() = runTest(dispatcher) {
        val vm = viewModel()
        entries.validateFailure = IllegalStateException("boom")

        val failure = runCatching { vm.onNameChange("Banco") }

        assertTrue(failure.exceptionOrNull() is IllegalStateException)
        assertEveryDraftClosed()
    }

    @Test
    fun `typing into a secret field validates without the screen reporting it`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onNameChange("Banco")
        val before = entries.validateCalls

        vm.secrets.loginPassword.type("abc")

        assertTrue(entries.validateCalls > before)
        assertTrue(vm.state.value.canSave)
    }

    @Test
    fun `clearing a secret field validates again and Save is disabled`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.fillLogin()
        assertTrue(vm.state.value.canSave)

        vm.secrets.loginPassword.clearAndNotify()

        assertFalse(vm.state.value.canSave)
        assertEquals(ValidationError.PasswordRequired, vm.state.value.errors[DraftField.PASSWORD])
    }

    @Test
    fun `an unpaired surrogate in a password is InvalidCharacters on that field`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onNameChange("Banco")

        vm.secrets.loginPassword.type("ab\uD83D")
        vm.onSecretEdited(DraftField.PASSWORD)

        assertEquals(ValidationError.InvalidCharacters, vm.state.value.visibleError(DraftField.PASSWORD))
        assertFalse(vm.state.value.canSave)
    }

    @Test
    fun `a card number that fails the check keeps Save disabled`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onTypeSelected(EntryType.CARD)
        vm.onNameChange("Visa")
        vm.onHolderChange("ANA")
        vm.secrets.cardNumber.type("4111111111111112")
        vm.onSecretEdited(DraftField.CARD_NUMBER)

        assertEquals(ValidationError.CardNumberInvalid, vm.state.value.visibleError(DraftField.CARD_NUMBER))
        assertFalse(vm.state.value.canSave)
    }

    @Test
    fun `a secret edit forwards user activity and touches the field`() = runTest(dispatcher) {
        val vm = viewModel()
        val before = session.interactions

        vm.onSecretEdited(DraftField.PASSWORD)

        assertEquals(before + 1, session.interactions)
        assertTrue(DraftField.PASSWORD in vm.state.value.touched)
    }

    @Test
    fun `every non-secret edit counts as user activity`() = runTest(dispatcher) {
        val vm = viewModel()
        val before = session.interactions

        vm.onNameChange("a")
        vm.onUsernameChange("b")
        vm.onHolderChange("c")
        vm.onExpiryChange("d")
        vm.onSecurityChange(WifiSecurity.WPA2)

        assertEquals(before + 5, session.interactions)
    }

    // --- Type selector and the secrets ------------------------------------------------------------------------------

    @Test
    fun `a type change keeps the name and clears every secret field`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.fillLogin(name = "Banco", password = "s3cret")

        vm.onTypeSelected(EntryType.CARD)

        assertEquals("Banco", vm.state.value.name)
        assertEquals(EntryType.CARD, vm.state.value.type)
        assertFalse(vm.secrets.anyNotEmpty())
    }

    @Test
    fun `choosing the same type again keeps what was typed`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.fillLogin()

        vm.onTypeSelected(EntryType.LOGIN)

        assertTrue(vm.secrets.anyNotEmpty())
    }

    @Test
    fun `a type change drops the touched marks of the other fields`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onNameChange("Banco")
        vm.onSecretEdited(DraftField.PASSWORD)

        vm.onTypeSelected(EntryType.NOTE)

        assertEquals(setOf(DraftField.NAME), vm.state.value.touched)
    }

    @Test
    fun `an open network hides and clears the password`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onTypeSelected(EntryType.WIFI)
        vm.onNameChange("Casa")
        vm.onSecurityChange(WifiSecurity.WPA2)
        vm.secrets.wifiPassword.type("12345678")

        vm.onSecurityChange(WifiSecurity.OPEN)

        assertEquals(0, vm.secrets.wifiPassword.text.length)
        val last = entries.drafts.last() as EntryDraft.Wifi
        assertNull(last.password)
        assertTrue(vm.state.value.canSave)
    }

    @Test
    fun `a WEP network shows the warning and can still be saved`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onTypeSelected(EntryType.WIFI)
        vm.onNameChange("Casa")
        vm.onSecurityChange(WifiSecurity.WEP)
        vm.secrets.wifiPassword.type("12345")

        assertEquals(
            ValidationWarning.WepObsolete,
            vm.state.value.warningOn(DraftField.WIFI_SECURITY),
        )
        assertTrue(vm.state.value.canSave)
    }

    @Test
    fun `a wifi without a chosen security shows the choose-one error once something was edited`() =
        runTest(dispatcher) {
            val vm = viewModel()
            vm.onTypeSelected(EntryType.WIFI)
            assertNull(vm.state.value.visibleError(DraftField.WIFI_SECURITY))

            vm.onNameChange("Casa")

            assertEquals(ValidationError.SecurityRequired, vm.state.value.visibleError(DraftField.WIFI_SECURITY))
        }

    @Test
    fun `the note counter counts UTF-8 bytes of the field`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onTypeSelected(EntryType.NOTE)

        // 1 + 2 + 3 + 4 bytes.
        vm.secrets.noteContent.type("aé€😀")

        assertEquals(10, vm.state.value.noteBytes)
    }

    @Test
    fun `utf8Length handles the limits`() {
        assertEquals(0, utf8Length(""))
        assertEquals(1, utf8Length("a"))
        assertEquals(2, utf8Length("\u0080"))
        assertEquals(3, utf8Length("ࠀ"))
        assertEquals(4, utf8Length("😀"))
        // A lone surrogate is counted as 3 bytes, the size of its (invalid) three-byte form.
        assertEquals(3, utf8Length("\uD83D"))
        assertEquals(3, utf8Length("\uDE00"))
        assertEquals(65536, utf8Length("a".repeat(65536)))
    }

    @Test
    fun `dirty follows what the user typed`() = runTest(dispatcher) {
        val vm = viewModel()
        assertFalse(vm.state.value.isDirty)

        vm.secrets.loginPassword.type("x")
        assertTrue(vm.state.value.isDirty)

        vm.secrets.loginPassword.clearAndNotify()
        assertFalse(vm.state.value.isDirty)

        vm.onUsernameChange("ana")
        assertTrue(vm.state.value.isDirty)
    }

    // --- Saving -----------------------------------------------------------------------------------------------------

    @Test
    fun `saving creates the entry, closes the draft, clears the secrets and finishes`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.fillLogin(password = "s3cret")
        entries.seenSecrets.clear()

        vm.onSave()

        assertEquals(1, entries.createCalls)
        val created = entries.drafts.last() as EntryDraft.Login
        assertEquals("Banco", created.name)
        assertTrue(entries.seenSecrets.single().contentEquals("s3cret".toCharArray()))
        assertEveryDraftClosed()
        assertFalse(vm.secrets.anyNotEmpty())
        assertTrue(vm.state.value.saved)
        assertFalse(vm.state.value.saving)
    }

    @Test
    fun `save is ignored while the form has errors`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onNameChange("Banco")

        vm.onSave()

        assertEquals(0, entries.createCalls)
        assertFalse(vm.state.value.saved)
    }

    @Test
    fun `a second tap on Save while saving does not create twice`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.fillLogin()
        entries.gate = CompletableDeferred()

        vm.onSave()
        vm.onSave()

        assertEquals(1, entries.createCalls)
        assertTrue(vm.state.value.saving)

        entries.gate!!.complete(Unit)
        assertTrue(vm.state.value.saved)
        vm.onSave()
        assertEquals(1, entries.createCalls)
    }

    @Test
    fun `a full disk is shown and keeps what was typed`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.fillLogin()
        entries.createResult = VaultResult.Failure(VaultError.Storage(StorageProblem.DISK_FULL))

        vm.onSave()

        assertEquals(SaveError.DISK_FULL, vm.state.value.saveError)
        assertFalse(vm.state.value.saved)
        assertFalse(vm.state.value.saving)
        assertTrue(vm.secrets.anyNotEmpty())
        assertEveryDraftClosed()
    }

    @Test
    fun `other storage errors, a lock and any other failure are told apart`() = runTest(dispatcher) {
        val cases = listOf(
            VaultError.Storage(StorageProblem.DATABASE) to SaveError.STORAGE,
            VaultError.Storage(StorageProblem.IO) to SaveError.STORAGE,
            VaultError.Locked to SaveError.LOCKED,
            VaultError.InvalidState to SaveError.FAILED,
        )
        cases.forEach { (error, expected) ->
            val vm = viewModel()
            vm.fillLogin()
            entries.createResult = VaultResult.Failure(error)

            vm.onSave()

            assertEquals(expected, vm.state.value.saveError)
            assertFalse(vm.state.value.saving)
            assertTrue(vm.secrets.anyNotEmpty())
        }
        assertEveryDraftClosed()
    }

    @Test
    fun `a validation failure from create is shown on the fields`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.fillLogin()
        val report = ValidationReport(listOf(FieldError(DraftField.NAME, ValidationError.NameTooLong)), emptyList())
        entries.createResult = VaultResult.Failure(VaultError.Validation(report))

        vm.onSave()

        assertEquals(ValidationError.NameTooLong, vm.state.value.errors[DraftField.NAME])
        assertFalse(vm.state.value.canSave)
        assertNull(vm.state.value.saveError)
        assertEveryDraftClosed()
    }

    @Test
    fun `editing after a failure removes the failure message`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.fillLogin()
        entries.createResult = VaultResult.Failure(VaultError.Storage(StorageProblem.DISK_FULL))
        vm.onSave()

        vm.onNameChange("Otro")

        assertNull(vm.state.value.saveError)
    }

    @Test
    fun `clearing the view model while saving closes the draft and clears the secrets`() = runTest(dispatcher) {
        val store = ViewModelStore()
        val vm = provide(store)
        vm.fillLogin()
        entries.gate = CompletableDeferred()
        vm.onSave()
        assertTrue(vm.state.value.saving)

        store.clear()

        assertEveryDraftClosed()
        assertFalse(vm.secrets.anyNotEmpty())
        assertFalse(vm.state.value.saved)
    }

    // --- Clearing ---------------------------------------------------------------------------------------------------

    @Test
    fun `onCleared clears every secret field`() = runTest(dispatcher) {
        val store = ViewModelStore()
        val vm = provide(store)
        vm.secrets.loginPassword.type("a")
        vm.secrets.cardNumber.type("b")
        vm.secrets.cardCvv.type("c")
        vm.secrets.wifiPassword.type("d")
        vm.secrets.noteContent.type("e")

        store.clear()

        assertFalse(vm.secrets.anyNotEmpty())
    }

    @Test
    fun `leaving Unlocked clears the secret fields at once`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.fillLogin()
        assertTrue(vm.secrets.anyNotEmpty())

        vaultState.value = VaultState.Locked(biometricEnabled = false, biometricInvalidated = false, lockout = null)

        assertFalse(vm.secrets.anyNotEmpty())
    }

    @Test
    fun `discarding clears the secret fields`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.fillLogin()

        vm.onDiscard()

        assertFalse(vm.secrets.anyNotEmpty())
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun `cleared fields keep no undo history of the text`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.secrets.loginPassword.type("s3cret")

        vm.secrets.clearAll()

        assertFalse(vm.secrets.loginPassword.undoState.canUndo)
    }

    // --- Nothing secret outside the secret fields ----------------------------------------------------------------

    @Test
    fun `the view model has no SavedStateHandle to put anything in`() {
        val parameters = EntryFormViewModel::class.java.declaredConstructors.flatMap { it.parameterTypes.toList() }

        assertFalse(parameters.any { SavedStateHandle::class.java.isAssignableFrom(it) })
    }

    @Test
    fun `the state and the holder print no secret`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.fillLogin(password = "hunter2")

        assertFalse(vm.state.value.toString().contains("hunter2"))
        assertFalse(vm.secrets.toString().contains("hunter2"))
        entries.drafts.forEach { assertFalse(it.toString().contains("hunter2")) }
    }

    private fun provide(store: ViewModelStore): EntryFormViewModel {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = viewModel() as T
        }
        return ViewModelProvider.create(store, factory)[EntryFormViewModel::class.java]
    }
}
