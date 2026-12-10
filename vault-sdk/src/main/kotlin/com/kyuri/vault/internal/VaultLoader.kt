package com.kyuri.vault.internal

import com.kyuri.vault.Lockout
import com.kyuri.vault.UnrecoverableReason
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.keys.AttemptsMac
import com.kyuri.vault.internal.keys.KeysFileLoad
import com.kyuri.vault.internal.keys.KeysFileRecord
import com.kyuri.vault.internal.keys.KeysRecordHolder
import com.kyuri.vault.internal.keys.KeysStorage
import com.kyuri.vault.internal.keystore.KeystoreKey
import com.kyuri.vault.internal.keystore.KeystoreOutcome
import com.kyuri.vault.internal.lockout.CheckpointResult
import com.kyuri.vault.internal.lockout.LockoutPolicy
import com.kyuri.vault.internal.lockout.LockoutTimer
import com.kyuri.vault.internal.state.VaultStateMachine
import com.kyuri.vault.internal.storage.VaultFiles
import com.kyuri.vault.policy.SecurityPolicy

/** Whether a load produced a final answer. */
internal enum class LoadStatus {
    /** The state reflects what is on the device. */
    RESOLVED,

    /** A transient Keystore or I/O error: the state is `Locked`, the load must be repeated, nothing was destroyed. */
    NEEDS_RELOAD,
}

/**
 * Resolves the vault state from the device (design D8, `oss-local-database.md` §2.1): reads `vault.keys`, checks the
 * Keystore keys, verifies the attempts MAC, resumes or imposes a lockout wait, and moves the state machine out of
 * `Initializing` (or, on a retry, out of a `Locked` that only stands for a transient error).
 *
 * The caller holds the vault `Mutex`. Nothing is ever deleted except the leftovers of an interrupted wipe, which are
 * recognised only when `vault.keys` and its recovery copy are both absent.
 */
@Suppress("LongParameterList") // one collaborator per concern of the load; each has its own test seam
internal class VaultLoader(
    private val keys: KeysStorage,
    private val files: VaultFiles,
    private val pinKey: KeystoreKey,
    private val attemptsKey: KeystoreKey,
    private val eraser: VaultEraser,
    private val attemptsMac: AttemptsMac,
    private val holder: KeysRecordHolder,
    private val timer: LockoutTimer,
    private val machine: VaultStateMachine,
    private val policy: SecurityPolicy,
) {
    private val lockoutPolicy = LockoutPolicy(policy)

    /** Reads the device and updates the state. Exceptions propagate; the caller treats them as transient. */
    suspend fun load(): LoadStatus =
        when (val found = read()) {
            Found.NoVault -> {
                timer.cancel()
                holder.clear()
                machine.markNotCreated() || machine.markWiped()
                LoadStatus.RESOLVED
            }
            is Found.Unrecoverable -> {
                timer.cancel()
                holder.clear()
                machine.resolveUnrecoverable(found.reason) || machine.markUnrecoverableFromLocked(found.reason)
                LoadStatus.RESOLVED
            }
            Found.Transient -> {
                machine.resolveLocked(null)
                LoadStatus.NEEDS_RELOAD
            }
            is Found.Vault -> resume(found)
        }

    private suspend fun resume(found: Found.Vault): LoadStatus {
        timer.cancel()
        holder.adopt(found.record)
        var status = LoadStatus.RESOLVED
        if (found.tampered) {
            // The first checkpoint of the wait writes the adjusted record; if it fails the wait still runs in memory
            // and the next operation retries the load, which finds the tampering again and re-imposes the wait.
            if (timer.start(lockoutPolicy.maximumWait) == CheckpointResult.FAILED) status = LoadStatus.NEEDS_RELOAD
        } else {
            timer.resume(found.record.lockoutRemainingMs)
        }
        val lockout = lockoutOf(found.record)
        machine.resolveLocked(lockout) || machine.updateLockout(lockout)
        return status
    }

    private fun lockoutOf(record: KeysFileRecord): Lockout? =
        lockoutOf(record, timer.isWaiting, policy, lockoutPolicy)

    private suspend fun read(): Found {
        if (!keys.anyFileExists()) return cleanLeftovers()
        return when (val loaded = keys.read()) {
            KeysFileLoad.Absent -> cleanLeftovers()
            KeysFileLoad.Unreadable -> Found.Unrecoverable(UnrecoverableReason.KEYS_FILE_CORRUPTED)
            KeysFileLoad.IoFailure -> Found.Transient
            is KeysFileLoad.Valid -> check(loaded.record)
        }
    }

    /** No `vault.keys` and no recovery copy: delete what an interrupted wipe left behind, then there is no vault. */
    private suspend fun cleanLeftovers(): Found {
        val pinExists = pinKey.exists()
        val attemptsExists = attemptsKey.exists()
        if (pinExists !is VaultResult.Success || attemptsExists !is VaultResult.Success) return Found.Transient
        val leftovers = files.databaseExists() || pinExists.value || attemptsExists.value
        return if (leftovers && eraser.erase() is VaultResult.Failure) Found.Transient else Found.NoVault
    }

    private suspend fun check(record: KeysFileRecord): Found =
        when (val pin = pinKey.exists()) {
            is VaultResult.Failure -> Found.Transient
            is VaultResult.Success ->
                if (pin.value) verifyMac(record) else Found.Unrecoverable(UnrecoverableReason.KEY_INVALIDATED)
        }

    private suspend fun verifyMac(record: KeysFileRecord): Found =
        when (val verified = attemptsMac.verify(record)) {
            is KeystoreOutcome.Success ->
                Found.Vault(if (verified.value) record else maximumWaitRecord(record), tampered = !verified.value)
            KeystoreOutcome.DeviceLocked -> Found.Transient
            is KeystoreOutcome.Failure ->
                if (verified.error == VaultError.KeyInvalidated) {
                    Found.Unrecoverable(UnrecoverableReason.ATTEMPTS_MAC_UNVERIFIABLE)
                } else {
                    Found.Transient
                }
        }

    /**
     * The record for a file whose MAC did not match: maximum step and wait, the counter raised to the value that
     * keeps the next failure at the maximum step, and the settings back at the policy defaults. `wipeAfterFailures`
     * is kept as stored. The MAC is sealed when the wait's first checkpoint is written.
     */
    private fun maximumWaitRecord(record: KeysFileRecord): KeysFileRecord =
        record.copy(
            failedAttempts = maxOf(record.failedAttempts, policy.freeAttempts + lockoutPolicy.maximumStep),
            lockoutRemainingMs = lockoutPolicy.maximumWait.inWholeMilliseconds,
            lockoutStep = lockoutPolicy.maximumStep,
            autoLock = policy.defaultAutoLock,
            clipboardTimeout = policy.defaultClipboardTimeout,
        )

    private sealed interface Found {
        data object NoVault : Found

        data object Transient : Found

        class Unrecoverable(val reason: UnrecoverableReason) : Found

        class Vault(val record: KeysFileRecord, val tampered: Boolean) : Found
    }
}
