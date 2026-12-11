package com.kyuri.vault.app.vault

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.app.R
import com.kyuri.vault.app.messages.UserMessage
import com.kyuri.vault.app.messages.UserMessages
import com.kyuri.vault.app.ui.KyuriTheme
import com.kyuri.vault.app.ui.TestTags
import com.kyuri.vault.app.ui.assertClickablesAreAccessible
import com.kyuri.vault.entries.EntryId
import com.kyuri.vault.entries.EntrySubtitle
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.entries.WifiSecurity
import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.session.LockReason
import com.kyuri.vault.session.UnlockResult
import com.kyuri.vault.session.VaultSession
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The Vault screen with a real [VaultViewModel] over a fake repository, so typing, the chips and the states are
 * driven the way a user does. The stateless-only cases (item lines, snackbar) hand a [VaultUiState] straight in.
 */
class VaultScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val entries = FakeEntryRepository()
    private val messages = UserMessages()
    private val session = object : VaultSession {
        override suspend fun unlockWithPin(pin: PinInput): UnlockResult = error("not used")

        override fun lock(reason: LockReason) {
            locks += reason
        }

        override fun onUserInteraction() = Unit

        override val lockoutCountdown: StateFlow<Duration?> = MutableStateFlow(null)
    }
    private val locks = mutableListOf<LockReason>()
    private val created = mutableListOf<Unit>()
    private val opened = mutableListOf<EntryId>()

    private val bank = summary("1", EntryType.LOGIN, "Banco", EntrySubtitle.Username("ana"))
    private val visa = summary("2", EntryType.CARD, "Visa Banco", EntrySubtitle.CardLast4("4417"))
    private val home = summary("3", EntryType.WIFI, "Casa", EntrySubtitle.Network(WifiSecurity.WPA3))
    private val diary = summary("4", EntryType.NOTE, "Diario")

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private lateinit var focusManager: FocusManager

    private fun setScreen(handle: SavedStateHandle = SavedStateHandle()) {
        composeRule.setContent {
            focusManager = LocalFocusManager.current
            val vm = remember { VaultViewModel(session, entries, messages, handle) }
            val state by vm.state.collectAsState()
            KyuriTheme {
                VaultScreen(
                    state = state,
                    actions = VaultActions(
                        onSearchChange = vm::onSearchChange,
                        onTypeSelected = vm::onTypeSelected,
                        onClearFilters = vm::onClearFilters,
                        onCreate = { created += Unit },
                        onOpen = { opened += it },
                        onLock = vm::onLock,
                        onMessageShown = vm::onMessageShown,
                    ),
                )
            }
        }
    }

    private fun chip(@StringRes label: Int) =
        composeRule.onNode(hasText(string(label)) and isSelectable())

    private fun items() = composeRule.onAllNodesWithTag(TestTags.VAULT_ITEM)

    // --- Vault screen -----------------------------------------------------------------------------------------

    @Test
    fun tappingAnEntryOpensItsDetail() {
        entries.emit(bank, home)
        setScreen()

        composeRule.onNodeWithText("Casa").performClick()

        assertEquals(listOf(EntryId("3")), opened)
    }

    @Test
    fun filterAndSearchCombine() {
        entries.emit(bank, visa, home)
        setScreen()

        chip(R.string.entry_type_login).performClick()
        composeRule.onNodeWithTag(TestTags.VAULT_SEARCH).performTextInput("banco")

        composeRule.waitForIdle()
        items().assertCountEquals(1)
        composeRule.onNodeWithText("Banco").assertIsDisplayed()
        composeRule.onNodeWithText("Visa Banco").assertDoesNotExist()
    }

    @Test
    fun noResultsIsNotTheEmptyVault() {
        entries.emit(bank)
        setScreen()

        composeRule.onNodeWithTag(TestTags.VAULT_SEARCH).performTextInput("zzz")

        composeRule.onNodeWithText(string(R.string.vault_no_results_for, "zzz")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.vault_empty_title)).assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.VAULT_EMPTY_CREATE).assertDoesNotExist()
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun filterOptionsAreOfferedWithTodosSelected() {
        entries.emit(bank)
        setScreen()

        composeRule.onNodeWithTag(TestTags.VAULT_FILTERS).assertIsDisplayed()
        chip(R.string.vault_filter_all).assertIsSelected()
        listOf(R.string.entry_type_login, R.string.entry_type_card, R.string.entry_type_wifi, R.string.entry_type_note)
            .forEach { chip(it).assertIsDisplayed().assertIsNotSelected() }
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun onlyOneChipIsSelectedAndOnlyThatTypeIsListed() {
        entries.emit(bank, visa, home)
        setScreen()

        chip(R.string.entry_type_login).performClick()
        chip(R.string.entry_type_card).performClick()

        chip(R.string.entry_type_card).assertIsSelected()
        chip(R.string.entry_type_login).assertIsNotSelected()
        chip(R.string.vault_filter_all).assertIsNotSelected()
        composeRule.waitForIdle()
        items().assertCountEquals(1)
        composeRule.onNodeWithText("Visa Banco").assertIsDisplayed()
    }

    @Test
    fun theFilterRowIsHiddenOnAnEmptyVault() {
        entries.emit()
        setScreen()

        composeRule.onNodeWithTag(TestTags.VAULT_FILTERS).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.vault_empty_title)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.vault_empty_body)).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.VAULT_EMPTY_CREATE).assertIsDisplayed().performClick()
        assertEquals(1, created.size)
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun noResultsWithAFilterOffersClearFilters() {
        entries.emit(bank, visa)
        setScreen()
        chip(R.string.entry_type_note).performClick()

        composeRule.onNodeWithText(string(R.string.vault_no_results)).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.VAULT_NO_RESULTS).assertIsDisplayed()
        composeRule.assertClickablesAreAccessible()

        composeRule.onNodeWithTag(TestTags.VAULT_SEARCH).performTextInput("ban")
        composeRule.onNodeWithText(string(R.string.vault_no_results_for, "ban")).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.VAULT_CLEAR_FILTERS).performClick()

        chip(R.string.vault_filter_all).assertIsSelected()
        composeRule.onNodeWithText(string(R.string.vault_search_hint)).assertIsDisplayed()
        // The search keeps the keyboard open; on a small screen it leaves room for one row of the lazy list.
        composeRule.runOnUiThread { focusManager.clearFocus() }
        composeRule.waitForIdle()
        items().assertCountEquals(2)
    }

    @Test
    fun filterChipsAreSelectableWithA48dpTarget() {
        entries.emit(bank)
        setScreen()

        listOf(
            R.string.vault_filter_all,
            R.string.entry_type_login,
            R.string.entry_type_card,
            R.string.entry_type_wifi,
            R.string.entry_type_note,
        ).forEach { label ->
            chip(label).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
        // The selected state is part of the semantics TalkBack reads, and the lock button is not mistaken for one.
        chip(R.string.vault_filter_all).assertIsSelected()
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun anUnreadableVaultShowsTheFailureAndNoCreateButton() {
        entries.fail()
        setScreen()

        composeRule.onNodeWithText(string(R.string.vault_read_failed_title)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.vault_empty_title)).assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.VAULT_EMPTY_CREATE).assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.VAULT_CREATE).assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.VAULT_FILTERS).assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.VAULT_LOCK).assertIsDisplayed()
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun theSearchTextIsRestoredFromTheSavedState() {
        entries.emit(bank, home)
        setScreen(SavedStateHandle(mapOf("vault.search" to "ban", "vault.type" to "LOGIN")))

        composeRule.onNodeWithText("ban").assertIsDisplayed()
        chip(R.string.entry_type_login).assertIsSelected()
        composeRule.waitForIdle()
        items().assertCountEquals(1)
    }

    // --- Vault list -------------------------------------------------------------------------------------------

    @Test
    fun theCreateAndLockButtonsWork() {
        entries.emit(bank)
        setScreen()

        composeRule.onNodeWithTag(TestTags.VAULT_CREATE).assertIsDisplayed().performClick()
        composeRule.onNodeWithTag(TestTags.VAULT_LOCK).assertIsDisplayed().performClick()

        assertEquals(1, created.size)
        assertEquals(listOf(LockReason.MANUAL), locks)
    }

    @Test
    fun theLockButtonIsThereInEveryState() {
        entries.emit()
        setScreen()

        composeRule.onNodeWithTag(TestTags.VAULT_LOCK).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.VAULT_CREATE).assertDoesNotExist()
    }

    private fun showItems(vararg summaries: com.kyuri.vault.entries.EntrySummary) {
        composeRule.setContent {
            KyuriTheme {
                VaultScreen(
                    state = VaultUiState(content = VaultContent.Entries(summaries.toList())),
                    actions = VaultActions(),
                )
            }
        }
    }

    private fun expectedDate(millis: Long = DEFAULT_UPDATED_AT) = formatModifiedDate(
        Instant.fromEpochMilliseconds(millis),
        context.resources.configuration.locales[0],
    )

    @Test
    fun everyTypeShowsItsSubtitleAndItsLabel() {
        showItems(
            bank,
            visa,
            home,
            summary("5", EntryType.WIFI, "Cafe", EntrySubtitle.Network(WifiSecurity.OPEN)),
            summary("6", EntryType.WIFI, "Viejo", EntrySubtitle.Network(WifiSecurity.WEP)),
            summary("7", EntryType.WIFI, "Oficina", EntrySubtitle.Network(WifiSecurity.WPA2)),
        )

        // Checked first: the lazy list drops the first row once it scrolls towards the last ones.
        val loginLabel = hasText(string(R.string.entry_type_login)) and hasAnyAncestor(hasTestTag(TestTags.VAULT_ITEM))
        composeRule.onAllNodes(loginLabel, useUnmergedTree = true).assertCountEquals(1)
        composeRule.assertClickablesAreAccessible()
        listOf("ana", string(R.string.vault_subtitle_card, "4417"), "WPA3", "WPA2", "WEP")
            .plus(string(R.string.vault_subtitle_wifi_open))
            .forEach { text ->
                // Seven rows do not fit on a small screen: bring each one into view before checking it.
                composeRule.onNodeWithTag(TestTags.VAULT_LIST).performScrollToNode(hasText(text))
                composeRule.onNodeWithText(text).assertIsDisplayed()
            }
    }

    @Test
    fun aLoginWithoutAUsernameAndANoteShowTheModifiedDate() {
        showItems(
            summary("8", EntryType.LOGIN, "Sin usuario"),
            diary,
        )

        val modified = string(R.string.vault_subtitle_modified, expectedDate())
        composeRule.onAllNodes(hasText(modified, substring = false), useUnmergedTree = true)
            .assertCountEquals(2)
    }

    @Test
    fun theModifiedDateUsesTheDeviceLocaleFormat() {
        showItems(diary)

        val locale = context.resources.configuration.locales[0]
        val expected = java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)
            .withLocale(locale)
            .format(java.time.Instant.ofEpochMilli(DEFAULT_UPDATED_AT).atZone(java.time.ZoneId.systemDefault()))
        composeRule.onNodeWithText(string(R.string.vault_subtitle_modified, expected), useUnmergedTree = true)
            .assertExists()
    }

    // --- Messages ---------------------------------------------------------------------------------------------

    @Test
    fun aPendingMessageIsShownOnceAndConsumed() {
        var shown = 0
        composeRule.setContent {
            KyuriTheme {
                VaultScreen(
                    state = VaultUiState(content = VaultContent.EmptyVault, message = UserMessage.ENTRY_DELETED),
                    actions = VaultActions(onMessageShown = { shown++ }),
                )
            }
        }

        composeRule.onNodeWithText(string(R.string.vault_message_entry_deleted)).assertIsDisplayed()
        composeRule.waitForIdle()
        assertEquals(1, shown)
    }

    @Test
    fun aMessagePostedThroughTheHolderIsConsumedByTheScreen() {
        entries.emit(bank)
        setScreen()

        messages.post(UserMessage.ENTRY_DELETED)

        composeRule.onNodeWithText(string(R.string.vault_message_entry_deleted)).assertIsDisplayed()
        composeRule.waitForIdle()
        assertTrue(messages.pending.value == null)
    }
}
