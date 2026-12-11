package com.kyuri.vault.app.vault

import androidx.lifecycle.SavedStateHandle
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.app.messages.UserMessage
import com.kyuri.vault.app.messages.UserMessages
import com.kyuri.vault.entries.EntryDetail
import com.kyuri.vault.entries.EntryDraft
import com.kyuri.vault.entries.EntryId
import com.kyuri.vault.entries.EntryQuery
import com.kyuri.vault.entries.EntryRepository
import com.kyuri.vault.entries.EntrySubtitle
import com.kyuri.vault.entries.EntrySummary
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.entries.ValidationReport
import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.session.LockReason
import com.kyuri.vault.session.UnlockResult
import com.kyuri.vault.session.VaultSession
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VaultViewModelTest {
    private class RecordingSession : VaultSession {
        val locks = mutableListOf<LockReason>()
        var interactions = 0

        override suspend fun unlockWithPin(pin: PinInput): UnlockResult = error("not used by the vault screen")

        override fun lock(reason: LockReason) {
            locks += reason
        }

        override fun onUserInteraction() {
            interactions++
        }

        override val lockoutCountdown: StateFlow<Duration?> = MutableStateFlow(null)
    }

    /**
     * Fake of the SDK list: emits what the test sets, filtered the way the SDK does it for the cases used here
     * (type, and name containment ignoring case). It records every query it was asked to observe.
     */
    private class FakeEntries : EntryRepository {
        val source = MutableSharedFlow<VaultResult<List<EntrySummary>>>(replay = 1)
        val queries = mutableListOf<EntryQuery>()

        fun emit(vararg entries: EntrySummary) {
            source.tryEmit(VaultResult.Success(entries.toList()))
        }

        fun fail() {
            source.tryEmit(VaultResult.Failure(VaultError.Storage(StorageProblem.DATABASE)))
        }

        override fun observeSummaries(query: EntryQuery): Flow<VaultResult<List<EntrySummary>>> {
            queries += query
            return source.map { result ->
                when (result) {
                    is VaultResult.Failure -> result
                    is VaultResult.Success -> VaultResult.Success(
                        result.value.filter {
                            (query.type == null || it.type == query.type) &&
                                it.name.contains(query.text, ignoreCase = true)
                        },
                    )
                }
            }
        }

        override suspend fun getDetail(id: EntryId): VaultResult<EntryDetail> = error("not used by the list")

        override fun validate(draft: EntryDraft): ValidationReport = error("not used by the list")

        override suspend fun create(draft: EntryDraft): VaultResult<EntryId> = error("not used by the list")

        override suspend fun delete(id: EntryId): VaultResult<Unit> = error("not used by the list")
    }

    private val dispatcher = UnconfinedTestDispatcher()
    private val session = RecordingSession()
    private val entries = FakeEntries()
    private val messages = UserMessages()

    private val bank = summary("1", EntryType.LOGIN, "Banco")
    private val visa = summary("2", EntryType.CARD, "Visa Banco")
    private val home = summary("3", EntryType.WIFI, "Casa")

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun summary(id: String, type: EntryType, name: String) = EntrySummary(
        id = EntryId(id),
        type = type,
        name = name,
        subtitle = EntrySubtitle.Username("user"),
        createdAt = Instant.fromEpochMilliseconds(0),
        updatedAt = Instant.fromEpochMilliseconds(0),
    )

    private fun viewModel(handle: SavedStateHandle = SavedStateHandle()) =
        VaultViewModel(session, entries, messages, handle)

    @Test
    fun `the content is loading until the list is emitted`() = runTest(dispatcher) {
        val vm = viewModel()

        assertEquals(VaultContent.Loading, vm.state.value.content)
    }

    @Test
    fun `a vault without entries is the empty vault`() = runTest(dispatcher) {
        val vm = viewModel()

        entries.emit()

        assertEquals(VaultContent.EmptyVault, vm.state.value.content)
    }

    @Test
    fun `entries are shown in the order the SDK returned them`() = runTest(dispatcher) {
        val vm = viewModel()

        entries.emit(visa, bank, home)

        assertEquals(VaultContent.Entries(listOf(visa, bank, home)), vm.state.value.content)
    }

    @Test
    fun `a new emission updates the list`() = runTest(dispatcher) {
        val vm = viewModel()
        entries.emit(bank)

        entries.emit(home, bank)

        assertEquals(VaultContent.Entries(listOf(home, bank)), vm.state.value.content)
    }

    @Test
    fun `a failure to read is never the empty vault`() = runTest(dispatcher) {
        val vm = viewModel()

        entries.fail()

        assertEquals(VaultContent.ReadFailed, vm.state.value.content)
    }

    @Test
    fun `a failure while a search is active is also a read failure`() = runTest(dispatcher) {
        val vm = viewModel()
        entries.emit(bank)
        vm.onSearchChange("ban")

        entries.fail()

        assertEquals(VaultContent.ReadFailed, vm.state.value.content)
    }

    @Test
    fun `the list recovers after a failure when the query changes`() = runTest(dispatcher) {
        val vm = viewModel()
        entries.fail()

        entries.emit(bank)
        vm.onSearchChange("b")

        assertEquals(VaultContent.Entries(listOf(bank)), vm.state.value.content)
    }

    @Test
    fun `entries that do not match the search are no results, not an empty vault`() = runTest(dispatcher) {
        val vm = viewModel()
        entries.emit(bank, home)

        vm.onSearchChange("zzz")

        assertEquals(VaultContent.NoResults, vm.state.value.content)
        assertEquals("zzz", vm.state.value.searchText)
    }

    @Test
    fun `a type without entries is no results`() = runTest(dispatcher) {
        val vm = viewModel()
        entries.emit(bank)

        vm.onTypeSelected(EntryType.NOTE)

        assertEquals(VaultContent.NoResults, vm.state.value.content)
    }

    @Test
    fun `a search on an empty vault stays the empty vault`() = runTest(dispatcher) {
        val vm = viewModel()
        entries.emit()

        vm.onSearchChange("zzz")

        assertEquals(VaultContent.EmptyVault, vm.state.value.content)
    }

    @Test
    fun `no results turns into entries when the list gains a match`() = runTest(dispatcher) {
        val vm = viewModel()
        entries.emit(home)
        vm.onSearchChange("ban")
        assertEquals(VaultContent.NoResults, vm.state.value.content)

        entries.emit(home, bank)

        assertEquals(VaultContent.Entries(listOf(bank)), vm.state.value.content)
    }

    @Test
    fun `a failure while checking for no results is a read failure`() = runTest(dispatcher) {
        val vm = viewModel()
        entries.emit(home)
        vm.onSearchChange("zzz")

        entries.fail()

        assertEquals(VaultContent.ReadFailed, vm.state.value.content)
    }

    @Test
    fun `the type filter and the search combine`() = runTest(dispatcher) {
        val vm = viewModel()
        entries.emit(bank, visa, home)

        vm.onSearchChange("banco")
        vm.onTypeSelected(EntryType.LOGIN)

        assertEquals(EntryQuery("banco", EntryType.LOGIN), entries.queries.last())
        assertEquals(VaultContent.Entries(listOf(bank)), vm.state.value.content)
    }

    @Test
    fun `selecting a type replaces the previous one and Todos clears it`() = runTest(dispatcher) {
        val vm = viewModel()
        entries.emit(bank, visa)

        vm.onTypeSelected(EntryType.LOGIN)
        vm.onTypeSelected(EntryType.CARD)
        assertEquals(EntryType.CARD, vm.state.value.typeFilter)
        assertEquals(VaultContent.Entries(listOf(visa)), vm.state.value.content)

        vm.onTypeSelected(null)
        assertNull(vm.state.value.typeFilter)
        assertEquals(VaultContent.Entries(listOf(bank, visa)), vm.state.value.content)
    }

    @Test
    fun `clearing the filters resets the search and the type`() = runTest(dispatcher) {
        val vm = viewModel()
        entries.emit(bank)
        vm.onSearchChange("zzz")
        vm.onTypeSelected(EntryType.CARD)

        vm.onClearFilters()

        assertEquals("", vm.state.value.searchText)
        assertNull(vm.state.value.typeFilter)
        assertEquals(EntryQuery(), entries.queries.last())
        assertEquals(VaultContent.Entries(listOf(bank)), vm.state.value.content)
    }

    @Test
    fun `the search text and the type are kept in the saved state`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val vm = viewModel(handle)

        vm.onSearchChange("ban")
        vm.onTypeSelected(EntryType.CARD)

        assertEquals("ban", handle.get<String>("vault.search"))
        assertEquals("CARD", handle.get<String>("vault.type"))
    }

    @Test
    fun `a restored saved state shows the same search and filter`() = runTest(dispatcher) {
        val handle = SavedStateHandle(mapOf("vault.search" to "banco", "vault.type" to "CARD"))
        entries.emit(bank, visa)

        val vm = viewModel(handle)

        assertEquals("banco", vm.state.value.searchText)
        assertEquals(EntryType.CARD, vm.state.value.typeFilter)
        assertEquals(EntryQuery("banco", EntryType.CARD), entries.queries.first())
        assertEquals(VaultContent.Entries(listOf(visa)), vm.state.value.content)
    }

    @Test
    fun `an unknown saved type falls back to Todos`() = runTest(dispatcher) {
        val vm = viewModel(SavedStateHandle(mapOf("vault.type" to "NOT_A_TYPE")))

        assertNull(vm.state.value.typeFilter)
    }

    @Test
    fun `a new screen after a lock starts with an empty search`() = runTest(dispatcher) {
        viewModel().onSearchChange("secret-ish")

        val afterUnlock = viewModel()

        assertEquals("", afterUnlock.state.value.searchText)
    }

    @Test
    fun `typing in the search box counts as user activity`() = runTest(dispatcher) {
        val vm = viewModel()

        vm.onSearchChange("a")
        vm.onSearchChange("ab")

        assertEquals(2, session.interactions)
    }

    @Test
    fun `the lock button locks the session manually`() = runTest(dispatcher) {
        viewModel().onLock()

        assertEquals(listOf(LockReason.MANUAL), session.locks)
    }

    @Test
    fun `a posted message reaches the state and is consumed once`() = runTest(dispatcher) {
        val vm = viewModel()
        assertNull(vm.state.value.message)

        messages.post(UserMessage.ENTRY_DELETED)
        assertEquals(UserMessage.ENTRY_DELETED, vm.state.value.message)

        vm.onMessageShown()
        assertNull(vm.state.value.message)
        assertNull(viewModel().state.value.message)
    }

    @Test
    fun `a message posted before the screen exists is shown when it appears`() = runTest(dispatcher) {
        messages.post(UserMessage.ENTRY_DELETED)

        val vm = viewModel()

        assertEquals(UserMessage.ENTRY_DELETED, vm.state.value.message)
    }

    @Test
    fun `consuming without a pending message changes nothing`() = runTest(dispatcher) {
        val vm = viewModel()

        vm.onMessageShown()

        assertNull(vm.state.value.message)
        assertInstanceOf(VaultContent.Loading::class.java, vm.state.value.content)
    }
}
