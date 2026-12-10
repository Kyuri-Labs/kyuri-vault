package com.kyuri.vault.internal.keys

import com.kyuri.vault.policy.AutoLockTimeout
import com.kyuri.vault.policy.ClipboardTimeout
import com.kyuri.vault.policy.KdfParams
import com.kyuri.vault.policy.SecurityPolicy
import kotlin.time.Duration

/**
 * The content of `vault.keys` (design D2, `oss-local-database.md` §2.1). It holds no secret: the salt and the
 * wrapped Vault Keys are useless without the PIN and the Keystore, and the MAC is public by nature. Even so,
 * [toString] shows nothing.
 *
 * This is a plain class, not a `data class`, so the generated `copy` and `equals` cannot alias or compare arrays by
 * reference. Every array is copied in and the arrays it exposes must be treated as read-only.
 *
 * Whether the values are acceptable is decided in one place, [KeysFileCodec.isValid]; the constructor accepts
 * anything so that building a record can never throw.
 */
@Suppress("LongParameterList") // one parameter per field of the fixed vault.keys record (design D2)
internal class KeysFileRecord(
    kdfSalt: ByteArray,
    val kdf: KdfParams,
    vkWrappedByPin: ByteArray,
    vkWrappedByBiometric: ByteArray?,
    val failedAttempts: Int,
    val lockoutRemainingMs: Long,
    val lockoutStep: Int,
    val wipeAfterFailures: Boolean,
    val autoLock: AutoLockTimeout,
    val clipboardTimeout: ClipboardTimeout,
    val createdAtMs: Long,
    attemptsMac: ByteArray,
) {
    /** Random 16-byte salt of this vault; also binds the attempts MAC to this vault. */
    val kdfSalt: ByteArray = kdfSalt.copyOf()

    /** The Vault Key wrapped by the KEK: `0x01 ‖ IV ‖ ciphertext ‖ tag`, 61 bytes. */
    val vkWrappedByPin: ByteArray = vkWrappedByPin.copyOf()

    /** The Vault Key wrapped by the biometric key, or `null` while biometrics are off. */
    val vkWrappedByBiometric: ByteArray? = vkWrappedByBiometric?.copyOf()

    /** HMAC-SHA256 over the attempts fields, 32 bytes (see [KeysFileCodec.macInput]). */
    val attemptsMac: ByteArray = attemptsMac.copyOf()

    /** A copy with the given fields replaced. Arrays are copied, never shared. */
    @Suppress("LongParameterList") // one parameter per field of the fixed vault.keys record (design D2)
    fun copy(
        kdf: KdfParams = this.kdf,
        vkWrappedByPin: ByteArray = this.vkWrappedByPin,
        vkWrappedByBiometric: ByteArray? = this.vkWrappedByBiometric,
        failedAttempts: Int = this.failedAttempts,
        lockoutRemainingMs: Long = this.lockoutRemainingMs,
        lockoutStep: Int = this.lockoutStep,
        wipeAfterFailures: Boolean = this.wipeAfterFailures,
        autoLock: AutoLockTimeout = this.autoLock,
        clipboardTimeout: ClipboardTimeout = this.clipboardTimeout,
        createdAtMs: Long = this.createdAtMs,
        attemptsMac: ByteArray = this.attemptsMac,
    ): KeysFileRecord =
        KeysFileRecord(
            kdfSalt = kdfSalt,
            kdf = kdf,
            vkWrappedByPin = vkWrappedByPin,
            vkWrappedByBiometric = vkWrappedByBiometric,
            failedAttempts = failedAttempts,
            lockoutRemainingMs = lockoutRemainingMs,
            lockoutStep = lockoutStep,
            wipeAfterFailures = wipeAfterFailures,
            autoLock = autoLock,
            clipboardTimeout = clipboardTimeout,
            createdAtMs = createdAtMs,
            attemptsMac = attemptsMac,
        )

    override fun equals(other: Any?): Boolean =
        this === other ||
            (
                other is KeysFileRecord &&
                    kdfSalt.contentEquals(other.kdfSalt) &&
                    kdf == other.kdf &&
                    vkWrappedByPin.contentEquals(other.vkWrappedByPin) &&
                    vkWrappedByBiometric.contentEqualsNullable(other.vkWrappedByBiometric) &&
                    failedAttempts == other.failedAttempts &&
                    lockoutRemainingMs == other.lockoutRemainingMs &&
                    lockoutStep == other.lockoutStep &&
                    wipeAfterFailures == other.wipeAfterFailures &&
                    autoLock == other.autoLock &&
                    clipboardTimeout == other.clipboardTimeout &&
                    createdAtMs == other.createdAtMs &&
                    attemptsMac.contentEquals(other.attemptsMac)
                )

    override fun hashCode(): Int {
        var result = kdfSalt.contentHashCode()
        result = HASH_PRIME * result + kdf.hashCode()
        result = HASH_PRIME * result + vkWrappedByPin.contentHashCode()
        result = HASH_PRIME * result + (vkWrappedByBiometric?.contentHashCode() ?: 0)
        result = HASH_PRIME * result + failedAttempts
        result = HASH_PRIME * result + lockoutRemainingMs.hashCode()
        result = HASH_PRIME * result + lockoutStep
        result = HASH_PRIME * result + wipeAfterFailures.hashCode()
        result = HASH_PRIME * result + autoLock.hashCode()
        result = HASH_PRIME * result + clipboardTimeout.hashCode()
        result = HASH_PRIME * result + createdAtMs.hashCode()
        result = HASH_PRIME * result + attemptsMac.contentHashCode()
        return result
    }

    /** Always `KeysFileRecord(***)`. */
    override fun toString(): String = "KeysFileRecord(***)"

    private fun ByteArray?.contentEqualsNullable(other: ByteArray?): Boolean =
        if (this == null || other == null) this == null && other == null else this.contentEquals(other)

    private companion object {
        const val HASH_PRIME = 31
    }
}

/**
 * Policy-dependent bounds the parser applies to `vault.keys`: a wait or a step outside them is a damaged or
 * tampered file.
 *
 * @property stepCount number of entries of the lockout schedule; a valid step is `0 until stepCount`.
 * @property maxLockoutWaitMs the longest wait of the schedule; a stored remaining wait never exceeds it.
 */
internal class KeysFileLimits(val stepCount: Int, val maxLockoutWaitMs: Long) {
    companion object {
        /** The limits of [policy]'s lockout schedule. */
        fun from(policy: SecurityPolicy): KeysFileLimits {
            val longest: Duration = policy.lockoutSchedule.max()
            return KeysFileLimits(policy.lockoutSchedule.size, longest.inWholeMilliseconds)
        }
    }
}
