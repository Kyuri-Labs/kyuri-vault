package com.kyuri.vault.internal

import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.internal.concurrency.VaultClock
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.internal.lockout.LockoutTimer
import com.kyuri.vault.internal.state.VaultStateMachine
import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.policy.SecurityPolicy
import com.kyuri.vault.setup.PinValidation
import com.kyuri.vault.setup.VaultSetup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The phrase the user types to confirm the reset of an unrecoverable vault (`setup.resetUnrecoverable`, design D13).
 * It is compared exactly: no trimming, no case folding, no Unicode normalization. It is not a secret.
 */
internal const val RESET_CONFIRMATION_PHRASE = "BORRAR"

/**
 * Setup behind `KyuriVault.setup`. `validatePin` is real (task 2.3) and `create` follows design D4 and
 * `resetUnrecoverable` design D9.
 *
 * `create` holds the vault [vaultMutex] for its whole run, in this order:
 * 1. load check and state check (`AlreadyCreated` or `InvalidState`);
 * 2. argument checks (weak PIN, mismatch, warning), which create nothing;
 * 3. [VaultCreation]: stale keys, new keys, derivation, `vault.keys`, session, `Unlocked`, with rollback.
 *
 * The PIN is borrowed. `PinInput.useChars` holds a thread-bound lock that cannot span a suspension, so the digits are
 * copied into local `CharArray`s that are zeroed in `finally`; no `String` is ever built. The PIN and its
 * confirmation are validated and compared on those same copies, so a change to the input between the checks and the
 * derivation cannot make them disagree.
 */
@Suppress("LongParameterList") // one collaborator per concern of the setup; each has its own test seam
internal class DefaultVaultSetup(
    private val vaultMutex: Mutex,
    private val ensureLoaded: suspend () -> VaultResult<Unit>,
    private val machine: VaultStateMachine,
    private val policy: SecurityPolicy,
    private val clock: VaultClock,
    private val dispatchers: VaultDispatchers,
    private val sessions: SessionHost,
    private val timer: LockoutTimer,
    private val components: () -> SetupComponents,
) : VaultSetup {
    override fun validatePin(pin: PinInput): PinValidation = PinValidator.validate(pin)

    override suspend fun create(
        pin: PinInput,
        confirmation: PinInput,
        acknowledgedUnrecoverable: Boolean,
    ): VaultResult<Unit> =
        vaultMutex.withLock {
            val loaded = ensureLoaded()
            val unavailable = if (loaded is VaultResult.Failure) loaded else stateFailure()
            unavailable ?: createWithPin(pin, confirmation, acknowledgedUnrecoverable)
        }

    /**
     * Design D9. Under the vault mutex: a failed load retry is `Storage`; any state other than `Unrecoverable` is
     * `InvalidState` (checked before the phrase, so a wrong phrase outside `Unrecoverable` is `InvalidState` and
     * never reveals anything); a phrase that is not exactly [RESET_CONFIRMATION_PHRASE] is `ConfirmationMismatch`.
     * Both refusals delete nothing.
     *
     * A match runs under `NonCancellable`: the wait is cancelled, the session ended and the vault erased in D9 order.
     * If a deletion step reports a failure the outcome depends on what is left:
     * - `vault.keys` and its recovery copy are gone: the state still becomes `NotCreated` and the result is
     *   `Success`, because the next start finds only leftovers and finishes the job (D8 step 1);
     * - either copy remains: the state stays `Unrecoverable` and the result is `Failure(Storage(IO))`, so the user
     *   can retry (a retry erases again, which is idempotent).
     */
    override suspend fun resetUnrecoverable(confirmation: String): VaultResult<Unit> =
        vaultMutex.withLock {
            val loaded = ensureLoaded()
            when {
                loaded is VaultResult.Failure -> loaded
                machine.state.value !is VaultState.Unrecoverable -> VaultResult.Failure(VaultError.InvalidState)
                confirmation != RESET_CONFIRMATION_PHRASE -> VaultResult.Failure(VaultError.ConfirmationMismatch)
                else -> reset()
            }
        }

    private suspend fun reset(): VaultResult<Unit> =
        withContext(NonCancellable) {
            val parts = components()
            timer.cancel()
            sessions.end()
            val erased = parts.eraser.erase()
            if (erased is VaultResult.Success || !keysRemain(parts)) {
                machine.markReset()
                VaultResult.Success(Unit)
            } else {
                VaultResult.Failure(VaultError.Storage(StorageProblem.IO))
            }
        }

    /** A check that fails counts as "remain": the state stays `Unrecoverable` and the user retries. */
    private suspend fun keysRemain(parts: SetupComponents): Boolean =
        try {
            parts.keys.anyFileExists()
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception) {
            true
        }

    private fun stateFailure(): VaultResult.Failure? =
        when (machine.state.value) {
            VaultState.NotCreated -> null
            VaultState.Initializing,
            is VaultState.Unrecoverable,
            -> VaultResult.Failure(VaultError.InvalidState)
            is VaultState.Locked,
            VaultState.Unlocked,
            -> VaultResult.Failure(VaultError.AlreadyCreated)
        }

    private suspend fun createWithPin(
        pin: PinInput,
        confirmation: PinInput,
        acknowledged: Boolean,
    ): VaultResult<Unit> {
        val digits = copyDigits(pin)
        var repeated: CharArray? = null
        try {
            repeated = copyDigits(confirmation)
            val rejected = argumentFailure(digits, repeated, acknowledged)
            return rejected ?: creation().run(digits)
        } finally {
            digits.fill('\u0000')
            repeated?.fill('\u0000')
        }
    }

    private fun creation(): VaultCreation =
        VaultCreation(machine, policy, clock, dispatchers, sessions, components())

    /** Copies the digits out of [input], inside the borrow, so that the copy can be used across suspensions. */
    private fun copyDigits(input: PinInput): CharArray = input.useChars { chars, length -> chars.copyOf(length) }

    private fun argumentFailure(pin: CharArray, confirmation: CharArray, acknowledged: Boolean): VaultResult.Failure? =
        when (val validation = PinValidator.validate(pin, pin.size)) {
            PinValidation.Valid -> null
            PinValidation.Incomplete -> VaultResult.Failure(VaultError.WeakPin(null))
            is PinValidation.Trivial -> VaultResult.Failure(VaultError.WeakPin(validation.reason))
        } ?: when {
            !sameDigits(pin, confirmation) -> VaultResult.Failure(VaultError.PinMismatch)
            !acknowledged -> VaultResult.Failure(VaultError.UnrecoverableNotAcknowledged)
            else -> null
        }

    /** Compares without an early exit, so the time does not reveal the first differing position. */
    private fun sameDigits(a: CharArray, b: CharArray): Boolean {
        var difference = a.size xor b.size
        for (index in 0 until maxOf(a.size, b.size)) {
            val left = if (index < a.size) a[index].code else 0
            val right = if (index < b.size) b[index].code else 0
            difference = difference or (left xor right)
        }
        return difference == 0
    }
}
