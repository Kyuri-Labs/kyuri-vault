package com.kyuri.vault.app.unrecoverable

import android.content.Context
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.KyuriVault
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.app.MainActivity
import com.kyuri.vault.app.R
import com.kyuri.vault.session.LockReason
import java.io.File
import java.security.KeyStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End to end with the REAL vault of the app process (`KyuriVault.create` returns the same singleton the Hilt graph
 * uses). Unrecoverable is reached with public API and platform APIs only: create a vault, delete its PIN Keystore
 * alias, lock and try to unlock; the SDK maps the missing key to `Unrecoverable(KEY_INVALIDATED)` (design D5).
 * The test then drives the real screens and checks that erase deletes the files and keys.
 */
@RunWith(AndroidJUnit4::class)
class UnrecoverableEraseEndToEndTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var vault: KyuriVault
    private var scenario: ActivityScenario<MainActivity>? = null

    private fun text(id: Int) = context.getString(id)

    private fun keyStore() = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun vaultFiles(): List<File> = listOf(
        File(context.noBackupFilesDir, "vault.keys"),
        File(context.noBackupFilesDir, "vault.keys.prev"),
        context.getDatabasePath(DATABASE_NAME),
    )

    private fun awaitState(predicate: (VaultState) -> Boolean): VaultState = runBlocking {
        withTimeout(TIMEOUT_MS) { vault.state.first(predicate) }
    }

    @Before
    fun setUp() {
        vault = KyuriVault.create(context)
        val state = awaitState { it != VaultState.Initializing }
        check(state == VaultState.NotCreated) { "The test needs a fresh install, but the vault is $state" }
    }

    @After
    fun tearDown() {
        scenario?.close()
        // Leave NotCreated for the next test, whatever happened here.
        runBlocking {
            if (vault.state.value is VaultState.Unrecoverable) vault.setup.resetUnrecoverable("BORRAR")
        }
        val store = keyStore()
        ALIASES.forEach { if (store.containsAlias(it)) store.deleteEntry(it) }
        vaultFiles().forEach { it.delete() }
    }

    private fun forceUnrecoverable() {
        val goodPin = intArrayOf(7, 3, 9, 2, 6, 0)
        runBlocking {
            vault.keypad.newInput().use { pin ->
                vault.keypad.newInput().use { confirmation ->
                    goodPin.forEach { pin.append(it); confirmation.append(it) }
                    val created = vault.setup.create(pin, confirmation, acknowledgedUnrecoverable = true)
                    assertTrue("create failed: $created", created is VaultResult.Success)
                }
            }
        }
        awaitState { it == VaultState.Unlocked }
        assertTrue(vaultFiles().first().exists())
        assertTrue(ALIASES.all { keyStore().containsAlias(it) })

        // The platform invalidates the key: it disappears from the Keystore.
        keyStore().deleteEntry(PIN_ALIAS)
        vault.session.lock(LockReason.MANUAL)
        awaitState { it is VaultState.Locked }
        runBlocking {
            vault.keypad.newInput().use { pin ->
                goodPin.forEach { pin.append(it) }
                vault.session.unlockWithPin(pin)
            }
        }
        awaitState { it is VaultState.Unrecoverable }
    }

    @Test
    fun eraseDeletesTheFilesAndKeysAndShowsTheEnterPinScreen() {
        forceUnrecoverable()
        scenario = ActivityScenario.launch(MainActivity::class.java)

        // The explanation and no keypad.
        composeRule.waitUntil(TIMEOUT_MS) {
            composeRule.onAllNodesWithTextCount(text(R.string.unrecoverable_title)) > 0
        }
        composeRule.onNodeWithText(text(R.string.unrecoverable_restore_action)).assertExists()

        composeRule.onNodeWithText(text(R.string.unrecoverable_erase_action)).performClick()
        composeRule.onNodeWithText(text(R.string.unrecoverable_erase_button)).assertExists()
        composeRule.onNode(hasSetTextAction()).performTextInput("BORRAR")
        composeRule.onNodeWithText(text(R.string.unrecoverable_erase_button)).performClick()

        composeRule.waitUntil(TIMEOUT_MS) {
            composeRule.onAllNodesWithTextCount(text(R.string.create_enter_pin_title)) > 0
        }
        assertEquals(VaultState.NotCreated, vault.state.value)
        vaultFiles().forEach { assertFalse("${it.name} must be gone", it.exists()) }
        val store = keyStore()
        ALIASES.forEach { assertFalse("$it must be gone", store.containsAlias(it)) }
    }

    @Test
    fun restoreDeletesNothing() {
        forceUnrecoverable()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.waitUntil(TIMEOUT_MS) {
            composeRule.onAllNodesWithTextCount(text(R.string.unrecoverable_title)) > 0
        }

        composeRule.onNodeWithText(text(R.string.unrecoverable_restore_action)).performClick()
        composeRule.onNodeWithText(text(R.string.restore_pending_body)).assertExists()
        composeRule.onNodeWithText(text(R.string.unrecoverable_back)).performClick()
        composeRule.onNodeWithText(text(R.string.unrecoverable_body)).assertExists()

        assertTrue(vault.state.value is VaultState.Unrecoverable)
        // The key file is still there and the remaining alias is untouched.
        assertTrue(File(context.noBackupFilesDir, "vault.keys").exists())
        assertTrue(keyStore().containsAlias(ATTEMPTS_ALIAS))
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTextCount(value: String): Int =
        onAllNodes(androidx.compose.ui.test.hasText(value)).fetchSemanticsNodes().size

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val PIN_ALIAS = "kyuri_vault_pin_v1"
        const val ATTEMPTS_ALIAS = "kyuri_vault_attempts_v1"
        val ALIASES = listOf(PIN_ALIAS, ATTEMPTS_ALIAS)
        const val DATABASE_NAME = "kyuri_vault.db"
        const val TIMEOUT_MS = 15_000L
    }
}
