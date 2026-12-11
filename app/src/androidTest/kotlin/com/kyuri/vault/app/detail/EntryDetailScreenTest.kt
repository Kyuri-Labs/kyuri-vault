package com.kyuri.vault.app.detail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.app.R
import com.kyuri.vault.app.messages.UserMessage
import com.kyuri.vault.app.messages.UserMessages
import com.kyuri.vault.app.ui.KyuriTheme
import com.kyuri.vault.app.ui.TestTags
import com.kyuri.vault.app.ui.assertClickablesAreAccessible
import com.kyuri.vault.app.vault.FakeEntryRepository
import com.kyuri.vault.app.vault.VaultActions
import com.kyuri.vault.app.vault.VaultScreen
import com.kyuri.vault.app.vault.VaultViewModel
import com.kyuri.vault.app.vault.formatModifiedDate
import com.kyuri.vault.entries.EntryId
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
 * The Detail screen with a real [EntryDetailViewModel] over a fake repository, so loading and deleting are driven the
 * way a user does. Every scenario runs the accessibility helper (labels and 48 dp targets).
 */
class EntryDetailScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val entries = FakeDetailEntries()
    private val messages = UserMessages()
    private val vaultState = MutableStateFlow<VaultState>(VaultState.Unlocked)
    private val backs = mutableListOf<Unit>()
    private val session = object : VaultSession {
        override suspend fun unlockWithPin(pin: PinInput): UnlockResult = error("not used")

        override fun lock(reason: LockReason) = Unit

        override fun onUserInteraction() = Unit

        override val lockoutCountdown: StateFlow<Duration?> = MutableStateFlow(null)
    }

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun setScreen(id: String = "a") {
        composeRule.setContent {
            val vm = remember { EntryDetailViewModel(id, session, entries, messages, vaultState) }
            val state by vm.state.collectAsState()
            KyuriTheme {
                EntryDetailScreen(
                    state = state,
                    actions = EntryDetailActions(
                        onBack = { backs += Unit },
                        onDelete = vm::onDelete,
                        onRetry = vm::onRetry,
                    ),
                )
            }
        }
    }

    private fun field(name: String) = composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_FIELD_PREFIX + name)

    private fun fields() = composeRule.onAllNodes(
        SemanticsMatcher("has a detail field tag") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(TestTags.ENTRY_DETAIL_FIELD_PREFIX) == true
        },
        useUnmergedTree = true,
    )

    private fun hiddenLabel() = string(R.string.entry_detail_hidden)

    private fun assertMasked(name: String) {
        // The value node is announced as "oculto" (hidden) and never as the dots; the box still reads its label.
        composeRule.onNode(
            hasTestTag(TestTags.ENTRY_DETAIL_FIELD_PREFIX + name).and(hasContentDescription(hiddenLabel())),
        ).assertIsDisplayed()
        composeRule.onNode(
            hasTestTag(TestTags.ENTRY_DETAIL_FIELD_PREFIX + name).and(hasText(string(R.string.entry_detail_mask))),
        ).assertDoesNotExist()
    }

    // --- Detail screen -------------------------------------------------------------------------------------------

    @Test
    fun loginDetailShowsNameAndUsernameAndMasksThePassword() {
        setScreen()

        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_NAME).assertTextContains("Banco")
        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_TYPE).assertTextContains(string(R.string.entry_type_login))
        field("username").assertTextContains("ana")
        field("password").assertTextContains(string(R.string.entry_form_label_password), substring = true)
        assertMasked("password")
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun aLoginWithoutUsernameShowsOnlyThePassword() {
        entries.detailResult = VaultResult.Success(loginDetail(username = null))
        setScreen()

        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_FIELD_PREFIX + "username").assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_FIELD_PREFIX + "password").assertIsDisplayed()
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun cardDetailShowsLastFourDigitsAndMasksTheCvv() {
        entries.detailResult = VaultResult.Success(cardDetail())
        setScreen()

        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_TYPE).assertTextContains(string(R.string.entry_type_card))
        field("holder").assertTextContains("Ana Pérez")
        field("card_number").assertTextContains(string(R.string.vault_subtitle_card, "1234"), substring = true)
        field("expiry").assertTextContains("04/31", substring = true)
        assertMasked("cvv")
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun wifiDetailShowsTheSecurityAndMasksThePassword() {
        entries.detailResult = VaultResult.Success(wifiDetail(security = WifiSecurity.WPA3))
        setScreen()

        field("security").assertTextContains("WPA3", substring = true)
        assertMasked("wifi_password")
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun anOpenNetworkHasNoPasswordField() {
        entries.detailResult = VaultResult.Success(wifiDetail(security = WifiSecurity.OPEN, withPassword = false))
        setScreen()

        field("security").assertTextContains(string(R.string.vault_subtitle_wifi_open), substring = true)
        field("wifi_password").assertDoesNotExist()
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun noteDetailShowsTheTitleAndDatesAndAMaskedContentRow() {
        entries.detailResult = VaultResult.Success(noteDetail())
        setScreen()

        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_NAME).assertTextContains("Diario")
        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_TYPE).assertTextContains(string(R.string.entry_type_note))
        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_MODIFIED).assertIsDisplayed()
        // The only row is "Contenido": a fixed mask announced as "oculto". The repository has no call that returns
        // the content, so nothing can have been requested; the screen shows no text but the mask.
        fields().assertCountEquals(1)
        field(FIELD_NOTE_CONTENT).assertTextContains(string(R.string.entry_form_label_note_content), substring = true)
        assertMasked(FIELD_NOTE_CONTENT)
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun theModificationDateUsesTheDeviceDateFormat() {
        setScreen()

        val locale = context.resources.configuration.locales[0]
        val date = formatModifiedDate(Instant.fromEpochMilliseconds(1_796_299_200_000L), locale)
        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_MODIFIED)
            .assertTextContains(string(R.string.entry_detail_footer, date))
    }

    @Test
    fun theOnlyActionsAreBackAndDelete() {
        // No reveal, copy or edit control (change 4b): every clickable node is the back arrow or "Eliminar".
        entries.detailResult = VaultResult.Success(cardDetail())
        setScreen()

        composeRule.onAllNodes(hasClickAction()).assertCountEquals(2)
        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_BACK).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_DELETE).assertIsDisplayed()
    }

    @Test
    fun backGoesBack() {
        setScreen()

        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_BACK).performClick()

        assertEquals(1, backs.size)
    }

    @Test
    fun anEntryDeletedElsewhereGoesBackWithoutAnErrorOrANotice() {
        entries.detailResult = VaultResult.Failure(VaultError.NotFound)
        setScreen()

        composeRule.waitForIdle()
        assertEquals(1, backs.size)
        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_LOAD_FAILED).assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_DELETE_ERROR).assertDoesNotExist()
        assertTrue(messages.pending.value == null)
    }

    @Test
    fun aFailedReadOffersARetry() {
        entries.detailResult = VaultResult.Failure(VaultError.Storage(StorageProblem.DATABASE))
        setScreen()

        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_LOAD_FAILED).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.entry_detail_load_failed_title)).assertIsDisplayed()
        composeRule.assertClickablesAreAccessible()
        assertEquals(0, backs.size)

        entries.detailResult = VaultResult.Success(loginDetail())
        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_RETRY).performClick()

        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_NAME).assertTextContains("Banco")
    }

    // --- Entry deletion --------------------------------------------------------------------------------------------

    @Test
    fun deleteAsksForConfirmationNamingTheEntry() {
        setScreen()

        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_DELETE).performClick()

        composeRule.onNodeWithText(string(R.string.entry_detail_delete_title, "Banco")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.entry_detail_delete_body)).assertIsDisplayed()
        assertTrue(entries.deleteCalls.isEmpty())
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun cancellingTheDialogKeepsTheEntry() {
        setScreen()
        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_DELETE).performClick()

        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_DELETE_CANCEL).performClick()

        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_DELETE_CONFIRM).assertDoesNotExist()
        assertTrue(entries.deleteCalls.isEmpty())
        assertEquals(0, backs.size)
        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_NAME).assertIsDisplayed()
    }

    @Test
    fun confirmingDeletesTheEntryGoesBackAndLeavesTheNotice() {
        setScreen("a")
        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_DELETE).performClick()

        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_DELETE_CONFIRM).performClick()

        composeRule.waitForIdle()
        assertEquals(listOf(EntryId("a")), entries.deleteCalls)
        assertEquals(1, backs.size)
        assertEquals(UserMessage.ENTRY_DELETED, messages.pending.value)
    }

    @Test
    fun aFailedDeletionShowsAMessageAndKeepsTheEntry() {
        entries.deleteResult = VaultResult.Failure(VaultError.Storage(StorageProblem.DATABASE))
        setScreen()
        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_DELETE).performClick()

        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_DELETE_CONFIRM).performClick()

        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_DELETE_ERROR).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.entry_detail_delete_error_failed)).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_DELETE).assertIsEnabled()
        assertEquals(0, backs.size)
        assertTrue(messages.pending.value == null)
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun theDeleteButtonIsDisabledWhileDeleting() {
        composeRule.setContent {
            KyuriTheme {
                EntryDetailScreen(
                    state = EntryDetailUiState(content = DetailContent.Loaded(loginDetail()), deleting = true),
                    actions = EntryDetailActions(onBack = { backs += Unit }),
                )
            }
        }

        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_DELETE).assertIsNotEnabled()
        composeRule.onNodeWithText(string(R.string.entry_detail_deleting)).assertIsDisplayed()
        // Back is ignored while the delete runs.
        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_BACK).performClick()
        assertEquals(0, backs.size)
    }

    @Test
    fun theVaultScreenShowsTheNoticeAfterADeletion() {
        // The two screens share one UserMessages, as the Hilt singleton does in the app.
        val list = FakeEntryRepository()
        var onDetail by mutableStateOf(true)
        composeRule.setContent {
            val vaultModel = remember { VaultViewModel(session, list, messages, SavedStateHandle()) }
            KyuriTheme {
                if (onDetail) {
                    val vm = remember { EntryDetailViewModel("a", session, entries, messages, vaultState) }
                    val state by vm.state.collectAsState()
                    EntryDetailScreen(
                        state = state,
                        actions = EntryDetailActions(onBack = { onDetail = false }, onDelete = vm::onDelete),
                    )
                } else {
                    val state by vaultModel.state.collectAsState()
                    VaultScreen(state, VaultActions(onMessageShown = vaultModel::onMessageShown))
                }
            }
        }

        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_DELETE).performClick()
        composeRule.onNodeWithTag(TestTags.ENTRY_DETAIL_DELETE_CONFIRM).performClick()

        composeRule.onNodeWithText(string(R.string.vault_message_entry_deleted)).assertIsDisplayed()
        composeRule.waitForIdle()
        assertTrue(messages.pending.value == null)
    }
}
