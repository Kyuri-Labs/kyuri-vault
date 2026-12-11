package com.kyuri.vault.app.register

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.annotation.StringRes
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.app.R
import com.kyuri.vault.app.messages.UserMessages
import com.kyuri.vault.app.navigation.EntryCreate
import com.kyuri.vault.app.navigation.RootViewModel
import com.kyuri.vault.app.navigation.Unlock
import com.kyuri.vault.app.navigation.Vault
import com.kyuri.vault.app.navigation.AppKey
import com.kyuri.vault.app.ui.KyuriTheme
import com.kyuri.vault.app.ui.TestTags
import com.kyuri.vault.app.ui.assertClickablesAreAccessible
import com.kyuri.vault.entries.DraftField
import com.kyuri.vault.entries.EntryDraft
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.entries.FieldWarning
import com.kyuri.vault.entries.ValidationReport
import com.kyuri.vault.entries.ValidationWarning
import com.kyuri.vault.entries.WifiSecurity
import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.session.LockReason
import com.kyuri.vault.session.UnlockResult
import com.kyuri.vault.session.VaultSession
import java.text.NumberFormat
import java.util.Locale
import kotlin.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The Register screen with a real [EntryFormViewModel] over a fake repository, so typing, the tiles and the validation
 * are driven the way a user does. The lock scenarios run inside a small `NavDisplay` host that uses the real
 * [RootViewModel] and the same decorators as the app.
 */
class EntryFormScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val entries = FakeFormEntries()
    private val vaultState = MutableStateFlow<VaultState>(VaultState.Unlocked)
    private val session = object : VaultSession {
        override suspend fun unlockWithPin(pin: PinInput): UnlockResult = error("not used")

        override fun lock(reason: LockReason) = Unit

        override fun onUserInteraction() {
            interactions++
        }

        override val lockoutCountdown: StateFlow<Duration?> = MutableStateFlow(null)
    }
    private var interactions = 0
    private var backs = 0
    private lateinit var vm: EntryFormViewModel
    private lateinit var backDispatcher: OnBackPressedDispatcher

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private lateinit var composeView: View
    private lateinit var focusManager: FocusManager

    private fun setForm(revealLastTyped: Boolean = false) {
        composeRule.setContent {
            composeView = LocalView.current
            focusManager = LocalFocusManager.current
            val model = remember { EntryFormViewModel(session, entries, vaultState) }
            vm = model
            backDispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            val state by model.state.collectAsState()
            KyuriTheme {
                EntryFormScreen(
                    state,
                    model.secrets,
                    model.testActions { backs++ },
                    revealLastTyped = revealLastTyped,
                )
            }
        }
        // The app resizes its window for the keyboard (adjustResize plus the safeDrawing insets). The test host does
        // not, so the system would pan it and push the header off a small screen while a field is focused.
        composeRule.runOnUiThread {
            composeView.hostActivity().window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    private fun View.hostActivity(): Activity {
        var current: Context = context
        while (current !is Activity) current = (current as ContextWrapper).baseContext
        return current
    }

    private fun EntryFormViewModel.testActions(onBack: () -> Unit) = EntryFormActions(
        onBack = onBack,
        onDiscard = {
            onDiscard()
            onBack()
        },
        onTypeSelected = ::onTypeSelected,
        onNameChange = ::onNameChange,
        onUsernameChange = ::onUsernameChange,
        onHolderChange = ::onHolderChange,
        onExpiryChange = ::onExpiryChange,
        onSecurityChange = ::onSecurityChange,
        onSecretEdited = ::onSecretEdited,
        onSave = ::onSave,
    )

    /** The soft keyboard resizes the window while it animates, so a message may take a few frames to be on screen. */
    private fun awaitDisplayed(@StringRes text: Int) {
        composeRule.waitUntil(timeoutMillis = DISPLAY_TIMEOUT_MS) {
            runCatching { composeRule.onNodeWithText(string(text)).assertIsDisplayed() }.isSuccess
        }
    }

    private fun tag(tag: String) = composeRule.onNodeWithTag(tag)

    private fun type(tag: String, text: String) {
        composeRule.onNodeWithTag(tag).performScrollTo().performTextInput(text)
    }

    /** Checks a text of the scrolling form body; on a small screen it can sit below the fold. */
    private fun assertShownAfterScroll(@StringRes text: Int) {
        composeRule.onNodeWithText(string(text)).performScrollTo().assertIsDisplayed()
    }

    private fun tile(type: EntryType) = tag(TestTags.ENTRY_FORM_TYPE_PREFIX + type.name).performScrollTo()

    /**
     * Taps a type tile the way a user would after closing the keyboard. With a field focused on a small screen, the
     * keyboard leaves the tiles above the visible area and the focused field keeps itself in view, so a scroll to the
     * tile is undone and the tap misses.
     */
    private fun selectType(type: EntryType) {
        composeRule.runOnUiThread { focusManager.clearFocus() }
        tile(type).performClick()
    }

    private fun fillValidLogin() {
        type(TestTags.ENTRY_FORM_NAME, "Banco")
        type(TestTags.ENTRY_FORM_PASSWORD, "s3cret")
    }

    // --- Register screens ------------------------------------------------------------------------------------------

    @Test
    fun typeChangeKeepsTheNameAndClearsTheLoginSecret() {
        setForm()
        fillValidLogin()

        selectType(EntryType.CARD)

        tag(TestTags.ENTRY_FORM_NAME).assertTextContains("Banco")
        composeRule.onNodeWithText(string(R.string.entry_form_title_card)).assertIsDisplayed()
        tile(EntryType.CARD).assertIsSelected()
        tile(EntryType.LOGIN).assertIsNotSelected()
        composeRule.waitForIdle()
        assertFalse(vm.secrets.anyNotEmpty())
        // Back on Login the password is empty, not restored.
        selectType(EntryType.LOGIN)
        assertEquals(0, vm.secrets.loginPassword.text.length)
        tag(TestTags.ENTRY_FORM_SAVE).assertIsNotEnabled()
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun theFourTypesAreOfferedAndLoginIsSelected() {
        setForm()

        composeRule.onNodeWithText(string(R.string.entry_form_choose_type)).assertIsDisplayed()
        EntryType.entries.forEach { tile(it).assertIsDisplayed() }
        tile(EntryType.LOGIN).assertIsSelected()
        listOf(EntryType.CARD, EntryType.WIFI, EntryType.NOTE).forEach { tile(it).assertIsNotSelected() }
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun aCardNumberThatFailsTheCheckShowsItsErrorAndDisablesSave() {
        setForm()
        selectType(EntryType.CARD)
        type(TestTags.ENTRY_FORM_NAME, "Visa")
        type(TestTags.ENTRY_FORM_HOLDER, "ANA PEREZ")
        type(TestTags.ENTRY_FORM_CARD_NUMBER, "4111111111111112")
        type(TestTags.ENTRY_FORM_EXPIRY, "07/29")
        type(TestTags.ENTRY_FORM_CVV, "123")

        composeRule.onNodeWithText(string(R.string.entry_form_error_card_number_invalid)).assertIsDisplayed()
        tag(TestTags.ENTRY_FORM_SAVE).assertIsNotEnabled()
        composeRule.assertClickablesAreAccessible()

        // Fixing the number enables Save.
        composeRule.runOnIdle { vm.secrets.cardNumber.edit { replace(0, length, FakeFormEntries.VALID_CARD) } }
        composeRule.waitForIdle()
        tag(TestTags.ENTRY_FORM_SAVE).assertIsEnabled()
        composeRule.onNodeWithText(string(R.string.entry_form_error_card_number_invalid)).assertDoesNotExist()
    }

    @Test
    fun aFreshFormShowsNoErrorAndSaveIsDisabled() {
        setForm()

        tag(TestTags.ENTRY_FORM_SAVE).assertIsNotEnabled()
        composeRule.onNodeWithText(string(R.string.entry_form_error_name_required)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.entry_form_error_password_required)).assertDoesNotExist()
    }

    @Test
    fun emptyingATouchedFieldShowsItsRequiredError() {
        setForm()
        type(TestTags.ENTRY_FORM_NAME, "Banco")
        type(TestTags.ENTRY_FORM_PASSWORD, "x")
        composeRule.onNodeWithText(string(R.string.entry_form_error_password_required)).assertDoesNotExist()

        composeRule.runOnIdle { vm.secrets.loginPassword.edit { replace(0, length, "") } }
        composeRule.waitForIdle()

        tag(TestTags.ENTRY_FORM_SAVE).assertIsNotEnabled()
        composeRule.onNodeWithText(string(R.string.entry_form_error_password_required)).assertIsDisplayed()
    }

    @Test
    fun leavingWithTypedValuesAsksAndKeepingTheFormLeavesItAsItWas() {
        setForm()
        type(TestTags.ENTRY_FORM_NAME, "Banco")
        type(TestTags.ENTRY_FORM_PASSWORD, "s3cret")

        tag(TestTags.ENTRY_FORM_BACK).performClick()

        composeRule.onNodeWithText(string(R.string.entry_form_discard_title)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.entry_form_discard_body)).assertIsDisplayed()
        composeRule.assertClickablesAreAccessible()
        assertEquals(0, backs)

        tag(TestTags.ENTRY_FORM_DISCARD_DISMISS).performClick()

        composeRule.onNodeWithText(string(R.string.entry_form_discard_title)).assertDoesNotExist()
        tag(TestTags.ENTRY_FORM_NAME).assertTextContains("Banco")
        assertEquals(6, vm.secrets.loginPassword.text.length)
        assertEquals(0, backs)
        tag(TestTags.ENTRY_FORM_SAVE).assertIsEnabled()
    }

    @Test
    fun confirmingTheDialogDiscardsTheFormAndGoesBack() {
        setForm()
        type(TestTags.ENTRY_FORM_NAME, "Banco")
        type(TestTags.ENTRY_FORM_PASSWORD, "s3cret")
        tag(TestTags.ENTRY_FORM_BACK).performClick()

        tag(TestTags.ENTRY_FORM_DISCARD_CONFIRM).performClick()

        assertEquals(1, backs)
        composeRule.runOnIdle { assertFalse(vm.secrets.anyNotEmpty()) }
    }

    @Test
    fun theSystemBackAsksTooWhenTheFormHoldsSomething() {
        setForm()
        type(TestTags.ENTRY_FORM_NAME, "Banco")
        // Lets the screen enable its back handler for the typed name before the back arrives.
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertTrue(backDispatcher.hasEnabledCallbacks()) }

        // What the system back gesture ends up calling on the activity.
        composeRule.runOnUiThread { backDispatcher.onBackPressed() }

        composeRule.onNodeWithText(string(R.string.entry_form_discard_title)).assertIsDisplayed()
        assertEquals(0, backs)
    }

    @Test
    fun theSystemBackIsNotInterceptedWhileTheFormIsEmpty() {
        setForm()
        composeRule.waitForIdle()

        composeRule.runOnIdle { assertFalse(backDispatcher.hasEnabledCallbacks()) }
    }

    @Test
    fun anEmptyFormGoesBackWithoutAsking() {
        setForm()

        tag(TestTags.ENTRY_FORM_BACK).performClick()

        composeRule.onNodeWithText(string(R.string.entry_form_discard_title)).assertDoesNotExist()
        assertEquals(1, backs)
    }

    @Test
    fun anOpenNetworkHidesThePasswordField() {
        setForm()
        selectType(EntryType.WIFI)
        tag(TestTags.ENTRY_FORM_SECURITY_PREFIX + WifiSecurity.WPA2.name).performScrollTo().performClick()
        tag(TestTags.ENTRY_FORM_WIFI_PASSWORD).assertIsDisplayed()
        type(TestTags.ENTRY_FORM_WIFI_PASSWORD, "12345678")

        tag(TestTags.ENTRY_FORM_SECURITY_PREFIX + WifiSecurity.OPEN.name).performScrollTo().performClick()

        tag(TestTags.ENTRY_FORM_WIFI_PASSWORD).assertDoesNotExist()
        tag(TestTags.ENTRY_FORM_SECURITY_PREFIX + WifiSecurity.OPEN.name).assertIsSelected()
        composeRule.runOnIdle { assertEquals(0, vm.secrets.wifiPassword.text.length) }
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun aWifiWithoutSecurityAsksToChooseOneAndWepWarnsWithoutBlocking() {
        setForm()
        selectType(EntryType.WIFI)
        type(TestTags.ENTRY_FORM_NAME, "Casa")

        assertShownAfterScroll(R.string.entry_form_error_security_required)
        tag(TestTags.ENTRY_FORM_SAVE).assertIsNotEnabled()

        tag(TestTags.ENTRY_FORM_SECURITY_PREFIX + WifiSecurity.WEP.name).performScrollTo().performClick()
        type(TestTags.ENTRY_FORM_WIFI_PASSWORD, "12345")

        assertShownAfterScroll(R.string.entry_form_warning_wep_obsolete)
        tag(TestTags.ENTRY_FORM_SAVE).assertIsEnabled()
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun anExpiredCardWarnsWithoutBlocking() {
        entries.validator = {
            ValidationReport(
                errors = emptyList(),
                warnings = listOf(FieldWarning(DraftField.CARD_EXPIRY, ValidationWarning.CardExpired)),
            )
        }
        setForm()
        selectType(EntryType.CARD)
        type(TestTags.ENTRY_FORM_NAME, "Visa")
        type(TestTags.ENTRY_FORM_HOLDER, "ANA")

        assertShownAfterScroll(R.string.entry_form_warning_card_expired)
        tag(TestTags.ENTRY_FORM_SAVE).assertIsEnabled()
    }

    @Test
    fun theNoteCounterShowsTheSizeAgainstTheLimit() {
        setForm()
        selectType(EntryType.NOTE)
        val format = NumberFormat.getIntegerInstance()
        tag(TestTags.ENTRY_FORM_NOTE_COUNTER)
            .assertTextContains(string(R.string.entry_form_note_counter, format.format(0), format.format(65536)))

        type(TestTags.ENTRY_FORM_NOTE_CONTENT, "hola")

        tag(TestTags.ENTRY_FORM_NOTE_COUNTER)
            .assertTextContains(string(R.string.entry_form_note_counter, format.format(4), format.format(65536)))
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun theNoteTitleIsLabelledAsATitle() {
        setForm()
        selectType(EntryType.NOTE)

        composeRule.onNode(hasText(string(R.string.entry_form_label_note_title))).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.entry_form_title_note)).assertIsDisplayed()
    }

    @Test
    fun savingAValidEntryCreatesItAndGoesBack() {
        setForm()
        fillValidLogin()

        tag(TestTags.ENTRY_FORM_SAVE).performClick()

        composeRule.waitForIdle()
        assertEquals(1, entries.createCalls)
        assertEquals(1, backs)
        assertTrue((entries.drafts.last() as EntryDraft.Login).password.isClosed())
        composeRule.runOnIdle { assertFalse(vm.secrets.anyNotEmpty()) }
    }

    @Test
    fun aFullDiskIsShownAndTheFormKeepsWhatWasTyped() {
        entries.createResult = VaultResult.Failure(VaultError.Storage(StorageProblem.DISK_FULL))
        setForm()
        fillValidLogin()

        tag(TestTags.ENTRY_FORM_SAVE).performClick()

        awaitDisplayed(R.string.entry_form_save_error_disk_full)
        assertEquals(0, backs)
        tag(TestTags.ENTRY_FORM_NAME).assertTextContains("Banco")
        tag(TestTags.ENTRY_FORM_SAVE).assertIsEnabled()
        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun anotherStorageErrorAndALockAreShownWithTheirOwnMessages() {
        entries.createResult = VaultResult.Failure(VaultError.Storage(StorageProblem.DATABASE))
        setForm()
        fillValidLogin()
        tag(TestTags.ENTRY_FORM_SAVE).performClick()
        awaitDisplayed(R.string.entry_form_save_error_failed)

        entries.createResult = VaultResult.Failure(VaultError.Locked)
        tag(TestTags.ENTRY_FORM_SAVE).performClick()
        awaitDisplayed(R.string.entry_form_save_error_locked)
    }

    @Test
    fun anUnpairedSurrogateShowsTheInvalidCharactersMessageOnItsField() {
        setForm()
        type(TestTags.ENTRY_FORM_NAME, "Banco")
        type(TestTags.ENTRY_FORM_PASSWORD, "ab\uD83D")

        composeRule.onNodeWithText(string(R.string.entry_form_error_invalid_characters)).assertIsDisplayed()
        tag(TestTags.ENTRY_FORM_SAVE).assertIsNotEnabled()
    }

    @Test
    fun invalidCharactersMessageIsTheSpecifiedTextInBothLanguages() {
        assertEquals(
            "Contiene caracteres no válidos. Vuelve a escribirlo en lugar de pegarlo.",
            localized(Locale("es")).getString(R.string.entry_form_error_invalid_characters),
        )
        assertEquals(
            "Contains invalid characters. Type it again instead of pasting it.",
            localized(Locale.ENGLISH).getString(R.string.entry_form_error_invalid_characters),
        )
        assertEquals(
            "Número de tarjeta inválido",
            localized(Locale("es")).getString(R.string.entry_form_error_card_number_invalid),
        )
        assertEquals(
            "Invalid card number",
            localized(Locale.ENGLISH).getString(R.string.entry_form_error_card_number_invalid),
        )
    }

    @Test
    fun typingInAnyFieldCountsAsUserActivity() {
        setForm()
        val before = interactions

        type(TestTags.ENTRY_FORM_NAME, "B")
        val afterName = interactions
        type(TestTags.ENTRY_FORM_PASSWORD, "x")

        assertTrue(afterName > before)
        assertTrue(interactions > afterName)
    }

    // --- Typing obfuscation and keyboard learning ------------------------------------------------------------------

    // The mask itself is not asserted here: a secure field applies it as a codepoint transformation on the visual text
    // only, so the semantics never expose it. The mode choice is unit tested (secretObfuscationMode); these tests check
    // that the field is a password node.

    @Test
    fun aSecretFieldIsAPasswordNodeByDefault() {
        setForm()

        tag(TestTags.ENTRY_FORM_PASSWORD).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
    }

    @Test
    fun aSecretFieldIsAPasswordNodeWithShowPasswordsOn() {
        setForm(revealLastTyped = true)

        tag(TestTags.ENTRY_FORM_PASSWORD).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
    }

    /** The `EditorInfo.imeOptions` the keyboard gets for the focused field, once its input session is started. */
    private fun imeOptionsOf(tag: String): Int {
        tag(tag).performScrollTo().performClick()
        var options = 0
        composeRule.waitUntil(timeoutMillis = DISPLAY_TIMEOUT_MS) {
            val info = EditorInfo()
            var connection: InputConnection? = null
            composeRule.runOnUiThread { connection = composeView.onCreateInputConnection(info) }
            options = info.imeOptions
            connection != null
        }
        return options
    }

    @Test
    fun secretFieldsAskTheKeyboardNotToLearn() {
        setForm()
        assertTrue(imeOptionsOf(TestTags.ENTRY_FORM_PASSWORD) and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)

        selectType(EntryType.CARD)
        assertTrue(imeOptionsOf(TestTags.ENTRY_FORM_CVV) and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
    }

    @Test
    fun theNoteFieldAsksTheKeyboardNotToLearn() {
        setForm()
        selectType(EntryType.NOTE)

        assertTrue(imeOptionsOf(TestTags.ENTRY_FORM_NOTE_CONTENT) and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
    }

    @Test
    fun aPlainTextFieldKeepsTheKeyboardLearning() {
        // The flag belongs to the secret fields and the note only: the name is ordinary text.
        setForm()
        assertEquals(0, imeOptionsOf(TestTags.ENTRY_FORM_NAME) and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
    }

    // --- Forms discarded on lock -----------------------------------------------------------------------------------

    private lateinit var root: RootViewModel
    private var formViewModel: EntryFormViewModel? = null

    private fun setNavHost() {
        composeRule.setContent {
            root = remember { RootViewModel(vaultState, UserMessages()) }
            KyuriTheme {
                NavDisplay(
                    backStack = root.backStack,
                    onBack = root::back,
                    entryDecorators = listOf(
                        rememberSaveableStateHolderNavEntryDecorator(),
                        rememberViewModelStoreNavEntryDecorator(),
                    ),
                    entryProvider = entryProvider<AppKey> {
                        entry<Vault> { Box(Modifier.fillMaxSize().testTag(TestTags.VAULT_SCREEN)) }
                        entry<Unlock> { Box(Modifier.fillMaxSize().testTag(TestTags.UNLOCK_SCREEN)) }
                        entry<EntryCreate> {
                            val model = viewModel<EntryFormViewModel> {
                                EntryFormViewModel(session, entries, vaultState)
                            }
                            formViewModel = model
                            val state by model.state.collectAsState()
                            EntryFormScreen(state, model.secrets, model.testActions(root::back))
                        }
                    },
                )
            }
        }
    }

    @Test
    fun aLockWhileRegisteringClearsTheFieldsDiscardsTheFormAndShowsUnlock() {
        setNavHost()
        composeRule.runOnIdle { root.navigate(EntryCreate) }
        fillValidLogin()
        val model = formViewModel!!
        assertTrue(model.secrets.anyNotEmpty())

        vaultState.value = VaultState.Locked(biometricEnabled = false, biometricInvalidated = false, lockout = null)
        composeRule.waitForIdle()

        composeRule.runOnIdle { assertFalse(model.secrets.anyNotEmpty()) }
        tag(TestTags.UNLOCK_SCREEN).assertIsDisplayed()
        tag(TestTags.ENTRY_CREATE_SCREEN).assertDoesNotExist()
        assertEquals(listOf<AppKey>(Unlock), root.backStack.toList())
    }

    @Test
    fun anUnlockAfterTheDiscardedFormShowsTheVaultAndNoField() {
        setNavHost()
        composeRule.runOnIdle { root.navigate(EntryCreate) }
        fillValidLogin()
        vaultState.value = VaultState.Locked(biometricEnabled = false, biometricInvalidated = false, lockout = null)
        composeRule.waitForIdle()

        vaultState.value = VaultState.Unlocked
        composeRule.waitForIdle()

        tag(TestTags.VAULT_SCREEN).assertIsDisplayed()
        tag(TestTags.ENTRY_CREATE_SCREEN).assertDoesNotExist()
        tag(TestTags.ENTRY_FORM_NAME).assertDoesNotExist()
        assertEquals(listOf<AppKey>(Vault), root.backStack.toList())
        // Opening a form again starts empty.
        composeRule.runOnIdle { root.navigate(EntryCreate) }
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertFalse(formViewModel!!.secrets.anyNotEmpty()) }
        tag(TestTags.ENTRY_FORM_SAVE).assertIsNotEnabled()
    }

    private fun localized(locale: Locale) =
        context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(locale) })
}

private const val DISPLAY_TIMEOUT_MS = 5_000L
