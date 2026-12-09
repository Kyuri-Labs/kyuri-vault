package com.kyuri.vault.internal.crypto

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.internal.keys.VaultKeyHolder
import com.kyuri.vault.internal.keystore.DeviceSecretKey
import com.kyuri.vault.policy.KdfParams
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The full chain on a device: PIN, Argon2id (native), Keystore HMAC, KEK, wrap and unwrap of the Vault Key. */
@RunWith(AndroidJUnit4::class)
class KeyHierarchyInstrumentedTest {
    private val dispatchers = VaultDispatchers.Platform
    private val deviceKey = DeviceSecretKey(dispatchers)
    private val hierarchy = KeyHierarchy(Argon2Kdf(dispatchers), deviceKey)
    private val wrapper = VaultKeyWrapper()

    @Before
    fun setUp() {
        runBlocking {
            deviceKey.delete()
            deviceKey.create()
        }
    }

    @After
    fun tearDown() {
        runBlocking { deviceKey.delete() }
    }

    private fun kek(pin: String, salt: ByteArray): ByteArray =
        (runBlocking { hierarchy.deriveKek(pin.toCharArray(), salt, KdfParams.DEFAULT) } as VaultResult.Success).value

    @Test
    fun pinToKekToWrapAndUnwrapRoundTrips() {
        val salt = hierarchy.newSalt()
        val vaultKey = hierarchy.newVaultKey()
        val wrapped = wrapper.wrap(kek("123456", salt), vaultKey)
        assertEquals(61, wrapped.size)

        // A later unlock derives the KEK again from the same PIN, salt and Keystore key.
        val unwrapped = (wrapper.unwrap(kek("123456", salt), wrapped) as VaultResult.Success).value
        assertArrayEquals(vaultKey, unwrapped)
    }

    @Test
    fun aWrongPinGivesAnIntegrityFailure() {
        val salt = hierarchy.newSalt()
        val wrapped = wrapper.wrap(kek("123456", salt), hierarchy.newVaultKey())
        assertEquals(VaultResult.Failure(VaultError.IntegrityFailure), wrapper.unwrap(kek("654321", salt), wrapped))
    }

    @Test
    fun aDifferentSaltGivesADifferentKek() {
        assertFalse(kek("123456", hierarchy.newSalt()).contentEquals(kek("123456", hierarchy.newSalt())))
    }

    @Test
    fun theVaultKeyYieldsWorkingFieldAndDatabaseKeys() {
        val vaultKey = hierarchy.newVaultKey()
        val field = FieldCipher(VaultKeyHolder(hierarchy.deriveFieldKey(vaultKey)))
        val blob = field.encrypt("entry-1", "password_enc", "s3cret".toByteArray())
        val decrypted = field.decrypt("entry-1", "password_enc", blob) as VaultResult.Success
        assertArrayEquals("s3cret".toByteArray(), decrypted.value)
        assertFalse(hierarchy.deriveDbKey(vaultKey).contentEquals(hierarchy.deriveFieldKey(vaultKey)))
    }

    @Test
    fun aDeletedKeystoreKeyStopsTheChainWithKeyInvalidated() {
        runBlocking { deviceKey.delete() }
        val result = runBlocking { hierarchy.deriveKek("123456".toCharArray(), hierarchy.newSalt(), KdfParams.DEFAULT) }
        assertEquals(VaultResult.Failure(VaultError.KeyInvalidated), result)
    }
}
