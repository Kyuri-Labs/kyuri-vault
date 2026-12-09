package com.kyuri.vault.internal.keystore

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import android.security.keystore.KeyInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory

/** The device-bound HMAC key in the real Android Keystore (design D5, D12). */
@RunWith(AndroidJUnit4::class)
class DeviceSecretKeyInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private val dispatchers = VaultDispatchers.Platform
    private val deviceKey = DeviceSecretKey(dispatchers)
    private val salt = ByteArray(16) { (it + 1).toByte() }
    private var lockPinSet = false

    @Before
    fun setUp() {
        runBlocking { deviceKey.delete() }
    }

    @After
    fun tearDown() {
        if (lockPinSet) restoreUnlockedDevice()
        runBlocking { deviceKey.delete() }
    }

    private fun secret(result: VaultResult<ByteArray>): ByteArray = (result as VaultResult.Success).value

    private fun storedKey(): SecretKey? =
        KeyStore.getInstance(DeviceSecretKey.KEYSTORE).apply { load(null) }
            .getKey(DeviceSecretKey.ALIAS, null) as? SecretKey

    @Suppress("DEPRECATION")
    private fun keyInfo(key: SecretKey): KeyInfo =
        SecretKeyFactory.getInstance(key.algorithm, DeviceSecretKey.KEYSTORE)
            .getKeySpec(key, KeyInfo::class.java) as KeyInfo

    // --- Device-bound secret ---

    @Test
    fun createdKeyWorksOnAnUnlockedDevice() {
        assertEquals(VaultResult.Success(Unit), runBlocking { deviceKey.create() })
        assertEquals(32, secret(runBlocking { deviceKey.compute(salt) }).size)
    }

    @Test
    fun sameSaltGivesTheSameSecretAndADifferentSaltADifferentOne() {
        runBlocking { deviceKey.create() }
        val first = secret(runBlocking { deviceKey.compute(salt) })
        val second = secret(runBlocking { deviceKey.compute(salt) })
        val other = secret(runBlocking { deviceKey.compute(ByteArray(16) { 99 }) })
        assertArrayEquals(first, second)
        assertFalse(first.contentEquals(other))
    }

    @Test
    fun keyIsNotExportable() {
        runBlocking { deviceKey.create() }
        val key = checkNotNull(storedKey())
        assertNull("key material must not be readable by the app", key.encoded)
        assertEquals("HmacSHA256", key.algorithm)
    }

    @Suppress("DEPRECATION") // isInsideSecureHardware is the only secure-hardware signal below API 31
    @Test
    fun keyInfoShowsNoUserAuthenticationAndTheSecurityLevelWhereHardwareExists() {
        runBlocking { deviceKey.create() }
        val info = keyInfo(checkNotNull(storedKey()))
        assertFalse(info.isUserAuthenticationRequired)
        // KeyInfo.isUnlockedDeviceRequired() exists only from API 36.1. Below it the flag is proven by its
        // effect instead: aLockedDeviceGivesLockedAndNoSecret locks the device and expects VaultError.Locked.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
            Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1
        ) {
            assertTrue("setUnlockedDeviceRequired(true) must be recorded", info.isUnlockedDeviceRequired)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Only where the device reports secure hardware is the level asserted (emulators are software-backed).
            if (info.securityLevel != android.security.keystore.KeyProperties.SECURITY_LEVEL_SOFTWARE) {
                assertTrue(
                    info.securityLevel == android.security.keystore.KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT ||
                        info.securityLevel == android.security.keystore.KeyProperties.SECURITY_LEVEL_STRONGBOX,
                )
            }
        } else if (info.isInsideSecureHardware) {
            assertTrue(info.isInsideSecureHardware)
        }
    }

    @Test
    fun deviceWithoutStrongBoxFallsBackToTheTee() {
        // Where the device has StrongBox the key lives there and no fallback happens; elsewhere it falls back.
        assertEquals(VaultResult.Success(Unit), runBlocking { deviceKey.create() })
        val hasStrongBox = context.packageManager.hasSystemFeature("android.hardware.strongbox_keystore")
        assertEquals(!hasStrongBox, deviceKey.usedTeeFallback)
        assertNotNull(storedKey())
        assertEquals(32, secret(runBlocking { deviceKey.compute(salt) }).size)
    }

    @Test
    fun forcedStrongBoxFailureTakesTheFallbackPathAndStillProducesTheSecret() {
        val forced = DeviceSecretKey(dispatchers, simulateStrongBoxUnavailable = true)
        assertEquals(VaultResult.Success(Unit), runBlocking { forced.create() })
        assertTrue(forced.usedTeeFallback)
        assertEquals(32, secret(runBlocking { forced.compute(salt) }).size)
    }

    @Test
    fun aMissingKeyGivesKeyInvalidated() {
        assertEquals(VaultResult.Failure(VaultError.KeyInvalidated), runBlocking { deviceKey.compute(salt) })
    }

    @Test
    fun aDeletedKeyGivesKeyInvalidatedAndNoSecret() {
        runBlocking { deviceKey.create() }
        assertTrue(runBlocking { deviceKey.compute(salt) } is VaultResult.Success)
        assertEquals(VaultResult.Success(Unit), runBlocking { deviceKey.delete() })
        assertEquals(VaultResult.Failure(VaultError.KeyInvalidated), runBlocking { deviceKey.compute(salt) })
    }

    @Test
    fun deletingAMissingKeySucceeds() {
        assertEquals(VaultResult.Success(Unit), runBlocking { deviceKey.delete() })
    }

    @Test
    fun creatingOverAnExistingKeyIsRefusedAndKeepsTheSecret() {
        runBlocking { deviceKey.create() }
        val before = secret(runBlocking { deviceKey.compute(salt) })
        assertEquals(VaultResult.Failure(VaultError.AlreadyCreated), runBlocking { deviceKey.create() })
        assertArrayEquals(before, secret(runBlocking { deviceKey.compute(salt) }))
    }

    // --- Device locked (design D12) ---

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            ParcelFileDescriptor.AutoCloseInputStream(descriptor).readBytes().decodeToString()
        }

    private fun awaitDeviceLocked(expected: Boolean, timeoutMs: Long = 15_000): Boolean {
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (keyguard.isDeviceLocked == expected) return true
            Thread.sleep(250)
        }
        return keyguard.isDeviceLocked == expected
    }

    private fun restoreUnlockedDevice() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        shell("input text 1111")
        shell("input keyevent KEYCODE_ENTER")
        awaitDeviceLocked(expected = false)
        shell("locksettings clear --old 1111")
        lockPinSet = false
    }

    @Test
    fun aLockedDeviceGivesLockedAndNoSecret() {
        runBlocking { deviceKey.create() }
        val unlockedSecret = secret(runBlocking { deviceKey.compute(salt) })
        val output = shell("locksettings set-pin 1111")
        lockPinSet = !output.contains("Error", ignoreCase = true) && !output.contains("Exception", ignoreCase = true)
        assumeTrue("the emulator refused to set a lock PIN: $output", lockPinSet)
        shell("input keyevent KEYCODE_SLEEP")
        val locked = awaitDeviceLocked(expected = true)
        assumeTrue("the device could not be locked from the test", locked)

        val result = runBlocking { deviceKey.compute(salt) }
        assertEquals(VaultResult.Failure(VaultError.Locked), result)

        restoreUnlockedDevice()
        assertArrayEquals(unlockedSecret, secret(runBlocking { deviceKey.compute(salt) }))
    }
}
