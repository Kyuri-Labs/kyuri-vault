package com.kyuri.vault.internal.keystore

import android.app.KeyguardManager
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue

/**
 * Locks the real device for an instrumented test: sets a lock PIN, puts the screen to sleep and waits for the
 * keyguard (design D12 of change 2). Always call [restore] in `@After`; it is safe to call when nothing was locked.
 */
internal class LockedDevice {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private var lockPinSet = false

    /** Locks the device, or skips the test (assumption) when the emulator refuses to. */
    fun lock() {
        val output = shell("locksettings set-pin $PIN")
        lockPinSet = !hasError(output)
        assumeTrue("the emulator refused to set a lock PIN: $output", lockPinSet)
        shell("input keyevent KEYCODE_SLEEP")
        assumeTrue("the device could not be locked from the test", awaitDeviceLocked(expected = true))
    }

    /**
     * Unlocks the device, removes the lock PIN, wakes the screen and dismisses the keyguard, then asserts that the
     * device is interactive and unlocked so later suites do not find it asleep. Idempotent; a no-op when [lock] never
     * changed anything.
     */
    fun restore() {
        if (!lockPinSet) return
        var clearOutput = ""
        try {
            wakeAndDismiss()
            shell("input text $PIN")
            shell("input keyevent KEYCODE_ENTER")
            awaitDeviceLocked(expected = false)
            clearOutput = shell("locksettings clear --old $PIN")
        } finally {
            lockPinSet = false
            // Runs even when the unlock steps above failed: leave the screen on and the keyguard gone.
            wakeAndDismiss()
        }
        assertTrue("the test lock PIN could not be removed: $clearOutput", !hasError(clearOutput))
        assertTrue("the device is not interactive after the restore", awaitState { powerManager.isInteractive })
        assertTrue("the keyguard is still locked after the restore", awaitState {
            // Keep asking: a dismiss sent while the screen was still waking is dropped by the keyguard.
            if (keyguard.isKeyguardLocked) wakeAndDismiss()
            !keyguard.isKeyguardLocked
        })
    }

    private val keyguard get() = context.getSystemService(KeyguardManager::class.java)
    private val powerManager get() = context.getSystemService(PowerManager::class.java)

    private fun hasError(output: String) =
        output.contains("Error", ignoreCase = true) || output.contains("Exception", ignoreCase = true)

    private fun wakeAndDismiss() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
    }

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            ParcelFileDescriptor.AutoCloseInputStream(descriptor).readBytes().decodeToString()
        }

    private fun awaitDeviceLocked(expected: Boolean) = awaitState { keyguard.isDeviceLocked == expected }

    /** Polls [condition] for at most [timeoutMs]; never an unbounded wait. */
    private fun awaitState(timeoutMs: Long = 15_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(250)
        }
        return condition()
    }

    private companion object {
        const val PIN = "1111"
    }
}
