package com.kyuri.vault.internal.keystore

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/** Computes an HMAC-SHA256 of an input with a key that never leaves the Keystore. */
internal fun interface MacComputer {
    /** Returns the 32-byte HMAC of [input]. The caller zeroes the returned array when it is a secret. */
    suspend fun compute(input: ByteArray): KeystoreOutcome<ByteArray>
}

/**
 * A non-exportable HMAC-SHA256 key `alias` in the Android Keystore, created in StrongBox when the device offers it
 * and in the TEE otherwise (design D3). It needs no user authentication.
 *
 * With [unlockedDeviceRequired] the key is usable only while the device is unlocked
 * (`setUnlockedDeviceRequired(true)`; on a device without a secure lock screen the flag has no effect). The PIN key
 * has it. The attempts key does not, because its checkpoints are written while the screen is off.
 *
 * Keystore calls run on `dispatchers.io`. Failures are classified by [classifyKeystoreFailure]. `create`, `exists`
 * and `delete` never use the key, so they cannot meet the device-locked refusal; if they ever did it would surface
 * as [VaultError.Locked].
 *
 * [simulateStrongBoxUnavailable] makes the StrongBox attempt fail as on a device without it, so the fallback path
 * can be tested on any device.
 */
internal class KeystoreHmacKey(
    private val alias: String,
    private val unlockedDeviceRequired: Boolean,
    private val dispatchers: VaultDispatchers,
    private val simulateStrongBoxUnavailable: Boolean = false,
) : MacKeystoreKey {
    /** True when the last [create] had to fall back from StrongBox to the TEE. For tests. */
    @Volatile
    internal var usedTeeFallback: Boolean = false
        private set

    /**
     * Generates the key. Returns [VaultError.AlreadyCreated] if the alias is in use: regenerating it would
     * destroy the secret of an existing vault.
     */
    override suspend fun create(): VaultResult<Unit> =
        keystoreCall {
            if (loadKeyStore().containsAlias(alias)) {
                VaultResult.Failure(VaultError.AlreadyCreated)
            } else {
                generateWithStrongBoxFirst()
                VaultResult.Success(Unit)
            }
        }

    /** Whether the key exists. A missing key is `Success(false)`, not an error. */
    override suspend fun exists(): VaultResult<Boolean> =
        keystoreCall { VaultResult.Success(loadKeyStore().containsAlias(alias)) }

    /** The HMAC of [input]. A missing key gives `Failure(KeyInvalidated)`. */
    override suspend fun compute(input: ByteArray): KeystoreOutcome<ByteArray> =
        withContext(dispatchers.io) {
            try {
                val key = loadKeyStore().getKey(alias, null) as? SecretKey
                if (key == null) {
                    KeystoreOutcome.Failure(VaultError.KeyInvalidated)
                } else {
                    KeystoreOutcome.Success(hmac(key, input))
                }
            } catch (e: GeneralSecurityException) {
                classifyKeystoreFailure(e)
            } catch (e: ProviderException) {
                classifyKeystoreFailure(e)
            }
        }

    /** Removes the key. Deleting a missing key succeeds. */
    override suspend fun delete(): VaultResult<Unit> =
        keystoreCall {
            loadKeyStore().deleteEntry(alias)
            VaultResult.Success(Unit)
        }

    /** Runs a Keystore call that does not use the key on `io` and maps its failures. */
    private suspend fun <T> keystoreCall(block: () -> VaultResult<T>): VaultResult<T> =
        withContext(dispatchers.io) {
            try {
                block()
            } catch (e: GeneralSecurityException) {
                classifyKeystoreFailure(e).toVaultResult()
            } catch (e: ProviderException) {
                classifyKeystoreFailure(e).toVaultResult()
            }
        }

    private fun generateWithStrongBoxFirst() {
        usedTeeFallback = false
        try {
            if (simulateStrongBoxUnavailable) throw StrongBoxUnavailableException("simulated")
            generate(strongBox = true)
        } catch (_: StrongBoxUnavailableException) {
            usedTeeFallback = true
            generate(strongBox = false)
        }
    }

    private fun generate(strongBox: Boolean) {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setUnlockedDeviceRequired(unlockedDeviceRequired)
            .setIsStrongBoxBacked(strongBox)
            .build()
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, KEYSTORE)
        generator.init(spec)
        generator.generateKey()
    }

    private fun hmac(key: SecretKey, input: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(key)
        return mac.doFinal(input)
    }

    internal companion object {
        /** The device-bound PIN key (design D3 of `encryption-and-keys`). */
        const val PIN_ALIAS: String = "kyuri_vault_pin_v1"

        /** The attempts integrity key (design D3 of `create-and-unlock`). */
        const val ATTEMPTS_ALIAS: String = "kyuri_vault_attempts_v1"

        const val KEYSTORE: String = "AndroidKeyStore"
        private const val HMAC_ALGORITHM = "HmacSHA256"

        private fun loadKeyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    }
}
