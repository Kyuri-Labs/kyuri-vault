package com.kyuri.vault.internal.keystore

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.security.keystore.UserNotAuthenticatedException
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * Source of the device secret. It exists so that unit tests can give `KeyHierarchy` a fake secret without a
 * Keystore (the only other implementation is [DeviceSecretKey]).
 */
internal interface DeviceSecretProvider {
    /** Returns the 32-byte device secret for [salt]. The caller zeroes the returned array. */
    suspend fun compute(salt: ByteArray): VaultResult<ByteArray>
}

/**
 * The device-bound HMAC-SHA256 key `kyuri_vault_pin_v1` in the Android Keystore and the device secret it
 * produces: `HMAC(salt ‖ "kyuri/device/v1")` (design D3, D5).
 *
 * The key is non-exportable, needs no user authentication, and is usable only while the device is unlocked
 * (`setUnlockedDeviceRequired(true)`, design D12; on a device without a secure lock screen the flag has no
 * effect). It is created in StrongBox when the device offers it and in the TEE otherwise.
 *
 * Keystore calls run on `dispatchers.io`. Failures map to typed errors, never a secret:
 * missing or permanently invalidated key to [VaultError.KeyInvalidated], locked device to [VaultError.Locked],
 * any other Keystore failure to [VaultError.Storage] with [StorageProblem.IO].
 *
 * [simulateStrongBoxUnavailable] makes the StrongBox attempt fail as on a device without it, so the fallback
 * path can be tested on any device.
 */
internal class DeviceSecretKey(
    private val dispatchers: VaultDispatchers,
    private val simulateStrongBoxUnavailable: Boolean = false,
) : DeviceSecretProvider {
    /** True when the last [create] had to fall back from StrongBox to the TEE. For tests. */
    @Volatile
    internal var usedTeeFallback: Boolean = false
        private set

    /**
     * Generates the key. Returns [VaultError.AlreadyCreated] if the alias is in use: regenerating it would
     * destroy the secret of an existing vault.
     */
    suspend fun create(): VaultResult<Unit> =
        withContext(dispatchers.io) {
            try {
                if (loadKeyStore().containsAlias(ALIAS)) {
                    VaultResult.Failure(VaultError.AlreadyCreated)
                } else {
                    generateWithStrongBoxFirst()
                    VaultResult.Success(Unit)
                }
            } catch (e: GeneralSecurityException) {
                VaultResult.Failure(classify(e))
            } catch (e: ProviderException) {
                VaultResult.Failure(classify(e))
            }
        }

    override suspend fun compute(salt: ByteArray): VaultResult<ByteArray> =
        withContext(dispatchers.io) {
            try {
                val key = loadKeyStore().getKey(ALIAS, null) as? SecretKey
                if (key == null) {
                    VaultResult.Failure(VaultError.KeyInvalidated)
                } else {
                    VaultResult.Success(hmac(key, salt))
                }
            } catch (e: GeneralSecurityException) {
                VaultResult.Failure(classify(e))
            } catch (e: ProviderException) {
                VaultResult.Failure(classify(e))
            }
        }

    /** Removes the key. Used by tests and, in change 3, by creation rollback. Deleting a missing key succeeds. */
    suspend fun delete(): VaultResult<Unit> =
        withContext(dispatchers.io) {
            try {
                loadKeyStore().deleteEntry(ALIAS)
                VaultResult.Success(Unit)
            } catch (e: GeneralSecurityException) {
                VaultResult.Failure(classify(e))
            } catch (e: ProviderException) {
                VaultResult.Failure(classify(e))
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
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setUnlockedDeviceRequired(true)
            .setIsStrongBoxBacked(strongBox)
            .build()
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, KEYSTORE)
        generator.init(spec)
        generator.generateKey()
    }

    private fun hmac(key: SecretKey, salt: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(key)
        mac.update(salt)
        mac.update(LABEL)
        return mac.doFinal()
    }

    internal companion object {
        const val ALIAS: String = "kyuri_vault_pin_v1"
        const val KEYSTORE: String = "AndroidKeyStore"
        private const val HMAC_ALGORITHM = "HmacSHA256"

        /** Domain separation label of the device secret (design D3). */
        private val LABEL: ByteArray = "kyuri/device/v1".toByteArray(Charsets.US_ASCII)

        private fun loadKeyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

        /**
         * Maps a Keystore failure to a typed error. Walks the cause chain because the platform wraps the
         * reason (for example a refusal for a locked device arrives inside an `InvalidKeyException`).
         */
        internal fun classify(failure: Throwable): VaultError =
            generateSequence(failure) { it.cause }.firstNotNullOfOrNull(::errorFor)
                ?: VaultError.Storage(StorageProblem.IO)

        private fun errorFor(cause: Throwable): VaultError? =
            when (cause) {
                is KeyPermanentlyInvalidatedException, is UnrecoverableKeyException -> VaultError.KeyInvalidated
                is UserNotAuthenticatedException -> VaultError.Locked
                else -> if (isDeviceLockedRefusal(cause)) VaultError.Locked else null
            }

        /**
         * A Keystore refusal because the device is locked. On API 30 the platform reports it as an
         * `InvalidKeyException` caused by the hidden `android.security.KeyStoreException("Device locked")`, which
         * has no public type or code before API 33, so it is recognised by class name and message. The
         * instrumented test locks a real device to keep this check honest on every API level the CI runs.
         */
        private fun isDeviceLockedRefusal(cause: Throwable): Boolean =
            cause.javaClass.simpleName == "KeyStoreException" &&
                cause.message?.contains("Device locked", ignoreCase = true) == true
    }
}
