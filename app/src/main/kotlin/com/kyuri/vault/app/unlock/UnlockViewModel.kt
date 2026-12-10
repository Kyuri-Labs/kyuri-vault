package com.kyuri.vault.app.unlock

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultState
import com.kyuri.vault.keypad.KeypadMode
import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.keypad.PinKeypad
import com.kyuri.vault.session.UnlockResult
import com.kyuri.vault.session.VaultSession
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val MILLIS_PER_SECOND = 1_000L

/**
 * State and glue of the unlock screen (design D5, D6, D13). The SDK owns every rule: the attempt counting, the
 * wait and its countdown. This class only owns the [PinInput], the keypad layout and what to show.
 *
 * Lockout. The visible wait comes from `session.lockoutCountdown`, the SDK flow that ticks once per second; the
 * ViewModel has no clock. A non-null value disables the keypad; the value going back to `null` ends the wait and
 * builds a new layout.
 *
 * New layout. Built on [onAppear] (first show and every return from the background), after every failed attempt,
 * and when a wait ends.
 *
 * [PinInput] lifecycle: one open input while the keypad is usable. It is replaced (closed, then a new one) after
 * every failed attempt and closed on every other exit path: success, a wipe, the vault leaving `Locked` (the root
 * replaces the stack) and [onCleared], which also cancels a running unlock. A result that arrives after its input
 * was closed or replaced is ignored.
 *
 * On success the ViewModel does not navigate: the state becomes `Unlocked` and the root replaces the stack.
 */
// One handler per UI event plus the private steps they share; splitting would only scatter the flow.
@Suppress("TooManyFunctions")
@HiltViewModel
internal class UnlockViewModel @Inject constructor(
    private val session: VaultSession,
    private val keypad: PinKeypad,
    vaultState: @JvmSuppressWildcards StateFlow<VaultState>,
) : ViewModel() {
    private val _state = MutableStateFlow(UnlockUiState())
    val state: StateFlow<UnlockUiState> = _state.asStateFlow()

    private var input: PinInput? = null
    private var fixedKeypad = false
    private var locked = vaultState.value is VaultState.Locked
    private var failedAttempts = 0
    private var countdown: Duration? = null

    init {
        viewModelScope.launch { vaultState.collect(::onVaultState) }
        viewModelScope.launch { session.lockoutCountdown.collect(::onCountdown) }
    }

    /**
     * Called whenever the unlock screen appears: first show and every return from the background. Starts from an
     * empty input and a new layout. [touchExploration] is the TalkBack state read by the UI.
     */
    fun onAppear(touchExploration: Boolean) {
        fixedKeypad = touchExploration
        if (!locked) return
        if (_state.value.busy) {
            _state.update { it.copy(fixedKeypad = touchExploration) }
            return
        }
        ensureInput().clear()
        _state.update { it.copy(digits = newDigits(), enteredCount = 0, fixedKeypad = touchExploration) }
    }

    /** TalkBack (touch exploration) changed; it selects the fixed keypad order. */
    fun onTouchExploration(enabled: Boolean) {
        if (fixedKeypad == enabled) return
        fixedKeypad = enabled
        val hasLayout = _state.value.digits.isNotEmpty()
        _state.update { it.copy(fixedKeypad = enabled, digits = if (hasLayout) newDigits() else emptyList()) }
    }

    fun onDigit(digit: Int) {
        val current = usableInput() ?: return
        current.append(digit)
        _state.update { it.copy(enteredCount = current.length, error = null, waitEnded = false) }
    }

    fun onDelete() {
        val current = usableInput() ?: return
        current.removeLast()
        _state.update { it.copy(enteredCount = current.length) }
    }

    /** The check key. A no-op until the PIN is complete, while a wait runs, and while a check is running. */
    fun onConfirm() {
        val submitted = usableInput() ?: return
        if (!submitted.isComplete) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch { handle(submitted, session.unlockWithPin(submitted)) }
    }

    private fun handle(submitted: PinInput, result: UnlockResult) {
        // The vault left `Locked` or the screen restarted while the SDK was checking: nothing to show.
        if (input !== submitted) return
        when (result) {
            // Stay busy: the state flow moves to `Unlocked` / `NotCreated` and the root replaces the stack.
            UnlockResult.Success, UnlockResult.VaultWiped -> closeInput()
            is UnlockResult.WrongPin -> retry(wrongPin(result.attemptsBeforeLockout))
            // The countdown flow already carries the wait; only the input is replaced.
            is UnlockResult.LockedOut -> retry(null)
            is UnlockResult.Failure -> retry(errorFor(result.error))
        }
    }

    // With no free attempt left the SDK has already started the wait and the lockout view replaces the chip.
    private fun wrongPin(attemptsLeft: Int): UnlockError? =
        if (attemptsLeft == 0 && countdown != null) null else UnlockError.WrongPin(attemptsLeft)

    private fun errorFor(error: VaultError): UnlockError? =
        when (error) {
            VaultError.Locked -> UnlockError.DeviceLocked
            VaultError.InsufficientMemory -> UnlockError.OutOfMemory
            // The state machine moves the app (`Unrecoverable`) or the call is stale: nothing special to show.
            VaultError.KeyInvalidated, VaultError.InvalidState -> null
            else -> UnlockError.Failed
        }

    /** Discards the submitted PIN and shows [error] with a new layout. */
    private fun retry(error: UnlockError?) {
        replaceInput()
        _state.update {
            it.copy(digits = newDigits(), enteredCount = 0, busy = false, error = error, waitEnded = false)
        }
    }

    private fun onVaultState(state: VaultState) {
        if (state is VaultState.Locked) {
            locked = true
            failedAttempts = state.lockout?.failedAttempts ?: 0
            refreshLockout()
        } else {
            leave()
        }
    }

    private fun onCountdown(remaining: Duration?) {
        val waitWasRunning = countdown != null
        countdown = remaining
        when {
            remaining != null -> {
                // The keypad is disabled: whatever was typed is discarded and no stale chip stays behind.
                input?.clear()
                _state.update { it.copy(enteredCount = 0, error = null, waitEnded = false) }
            }
            waitWasRunning && locked && input != null -> {
                replaceInput()
                _state.update { it.copy(digits = newDigits(), enteredCount = 0, error = null, waitEnded = true) }
            }
        }
        refreshLockout()
    }

    private fun refreshLockout() {
        val remaining = countdown
        val lockout = remaining?.let { UnlockLockout(it.ceilSeconds(), failedAttempts) }
        _state.update { if (it.lockout == lockout) it else it.copy(lockout = lockout) }
    }

    /** The vault is no longer `Locked`: drop everything; the root stack replaces this screen. */
    private fun leave() {
        locked = false
        closeInput()
        _state.value = UnlockUiState(fixedKeypad = fixedKeypad, lockout = null)
    }

    private fun usableInput(): PinInput? {
        val current = _state.value
        return if (current.busy || current.lockout != null) null else input
    }

    private fun ensureInput(): PinInput = input ?: keypad.newInput().also { input = it }

    private fun replaceInput() {
        input?.close()
        input = keypad.newInput()
    }

    private fun closeInput() {
        input?.close()
        input = null
    }

    private fun newDigits(): List<Int> =
        keypad.newLayout(if (fixedKeypad) KeypadMode.FIXED else KeypadMode.SHUFFLED).digits

    override fun onCleared() {
        closeInput()
    }
}

private fun Duration.ceilSeconds(): Long {
    val millis = inWholeMilliseconds
    return if (millis <= 0L) 0L else (millis + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND
}
