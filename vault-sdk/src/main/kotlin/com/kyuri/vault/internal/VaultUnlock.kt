package com.kyuri.vault.internal

import com.kyuri.vault.StorageProblem
import com.kyuri.vault.UnrecoverableReason
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.internal.keys.KeysFileCodec
import com.kyuri.vault.internal.keys.KeysFileLimits
import com.kyuri.vault.internal.keys.KeysFileRecord
import com.kyuri.vault.internal.lockout.LockoutPolicy
import com.kyuri.vault.internal.lockout.LockoutTimer
import com.kyuri.vault.internal.state.VaultStateMachine
import com.kyuri.vault.policy.SecurityPolicy
import com.kyuri.vault.session.UnlockResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Steps 3 to 6 of design D5 for a complete PIN, with the state `Locked` and no wait running. The caller holds the
 * vault `Mutex` and has copied the digits (see [DefaultVaultSession]).
 *
 * 1. The counter `failedAttempts + 1` is written durably, with its MAC, before anything is checked. A write that
 *    fails ends the call with that failure and nothing is verified.
 * 2. The KEK is derived with the parameters recorded in `vault.keys`, never the policy's. Only the Keystore's
 *    device-locked refusal (`Failure(Locked)` from `KeyHierarchy.deriveKek`, which documents and tests that it is
 *    the only source of `Locked`) gives the attempt back. Every other failure, an unexpected exception and
 *    cancellation leave the attempt counted.
 * 3. Only a GCM `IntegrityFailure` from the unwrap is a wrong PIN and counts toward the lockout and the wipe.
 *    Any other unwrap failure is returned as is and never wipes.
 * 4. On success the counter returns to 0 and the session starts if the epoch did not change meanwhile.
 *
 * The KEK and the Vault Key live in [Material] and are zeroed in `finally`; the Vault Key is released only when the
 * session takes it. Whatever happens after the counter write, the `Locked` state is refreshed from the stored
 * counter in `finally`, so the screen never shows a stale count.
 */
@Suppress("LongParameterList") // one collaborator per concern of the unlock; each has its own test seam
internal class VaultUnlock(
    private val machine: VaultStateMachine,
    private val policy: SecurityPolicy,
    private val dispatchers: VaultDispatchers,
    private val sessions: SessionHost,
    private val timer: LockoutTimer,
    private val parts: SetupComponents,
) {
    private val lockoutPolicy = LockoutPolicy(policy)
    private val maxLockoutWaitMs = KeysFileLimits.from(policy).maxLockoutWaitMs

    /** [pin] is the caller's copy of the digits; it is read and never kept, and the caller zeroes it. */
    suspend fun run(pin: CharArray): UnlockResult {
        val epoch = sessions.epoch
        val material = Material()
        return try {
            attempt(pin, epoch, material)
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception) {
            // The attempt stays counted; the message is not inspected or logged, it could carry anything.
            UnlockResult.Failure(VaultError.Storage(StorageProblem.IO))
        } finally {
            material.zero()
            publishLockout()
        }
    }

    private suspend fun attempt(pin: CharArray, epoch: Long, material: Material): UnlockResult =
        when (val counting = countAttempt()) {
            is Counting.Failed -> counting.result
            is Counting.Counted -> verify(pin, counting, epoch, material)
        }

    /** Steps 4 to 6 for an attempt that is already counted. */
    private suspend fun verify(
        pin: CharArray,
        counted: Counting.Counted,
        epoch: Long,
        material: Material,
    ): UnlockResult {
        val kek =
            when (val derived = parts.hierarchy.deriveKek(pin, counted.record.kdfSalt, counted.record.kdf)) {
                is VaultResult.Failure -> return derivationFailure(derived.error, counted)
                is VaultResult.Success -> derived.value.also { material.kek = it }
            }
        // AES-GCM over 61 bytes is cheap, but CPU work stays on `default`. The key is stored the moment it exists, so
        // a cancellation that arrives while withContext returns still finds it in `material`.
        val unwrapped =
            withContext(dispatchers.default) {
                parts.wrapper.unwrap(kek, counted.record.vkWrappedByPin).also {
                    if (it is VaultResult.Success) material.vaultKey = it.value
                }
            }
        return when (unwrapped) {
            is VaultResult.Success -> succeed(epoch, material)
            // Only a failed GCM tag is a wrong PIN; any other failure is not evidence about the PIN.
            is VaultResult.Failure ->
                if (unwrapped.error == VaultError.IntegrityFailure) {
                    wrongPin(counted)
                } else {
                    UnlockResult.Failure(unwrapped.error)
                }
        }
    }

    // --- Step 3: the counter ---

    /**
     * Writes `failedAttempts + 1` before any check. The pre-update record is captured inside the transform, so the
     * salt, KDF parameters and wrapped key come from the very record that was counted.
     */
    private suspend fun countAttempt(): Counting {
        var before: KeysFileRecord? = null
        val written =
            parts.holder.update { current ->
                before = current
                current.copy(failedAttempts = minOf(current.failedAttempts + 1, KeysFileCodec.MAX_FAILED_ATTEMPTS))
            }
        val record = before
        return when {
            written is VaultResult.Failure && written.error == VaultError.KeyInvalidated ->
                Counting.Failed(unrecoverable(UnrecoverableReason.ATTEMPTS_MAC_UNVERIFIABLE))
            written is VaultResult.Failure -> Counting.Failed(UnlockResult.Failure(written.error))
            record == null -> Counting.Failed(UnlockResult.Failure(VaultError.Storage(StorageProblem.IO)))
            else -> Counting.Counted(
                record = record,
                previous = record.failedAttempts,
                count = minOf(record.failedAttempts + 1, KeysFileCodec.MAX_FAILED_ATTEMPTS),
            )
        }
    }

    // --- Step 4: the derivation failed ---

    private suspend fun derivationFailure(error: VaultError, counted: Counting.Counted): UnlockResult =
        when (error) {
            VaultError.Locked -> {
                // The Keystore refused because the device is locked: no PIN was checked, so the attempt is given
                // back. If this write fails the attempt stays counted, which is the conservative side.
                withContext(NonCancellable) {
                    parts.holder.update { it.copy(failedAttempts = counted.previous) }
                }
                UnlockResult.Failure(VaultError.Locked)
            }
            VaultError.KeyInvalidated -> unrecoverable(UnrecoverableReason.KEY_INVALIDATED)
            // InsufficientMemory, Storage, ...: the attempt stays counted.
            else -> UnlockResult.Failure(error)
        }

    /** No PIN can open this vault: stop the wait, drop the record and move to `Unrecoverable(reason)`. */
    private suspend fun unrecoverable(reason: UnrecoverableReason): UnlockResult =
        withContext(NonCancellable) {
            timer.cancel()
            sessions.end()
            parts.holder.clear()
            machine.markUnrecoverableFromLocked(reason)
            UnlockResult.Failure(VaultError.KeyInvalidated)
        }

    // --- Step 5: a wrong PIN ---

    private suspend fun wrongPin(counted: Counting.Counted): UnlockResult {
        val count = counted.count
        val wipeOn = counted.record.wipeAfterFailures
        return if (wipeOn && count >= policy.wipeAtAttempt) {
            wipe()
        } else {
            lockoutAfter(count, if (wipeOn) policy.wipeAtAttempt - count else null)
        }
    }

    /**
     * No wait: the free attempts left. A wait starts: the step and the wait are persisted in one write, then the wait
     * runs. If the write fails the wait still runs in memory (never shorter), and the timer's own first checkpoint
     * tries again. Not cancellable once the failure that earns the wait was counted.
     */
    private suspend fun lockoutAfter(count: Int, attemptsBeforeWipe: Int?): UnlockResult {
        val decision = lockoutPolicy.onFailure(count)
        val wait = decision.wait
        if (wait == null) return UnlockResult.WrongPin(lockoutPolicy.attemptsBeforeLockout(count), attemptsBeforeWipe)
        withContext(NonCancellable) {
            val remainingMs = minOf(wait.inWholeMilliseconds, maxLockoutWaitMs)
            parts.holder.update { it.copy(lockoutStep = decision.step, lockoutRemainingMs = remainingMs) }
            timer.start(wait)
        }
        return UnlockResult.WrongPin(attemptsBeforeLockout = 0, attemptsBeforeWipe = attemptsBeforeWipe)
    }

    /**
     * The wipe of design D9, not cancellable once started: wait, session, then files and keys. If a deletion step
     * fails the result is still `VaultWiped`: `vault.keys` is the first thing deleted, so the next start finds a
     * leftover (database or key without `vault.keys`) and finishes the cleanup, ending in `NotCreated`.
     */
    private suspend fun wipe(): UnlockResult =
        withContext(NonCancellable) {
            timer.cancel()
            sessions.end()
            parts.eraser.erase()
            machine.markWiped()
            UnlockResult.VaultWiped
        }

    // --- Step 6: a correct PIN ---

    private suspend fun succeed(epoch: Long, material: Material): UnlockResult {
        // The user proved the PIN. If this write fails the unlock still succeeds; the stored counter then stays at
        // its counted value until the next success or lock, which is only ever the stricter side.
        parts.holder.update { it.copy(failedAttempts = 0, lockoutStep = 0, lockoutRemainingMs = 0) }
        val vaultKey = checkNotNull(material.vaultKey)
        val started = sessions.startIfUnchanged(epoch, vaultKey) { machine.markUnlocked() }
        if (!started) return UnlockResult.Failure(VaultError.Locked)
        material.releaseVaultKey()
        return UnlockResult.Success
    }

    /** Shows the stored counter in `Locked`; a no-op in any other state or when the record was dropped. */
    private fun publishLockout() {
        val record = parts.holder.current ?: return
        machine.updateLockout(lockoutOf(record, timer.isWaiting, policy, lockoutPolicy))
    }

    private sealed interface Counting {
        class Failed(val result: UnlockResult) : Counting

        /** [record] is the record before the increment; [previous] and [count] are the counter around it. */
        class Counted(val record: KeysFileRecord, val previous: Int, val count: Int) : Counting
    }

    /** The KEK and the Vault Key of one attempt, so that one `finally` zeroes whatever exists. */
    private class Material {
        var kek: ByteArray? = null
        var vaultKey: ByteArray? = null

        /** The session took the Vault Key; it is no longer zeroed here. */
        fun releaseVaultKey() {
            vaultKey = null
        }

        fun zero() {
            kek?.fill(0)
            vaultKey?.fill(0)
        }
    }
}
