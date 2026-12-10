package com.kyuri.vault.internal.keystore

import android.os.Build
import android.security.KeyStoreException
import android.security.keystore.KeyPermanentlyInvalidatedException
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import java.security.UnrecoverableKeyException

private const val KEYSTORE_EXCEPTION_CLASS = "android.security.KeyStoreException"
private const val DEVICE_LOCKED_MESSAGE = "Device locked"
private const val MAX_CAUSE_DEPTH = 16

/**
 * Maps a failure raised while using a Keystore key (design D3 and D5). It walks the cause chain, outermost first,
 * because the platform wraps the reason (a refusal for a locked device arrives inside an `InvalidKeyException`).
 * The first recognised cause decides:
 *
 * | Cause | Outcome |
 * |---|---|
 * | `KeyPermanentlyInvalidatedException`, `UnrecoverableKeyException` | `Failure(KeyInvalidated)` |
 * | the Keystore's device-locked refusal, as decided by [isDeviceLocked] | `DeviceLocked` |
 * | anything else, including `UserNotAuthenticatedException` | `Failure(Storage(IO))`, transient |
 *
 * `UserNotAuthenticatedException` is deliberately not the device-locked refusal: these keys need no user
 * authentication, so that exception means something else and must not give an attempt back.
 *
 * [isDeviceLocked] exists only so unit tests can stand in for the platform check (the platform exception cannot be
 * built on the JVM); production always uses [isPlatformDeviceLockedRefusal].
 */
@Suppress("ReturnCount") // one early exit per classification keeps the cause-chain walk readable
internal fun classifyKeystoreFailure(
    failure: Throwable,
    isDeviceLocked: (Throwable) -> Boolean = ::isPlatformDeviceLockedRefusal,
): KeystoreOutcome<Nothing> {
    var cause: Throwable? = failure
    var depth = 0
    while (cause != null && depth < MAX_CAUSE_DEPTH) {
        when {
            cause is KeyPermanentlyInvalidatedException || cause is UnrecoverableKeyException ->
                return KeystoreOutcome.Failure(VaultError.KeyInvalidated)
            isDeviceLocked(cause) -> return KeystoreOutcome.DeviceLocked
        }
        cause = cause.cause
        depth++
    }
    return KeystoreOutcome.Failure(VaultError.Storage(StorageProblem.IO))
}

/**
 * True only for the Keystore's refusal of a key because the device is locked.
 *
 * The platform has no dedicated public constant for it. Measured on a real locked emulator:
 * - API 30: hidden `android.security.KeyStoreException`, message `Device locked`, no error code;
 * - API 36: public `android.security.KeyStoreException`, message `Device locked (internal Keystore code: -72 ...)`,
 *   `numericErrorCode == ERROR_USER_AUTHENTICATION_REQUIRED` (2), which keystore2 also uses for other causes.
 *
 * The code alone is therefore not enough, and the internal code (-72) is not public. The refusal is recognised by
 * the exact exception class and the message (`Device locked`, alone or followed by ` (`); from API 33 the numeric
 * code must also be `ERROR_USER_AUTHENTICATION_REQUIRED`. Requiring every condition errs on the safe side: a
 * platform that words it differently only means the attempt stays counted, never a free attempt.
 */
internal fun isPlatformDeviceLockedRefusal(cause: Throwable): Boolean =
    cause.javaClass.name == KEYSTORE_EXCEPTION_CLASS &&
        isDeviceLockedMessage(cause.message) &&
        hasUserAuthenticationRequiredCode(cause)

internal fun isDeviceLockedMessage(message: String?): Boolean =
    message != null && (message == DEVICE_LOCKED_MESSAGE || message.startsWith("$DEVICE_LOCKED_MESSAGE ("))

private fun hasUserAuthenticationRequiredCode(cause: Throwable): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        (cause as KeyStoreException).numericErrorCode == KeyStoreException.ERROR_USER_AUTHENTICATION_REQUIRED
    } else {
        true
    }
