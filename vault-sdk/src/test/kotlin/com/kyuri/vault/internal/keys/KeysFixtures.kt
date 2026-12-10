package com.kyuri.vault.internal.keys

import com.kyuri.vault.policy.AutoLockTimeout
import com.kyuri.vault.policy.ClipboardTimeout
import com.kyuri.vault.policy.KdfParams
import com.kyuri.vault.policy.SecurityPolicy

internal val testLimits: KeysFileLimits = KeysFileLimits.from(SecurityPolicy.DEFAULT)

/** A valid record with recognisable bytes in every array; [biometric] adds a wrapped biometric key. */
internal fun sampleRecord(biometric: Boolean = false): KeysFileRecord =
    KeysFileRecord(
        kdfSalt = ByteArray(16) { (it + 1).toByte() },
        kdf = KdfParams(memoryKiB = 65_536, iterations = 3, parallelism = 1),
        vkWrappedByPin = ByteArray(61) { (0x40 + it).toByte() },
        vkWrappedByBiometric = if (biometric) ByteArray(61) { (0x80 + it).toByte() } else null,
        failedAttempts = 7,
        lockoutRemainingMs = 120_000,
        lockoutStep = 2,
        wipeAfterFailures = true,
        autoLock = AutoLockTimeout.MINUTES_5,
        clipboardTimeout = ClipboardTimeout.SECONDS_60,
        createdAtMs = 1_700_000_000_123,
        attemptsMac = ByteArray(32) { (0xA0 + it).toByte() },
    )
