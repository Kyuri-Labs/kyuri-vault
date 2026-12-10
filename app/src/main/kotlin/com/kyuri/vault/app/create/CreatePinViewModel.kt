package com.kyuri.vault.app.create

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.keypad.KeypadMode
import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.keypad.PinKeypad
import com.kyuri.vault.setup.PinValidation
import com.kyuri.vault.setup.VaultSetup
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * State and rules glue of the creation flow (enter, confirm, warning). One instance serves the three
 * destinations, so the two [PinInput]s survive the steps: it is scoped to the activity because a Navigation 3
 * entry cannot share a ViewModel with its siblings. It is safe there because it closes every input on each
 * exit path:
 * - starting over (back to the first step, mismatch, trivial PIN, any `create` failure);
 * - `create` succeeding, or the vault leaving `NotCreated` for any reason;
 * - [onCleared].
 *
 * The SDK owns every rule: `validatePin` rejects trivial PINs, and `create` compares the confirmation. At the
 * confirm step the ViewModel calls `create` with `acknowledgedUnrecoverable = false`: the SDK checks the PIN and
 * the match BEFORE the acknowledgement and creates nothing, so `UnrecoverableNotAcknowledged` means "PIN valid
 * and identical, go to the warning" and `PinMismatch` means mismatch. The final call passes `true`.
 *
 * After `create` succeeds the ViewModel does not navigate: the vault state becomes `Unlocked` and the root
 * back stack replaces the flow.
 */
// One handler per UI event plus the private steps they share; splitting would only scatter the flow.
@Suppress("TooManyFunctions")
@HiltViewModel
internal class CreatePinViewModel @Inject constructor(
    private val setup: VaultSetup,
    private val keypad: PinKeypad,
    vaultState: @JvmSuppressWildcards StateFlow<VaultState>,
) : ViewModel() {
    private val _state = MutableStateFlow(CreatePinUiState())
    val state: StateFlow<CreatePinUiState> = _state.asStateFlow()

    private val _events = Channel<CreatePinEvent>(Channel.BUFFERED)
    val events: Flow<CreatePinEvent> = _events.receiveAsFlow()

    private var enterInput: PinInput? = null
    private var confirmInput: PinInput? = null
    private var fixedKeypad = false

    init {
        viewModelScope.launch {
            vaultState.collect { if (it != VaultState.NotCreated) leaveFlow() }
        }
    }

    /** Called when a creation screen appears. Arriving at the first step by any path starts over. */
    fun onAppear(step: CreateStep) {
        val current = _state.value
        if (current.busy) return
        when {
            step == CreateStep.ENTER -> if (current.step != CreateStep.ENTER || enterInput == null) startOver(null)
            // A screen of a later step appeared without the ViewModel being there: discard and go back.
            current.step != step -> {
                startOver(null)
                _events.trySend(CreatePinEvent.TO_START)
            }
        }
    }

    /** TalkBack (touch exploration) changed; it selects the fixed keypad order. */
    fun onTouchExploration(enabled: Boolean) {
        if (fixedKeypad == enabled) return
        fixedKeypad = enabled
        val hasLayout = _state.value.digits.isNotEmpty()
        val digits = if (hasLayout) newDigits() else emptyList()
        _state.update { it.copy(fixedKeypad = enabled, digits = digits) }
    }

    fun onDigit(digit: Int) {
        val input = activeInput() ?: return
        if (_state.value.busy) return
        input.append(digit)
        _state.update { it.copy(enteredCount = input.length, error = null) }
    }

    fun onDelete() {
        val input = activeInput() ?: return
        if (_state.value.busy) return
        input.removeLast()
        _state.update { it.copy(enteredCount = input.length) }
    }

    /** The check key of the first two steps. */
    fun onConfirm() {
        val current = _state.value
        if (current.busy) return
        when (current.step) {
            CreateStep.ENTER -> confirmFirstEntry()
            CreateStep.CONFIRM -> checkConfirmation()
            CreateStep.WARNING -> Unit
        }
    }

    fun onAcknowledgedChange(acknowledged: Boolean) {
        if (_state.value.step == CreateStep.WARNING && !_state.value.busy) {
            _state.update { it.copy(acknowledged = acknowledged) }
        }
    }

    /** The "Crear mi PIN" button of the warning. */
    fun onCreate() {
        val current = _state.value
        val pin = enterInput
        val confirmation = confirmInput
        if (current.step != CreateStep.WARNING || !current.acknowledged || current.busy) return
        if (pin == null || confirmation == null) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            when (val result = setup.create(pin, confirmation, acknowledgedUnrecoverable = true)) {
                // The state flow moves to Unlocked and the root stack replaces this flow; stay busy until then.
                is VaultResult.Success -> closeInputs()
                is VaultResult.Failure -> failedAndStartOver(result.error)
            }
        }
    }

    private fun confirmFirstEntry() {
        val input = enterInput ?: return
        if (!input.isComplete) return
        when (setup.validatePin(input)) {
            PinValidation.Valid -> {
                confirmInput = keypad.newInput()
                _state.update {
                    it.copy(step = CreateStep.CONFIRM, digits = newDigits(), enteredCount = 0, error = null)
                }
                _events.trySend(CreatePinEvent.TO_CONFIRM)
            }
            PinValidation.Incomplete -> Unit
            is PinValidation.Trivial -> {
                input.clear()
                _state.update { it.copy(digits = newDigits(), enteredCount = 0, error = CreatePinError.TRIVIAL) }
            }
        }
    }

    private fun checkConfirmation() {
        val pin = enterInput
        val confirmation = confirmInput
        if (pin == null || confirmation == null || !confirmation.isComplete) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            when (val result = setup.create(pin, confirmation, acknowledgedUnrecoverable = false)) {
                is VaultResult.Failure ->
                    if (result.error == VaultError.UnrecoverableNotAcknowledged) {
                        _state.update { it.copy(step = CreateStep.WARNING, busy = false, acknowledged = false) }
                        _events.trySend(CreatePinEvent.TO_WARNING)
                    } else {
                        failedAndStartOver(result.error)
                    }
                // Cannot happen without the acknowledgement; treat it as a failure rather than trust it.
                is VaultResult.Success -> failedAndStartOver(VaultError.InvalidState)
            }
        }
    }

    private fun failedAndStartOver(error: VaultError) {
        startOver(
            when (error) {
                VaultError.PinMismatch -> CreatePinError.MISMATCH
                is VaultError.WeakPin -> CreatePinError.TRIVIAL
                VaultError.Locked -> CreatePinError.DEVICE_LOCKED
                VaultError.InsufficientMemory -> CreatePinError.OUT_OF_MEMORY
                else -> CreatePinError.FAILED
            },
        )
        _events.trySend(CreatePinEvent.TO_START)
    }

    /** Discards both entries and prepares a fresh first step with a new layout. */
    private fun startOver(error: CreatePinError?) {
        closeInputs()
        enterInput = keypad.newInput()
        _state.value = CreatePinUiState(
            step = CreateStep.ENTER,
            digits = newDigits(),
            error = error,
            fixedKeypad = fixedKeypad,
        )
    }

    private fun leaveFlow() {
        closeInputs()
        _state.value = CreatePinUiState(fixedKeypad = fixedKeypad)
    }

    private fun activeInput(): PinInput? =
        when (_state.value.step) {
            CreateStep.ENTER -> enterInput
            CreateStep.CONFIRM -> confirmInput
            CreateStep.WARNING -> null
        }

    private fun newDigits(): List<Int> =
        keypad.newLayout(if (fixedKeypad) KeypadMode.FIXED else KeypadMode.SHUFFLED).digits

    private fun closeInputs() {
        enterInput?.close()
        confirmInput?.close()
        enterInput = null
        confirmInput = null
    }

    override fun onCleared() {
        closeInputs()
    }
}
