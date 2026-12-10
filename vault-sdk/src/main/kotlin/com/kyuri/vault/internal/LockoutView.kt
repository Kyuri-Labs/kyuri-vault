package com.kyuri.vault.internal

import com.kyuri.vault.Lockout
import com.kyuri.vault.internal.keys.KeysFileRecord
import com.kyuri.vault.internal.lockout.LockoutPolicy
import com.kyuri.vault.policy.SecurityPolicy

/**
 * The [Lockout] that `VaultState.Locked` shows for [record], shared by the load and the unlock so that both describe
 * the counter the same way. `null` when no failed attempt is pending and no wait runs (`Locked.lockout` documents
 * it so). [waiting] is whether a wait is active now.
 */
internal fun lockoutOf(
    record: KeysFileRecord,
    waiting: Boolean,
    policy: SecurityPolicy,
    lockoutPolicy: LockoutPolicy,
): Lockout? {
    if (record.failedAttempts == 0 && !waiting) return null
    return Lockout(
        failedAttempts = record.failedAttempts,
        waiting = waiting,
        attemptsBeforeLockout = lockoutPolicy.attemptsBeforeLockout(record.failedAttempts),
        wipeAtAttempt = if (record.wipeAfterFailures) policy.wipeAtAttempt else null,
    )
}
