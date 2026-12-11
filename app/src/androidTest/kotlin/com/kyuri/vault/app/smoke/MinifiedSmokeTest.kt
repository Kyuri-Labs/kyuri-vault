package com.kyuri.vault.app.smoke

import android.content.Intent
import android.os.SystemClock
import com.kyuri.vault.app.ui.TestTags
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Smoke test of the minified app (design D14). It is meaningful only on the `qa` build type
 * (`-Pkyuri.minifiedTests=true`); on `debug` it is skipped through an assumption, so the normal instrumented run
 * does not depend on it. The `qa` build is recognized by its application id suffix `.qa`.
 *
 * It uses UiAutomator only: compose-ui-test and androidx.test:core share kotlinx.coroutines with the app, which R8
 * shrinks to what the app uses. Locators are test tags exposed as resource ids in the `qa` build type.
 */
@RunWith(AndroidJUnit4::class)
class MinifiedSmokeTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    private fun assumeMinifiedBuild() =
        assumeTrue("Runs only against the qa build type", context.packageName.endsWith(".qa"))

    @Test
    fun createLockWrongPinAndUnlockOnTheMinifiedApp() {
        assumeMinifiedBuild()
        val device = UiDevice.getInstance(instrumentation)
        // The locked-device SDK tests leave the screen off, and then the activity stops right after launch.
        device.wakeUp()
        device.executeShellCommand("wm dismiss-keyguard")
        launchFreshApp()

        // The splash may last only a few frames, so wait for the creation screen. A fresh install is assumed.
        val creation = device.wait(Until.hasObject(By.res(TestTags.CREATE_PIN_ENTRY)), TIMEOUT_MS)
        assertTrue(
            "The creation screen did not appear: the test needs a fresh install (vault not created)",
            creation,
        )

        enterPin(device, CORRECT_PIN)
        device.tapTag(TestTags.PIN_CONFIRM)
        // The confirmation step reuses the keypad; wait until the dots are cleared by the new screen.
        enterPinWhenReady(device, CORRECT_PIN)
        device.tapTag(TestTags.PIN_CONFIRM)

        device.tapTag(TestTags.CREATE_WARNING_ACKNOWLEDGE)
        device.tapTag(TestTags.CREATE_WARNING_CREATE)
        assertTrue(
            "The vault screen did not appear after creating the vault",
            device.wait(Until.hasObject(By.res(TestTags.VAULT_SCREEN)), ARGON_TIMEOUT_MS),
        )

        device.tapTag(TestTags.VAULT_LOCK)
        assertTrue(
            "The unlock screen did not appear after locking",
            device.wait(Until.hasObject(By.res(TestTags.UNLOCK_SCREEN)), TIMEOUT_MS),
        )

        enterPin(device, WRONG_PIN)
        device.tapTag(TestTags.PIN_CONFIRM)
        val error = device.wait(Until.findObject(By.res(TestTags.PIN_ERROR)), ARGON_TIMEOUT_MS)
        assertNotNull("The wrong-PIN error did not appear", error)
        // Digits are language-independent: 4 attempts are left after the first failure of 5.
        val errorText = error.allText()
        assertTrue("The error does not show the attempts left (4): '$errorText'", errorText.contains("4"))

        enterPin(device, CORRECT_PIN)
        device.tapTag(TestTags.PIN_CONFIRM)
        assertTrue(
            "The vault screen did not appear after unlocking with the correct PIN",
            device.wait(Until.hasObject(By.res(TestTags.VAULT_SCREEN)), ARGON_TIMEOUT_MS),
        )

        createLoginAndCheckDetail(device)
    }

    /** Design D10: create a Login, find it in the list, open it, and check that the password text is never shown. */
    private fun createLoginAndCheckDetail(device: UiDevice) {
        // A fresh vault is empty, and the empty state carries its own create button.
        device.tapTag(TestTags.VAULT_EMPTY_CREATE)
        assertTrue(
            "The register screen did not appear",
            device.wait(Until.hasObject(By.res(TestTags.ENTRY_CREATE_SCREEN)), TIMEOUT_MS),
        )
        device.tapTag(TestTags.ENTRY_FORM_TYPE_PREFIX + "LOGIN")
        device.typeInto(TestTags.ENTRY_FORM_NAME, ENTRY_NAME)
        device.typeInto(TestTags.ENTRY_FORM_PASSWORD, ENTRY_PASSWORD)
        device.tapTag(TestTags.ENTRY_FORM_SAVE)

        val item = device.waitForListItem(ENTRY_NAME)
        item.click()
        assertTrue(
            "The detail screen did not appear",
            device.wait(Until.hasObject(By.res(TestTags.ENTRY_DETAIL_SCREEN)), TIMEOUT_MS),
        )
        val name = device.wait(Until.findObject(By.res(TestTags.ENTRY_DETAIL_NAME)), TIMEOUT_MS)
        assertNotNull("The detail does not show the name", name)
        assertTrue("The detail name differs: '${name.allText()}'", name.allText().contains(ENTRY_NAME))

        // The password is hidden: no node of the screen may carry it as text or description.
        assertTrue(
            "The password text is exposed on the detail screen",
            device.findObjects(By.textContains(ENTRY_PASSWORD)).isEmpty() &&
                device.findObjects(By.descContains(ENTRY_PASSWORD)).isEmpty() &&
                device.findObjects(By.pkg(context.packageName)).none { it.allText().contains(ENTRY_PASSWORD) },
        )
    }

    /**
     * Focuses the field with [tag] and sets its text. With the keyboard open the form shrinks above it, and UiAutomator
     * only sees what is on screen, so a lower field is reached by scrolling the form body.
     */
    private fun UiDevice.typeInto(tag: String, value: String) {
        val selector = By.res(tag).enabled(true)
        val body = wait(Until.findObject(By.res(TestTags.ENTRY_FORM_BODY)), TIMEOUT_MS)
        assertNotNull("The form body was not found", body)
        val field = findObject(selector) ?: body.scrollUntil(Direction.DOWN, Until.findObject(selector))
        assertNotNull("Field '$tag' not found", field)
        field.click()
        field.text = value
    }

    /** Waits for a list item whose text contains [name]; the list is refreshed after the save returns. */
    private fun UiDevice.waitForListItem(name: String): UiObject2 {
        val item = wait(Until.findObject(By.res(TestTags.VAULT_ITEM).hasDescendant(By.text(name))), ARGON_TIMEOUT_MS)
        assertNotNull("The list item '$name' did not appear", item)
        return item
    }

    /** Text of the node and its descendants: a merged Compose node may expose its text on a child. */
    private fun UiObject2.allText(): String =
        listOfNotNull(text, contentDescription).plus(children.map { it.allText() }).joinToString(" ")

    private fun launchFreshApp() {
        val intent = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName)) {
            "No launcher intent for the app under test"
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(intent)
    }

    /**
     * Taps the enabled element with [tag]. A node can go stale between the lookup and the click when its screen is
     * replaced or the keypad is reshuffled; a stale click throws before any touch is sent, so it is safe to look the
     * element up again and retry.
     */
    private fun UiDevice.tapTag(tag: String) {
        repeat(MAX_TAP_ATTEMPTS) { attempt ->
            val node = wait(Until.findObject(By.res(tag).enabled(true)), TIMEOUT_MS)
            assertNotNull("Element '$tag' not found or not enabled", node)
            try {
                node.click()
                return
            } catch (e: StaleObjectException) {
                if (attempt == MAX_TAP_ATTEMPTS - 1) throw e
            }
        }
    }

    /** Types the digits. The keypad is shuffled, so each key is found by its tag, never by position. */
    private fun enterPin(device: UiDevice, pin: String) {
        pin.forEach { device.tapTag(TestTags.PIN_KEY_PREFIX + it) }
    }

    /** Same as [enterPin] but first waits for the confirmation screen to replace the first one. */
    private fun enterPinWhenReady(device: UiDevice, pin: String) {
        // The confirm key is disabled until 6 digits are entered; once the screen changes it is disabled again.
        device.wait(Until.hasObject(By.res(TestTags.PIN_CONFIRM).enabled(false)), TIMEOUT_MS)
        // Both steps share the view model, so the outgoing screen already shows the cleared state while the
        // transition runs. Wait until it is gone, or a key of the outgoing screen could be found and go stale.
        awaitSingle(device, TestTags.CREATE_PIN_ENTRY)
        enterPin(device, pin)
    }

    /** Polls until exactly one element has [tag]; UiAutomator has no built-in condition for an exact count. */
    private fun awaitSingle(device: UiDevice, tag: String) {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (device.findObjects(By.res(tag)).size != 1) {
            assertTrue("'$tag' was not on screen exactly once", SystemClock.uptimeMillis() < deadline)
            SystemClock.sleep(POLL_MS)
        }
    }

    @Test
    fun sdkInternalsAreNotReachableByTheirSourceNameInTheAppProcess() {
        assumeMinifiedBuild()

        // Built at runtime on purpose: R8 rewrites a constant Class.forName argument to the obfuscated name.
        val sourceName = listOf("com", "kyuri", "vault", "internal", "DefaultKyuriVault").joinToString(".")
        assertThrows(ClassNotFoundException::class.java) { Class.forName(sourceName) }
    }

    private companion object {
        const val TIMEOUT_MS = 15_000L
        const val POLL_MS = 100L
        const val MAX_TAP_ATTEMPTS = 3

        /** Argon2id at 64 MiB can take several seconds on a CI emulator. */
        const val ARGON_TIMEOUT_MS = 30_000L

        /** Passes `validatePin`; 580214 would be rejected as COMMON. */
        const val CORRECT_PIN = "739206"
        const val WRONG_PIN = "739207"
        const val ENTRY_NAME = "Smoke login"
        const val ENTRY_PASSWORD = "smokesmokesmoke"
    }
}
