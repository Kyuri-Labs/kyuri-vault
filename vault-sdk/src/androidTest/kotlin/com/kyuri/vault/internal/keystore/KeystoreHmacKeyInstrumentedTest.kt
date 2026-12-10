package com.kyuri.vault.internal.keystore

import android.os.Build
import android.security.keystore.KeyInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory

/** The attempts integrity key next to the PIN key, in the real Android Keystore (design D3). */
@RunWith(AndroidJUnit4::class)
class KeystoreHmacKeyInstrumentedTest {
    private val dispatchers = VaultDispatchers.Platform
    private val attemptsKey =
        KeystoreHmacKey(KeystoreHmacKey.ATTEMPTS_ALIAS, unlockedDeviceRequired = false, dispatchers)
    private val pinKey = DeviceSecretKey(dispatchers)
    private val lockedDevice = LockedDevice()
    private val input = ByteArray(40) { (it + 3).toByte() }
    private val salt = ByteArray(16) { (it + 1).toByte() }

    @Before
    fun setUp() {
        deleteBoth()
    }

    @After
    fun tearDown() {
        lockedDevice.restore()
        deleteBoth()
    }

    private fun deleteBoth() = runBlocking {
        attemptsKey.delete()
        pinKey.delete()
    }

    private fun mac(outcome: KeystoreOutcome<ByteArray>): ByteArray = (outcome as KeystoreOutcome.Success).value

    private fun storedKey(alias: String): SecretKey? =
        KeyStore.getInstance(KeystoreHmacKey.KEYSTORE).apply { load(null) }.getKey(alias, null) as? SecretKey

    @Suppress("DEPRECATION")
    private fun keyInfo(key: SecretKey): KeyInfo =
        SecretKeyFactory.getInstance(key.algorithm, KeystoreHmacKey.KEYSTORE)
            .getKeySpec(key, KeyInfo::class.java) as KeyInfo

    @Test
    fun theAttemptsKeyComputesAStableHmacOfAnyInput() {
        assertEquals(VaultResult.Success(Unit), runBlocking { attemptsKey.create() })
        val first = mac(runBlocking { attemptsKey.compute(input) })
        assertEquals(32, first.size)
        assertArrayEquals(first, mac(runBlocking { attemptsKey.compute(input) }))
        assertFalse(first.contentEquals(mac(runBlocking { attemptsKey.compute(input.copyOf().also { it[0]++ }) })))
        assertEquals(32, mac(runBlocking { attemptsKey.compute(ByteArray(0)) }).size)
    }

    @Test
    fun theAttemptsKeyIsNonExportableAndNeedsNoUserAuthentication() {
        runBlocking { attemptsKey.create() }
        val key = checkNotNull(storedKey(KeystoreHmacKey.ATTEMPTS_ALIAS))
        assertNull("key material must not be readable by the app", key.encoded)
        assertEquals("HmacSHA256", key.algorithm)
        val info = keyInfo(key)
        assertFalse(info.isUserAuthenticationRequired)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
            Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1
        ) {
            assertFalse("the attempts key must not require an unlocked device", info.isUnlockedDeviceRequired)
        }
    }

    @Test
    fun thePinKeyAndTheAttemptsKeyAreTwoDistinctNonExportableKeys() {
        runBlocking {
            assertEquals(VaultResult.Success(Unit), attemptsKey.create())
            assertEquals(VaultResult.Success(Unit), pinKey.create())
        }
        assertNotEquals(KeystoreHmacKey.PIN_ALIAS, KeystoreHmacKey.ATTEMPTS_ALIAS)
        val pin = checkNotNull(storedKey(KeystoreHmacKey.PIN_ALIAS))
        val attempts = checkNotNull(storedKey(KeystoreHmacKey.ATTEMPTS_ALIAS))
        assertNull(pin.encoded)
        assertNull(attempts.encoded)
        // Deleting one leaves the other: they are separate Keystore entries.
        runBlocking { pinKey.delete() }
        assertEquals(VaultResult.Success(true), runBlocking { attemptsKey.exists() })
        assertEquals(VaultResult.Success(false), runBlocking { pinKey.exists() })
    }

    @Test
    fun theTwoKeysGiveDifferentOutputsForTheSameInput() {
        runBlocking {
            attemptsKey.create()
            pinKey.create()
        }
        // The PIN key adds its own label, so compare the raw HMAC of a PIN-key instance built over the same input.
        val rawPinKey = KeystoreHmacKey(KeystoreHmacKey.PIN_ALIAS, unlockedDeviceRequired = true, dispatchers)
        assertFalse(
            mac(runBlocking { attemptsKey.compute(input) })
                .contentEquals(mac(runBlocking { rawPinKey.compute(input) })),
        )
        assertFalse(
            mac(runBlocking { pinKey.compute(salt) }).contentEquals(mac(runBlocking { attemptsKey.compute(salt) })),
        )
    }

    @Test
    fun creatingOverAnExistingKeyIsRefusedAndKeepsTheKey() {
        runBlocking { attemptsKey.create() }
        val before = mac(runBlocking { attemptsKey.compute(input) })
        assertEquals(VaultResult.Failure(VaultError.AlreadyCreated), runBlocking { attemptsKey.create() })
        assertArrayEquals(before, mac(runBlocking { attemptsKey.compute(input) }))
    }

    @Test
    fun aMissingKeyGivesKeyInvalidatedAndDeletingAMissingKeySucceeds() {
        assertEquals(VaultResult.Success(false), runBlocking { attemptsKey.exists() })
        assertEquals(KeystoreOutcome.Failure(VaultError.KeyInvalidated), runBlocking { attemptsKey.compute(input) })
        assertEquals(VaultResult.Success(Unit), runBlocking { attemptsKey.delete() })
        runBlocking { attemptsKey.create() }
        assertEquals(VaultResult.Success(true), runBlocking { attemptsKey.exists() })
        runBlocking { attemptsKey.delete() }
        assertEquals(KeystoreOutcome.Failure(VaultError.KeyInvalidated), runBlocking { attemptsKey.compute(input) })
    }

    @Test
    fun theStrongBoxFallbackStillProducesAWorkingKey() {
        val forced = KeystoreHmacKey(
            KeystoreHmacKey.ATTEMPTS_ALIAS,
            unlockedDeviceRequired = false,
            dispatchers,
            simulateStrongBoxUnavailable = true,
        )
        assertEquals(VaultResult.Success(Unit), runBlocking { forced.create() })
        assertTrue(forced.usedTeeFallback)
        assertEquals(32, mac(runBlocking { forced.compute(input) }).size)
    }

    @Test
    fun theAttemptsKeyWorksWhileTheDeviceIsLockedAndThePinKeyRefuses() {
        runBlocking {
            attemptsKey.create()
            pinKey.create()
        }
        val unlockedMac = mac(runBlocking { attemptsKey.compute(input) })
        val unlockedSecret = mac(runBlocking { pinKey.compute(salt) })

        lockedDevice.lock()

        // Checkpoint with the screen off: the attempts MAC is computed and equals the unlocked one.
        assertArrayEquals(unlockedMac, mac(runBlocking { attemptsKey.compute(input) }))
        // The PIN key refuses, with the specific device-locked outcome and no secret.
        assertEquals(KeystoreOutcome.DeviceLocked, runBlocking { pinKey.compute(salt) })

        lockedDevice.restore()
        assertArrayEquals(unlockedMac, mac(runBlocking { attemptsKey.compute(input) }))
        assertArrayEquals(unlockedSecret, mac(runBlocking { pinKey.compute(salt) }))
    }
}
