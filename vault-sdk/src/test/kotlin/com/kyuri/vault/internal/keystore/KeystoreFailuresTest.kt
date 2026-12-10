package com.kyuri.vault.internal.keystore

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.StrongBoxUnavailableException
import android.security.keystore.UserNotAuthenticatedException
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.InvalidKeyException
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException

/**
 * Classification of Keystore failures (design D5). The platform's device-locked exception cannot be built on the
 * JVM, so a marker exception and a fake predicate stand in for it; the real check runs on a locked emulator in
 * `KeystoreHmacKeyInstrumentedTest`.
 */
class KeystoreFailuresTest {
    private class LockedMarker : Exception("marker")

    private val io = KeystoreOutcome.Failure(VaultError.Storage(StorageProblem.IO))
    private val invalidated = KeystoreOutcome.Failure(VaultError.KeyInvalidated)

    private fun classify(failure: Throwable) = classifyKeystoreFailure(failure) { false }

    private fun classifyWithMarker(failure: Throwable) = classifyKeystoreFailure(failure) { it is LockedMarker }

    @Test
    fun `a permanently invalidated key is KeyInvalidated`() {
        assertEquals(invalidated, classify(KeyPermanentlyInvalidatedException()))
    }

    @Test
    fun `an unrecoverable key is KeyInvalidated`() {
        assertEquals(invalidated, classify(UnrecoverableKeyException("x")))
    }

    @Test
    fun `UserNotAuthenticatedException is not the device-locked refusal and maps to Storage IO`() {
        assertEquals(io, classify(UserNotAuthenticatedException()))
        // Even with a predicate that accepts everything but the marker, this exception stays a plain failure.
        assertEquals(io, classifyWithMarker(UserNotAuthenticatedException("Key user not authenticated")))
    }

    @Test
    fun `a wrapped UserNotAuthenticatedException still maps to Storage IO`() {
        val failure = InvalidKeyException("Keystore operation failed", UserNotAuthenticatedException())
        assertEquals(io, classifyWithMarker(failure))
    }

    @Test
    fun `other Keystore and provider failures map to Storage IO`() {
        assertEquals(io, classify(InvalidKeyException("Keystore operation failed")))
        assertEquals(io, classify(KeyStoreException("x")))
        assertEquals(io, classify(ProviderException("x")))
        assertEquals(io, classify(StrongBoxUnavailableException("x")))
        assertEquals(io, classify(IllegalStateException("x")))
        assertEquals(io, classify(RuntimeException()))
    }

    @Test
    fun `the device-locked refusal is DeviceLocked, directly or wrapped`() {
        assertEquals(KeystoreOutcome.DeviceLocked, classifyWithMarker(LockedMarker()))
        assertEquals(KeystoreOutcome.DeviceLocked, classifyWithMarker(InvalidKeyException("outer", LockedMarker())))
        val deep = InvalidKeyException("a", ProviderException("b", InvalidKeyException("c", LockedMarker())))
        assertEquals(KeystoreOutcome.DeviceLocked, classifyWithMarker(deep))
    }

    @Test
    fun `without the platform refusal in the chain nothing is DeviceLocked`() {
        assertEquals(io, classify(InvalidKeyException("Keystore operation failed", LockedMarker())))
    }

    @Test
    fun `an invalidated key deeper in the chain wins over a plain wrapper`() {
        val failure = InvalidKeyException("outer", KeyPermanentlyInvalidatedException())
        assertEquals(invalidated, classifyWithMarker(failure))
    }

    @Test
    fun `the outermost recognised cause decides when two are present`() {
        val lockedOverInvalidated =
            InvalidKeyException("outer", LockedMarker().also { it.initCause(KeyPermanentlyInvalidatedException()) })
        assertEquals(KeystoreOutcome.DeviceLocked, classifyWithMarker(lockedOverInvalidated))
    }

    @Test
    fun `a cause cycle terminates`() {
        val a = ProviderException("a")
        val b = ProviderException("b")
        a.initCause(b)
        b.initCause(a)
        assertEquals(io, classify(a))
    }

    @Test
    fun `the platform check rejects every exception that is not the platform KeyStoreException`() {
        assertFalse(isPlatformDeviceLockedRefusal(RuntimeException("Device locked")))
        assertFalse(isPlatformDeviceLockedRefusal(InvalidKeyException("Device locked")))
        assertFalse(isPlatformDeviceLockedRefusal(UserNotAuthenticatedException("Device locked")))
        assertFalse(isPlatformDeviceLockedRefusal(KeyStoreException("Device locked")))
    }

    @Test
    fun `the device-locked message is matched exactly`() {
        assertTrue(isDeviceLockedMessage("Device locked"))
        assertTrue(isDeviceLockedMessage("Device locked (internal Keystore code: -72 message: x)"))
        assertFalse(isDeviceLockedMessage(null))
        assertFalse(isDeviceLockedMessage(""))
        assertFalse(isDeviceLockedMessage("device locked"))
        assertFalse(isDeviceLockedMessage("Device lockedX"))
        assertFalse(isDeviceLockedMessage("The Device locked"))
        assertFalse(isDeviceLockedMessage("Key user not authenticated"))
        assertFalse(isDeviceLockedMessage("Key requires user authentication"))
    }

    @Test
    fun `an outcome converts to the public result and never prints its value`() {
        assertEquals(VaultResult.Success(3), KeystoreOutcome.Success(3).toVaultResult())
        assertEquals(VaultResult.Failure(VaultError.Locked), KeystoreOutcome.DeviceLocked.toVaultResult())
        assertEquals(VaultResult.Failure(VaultError.KeyInvalidated), invalidated.toVaultResult())
        assertEquals("Success(***)", KeystoreOutcome.Success(byteArrayOf(1, 2, 3)).toString())
    }
}
