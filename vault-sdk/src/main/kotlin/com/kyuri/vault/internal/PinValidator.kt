package com.kyuri.vault.internal

import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.setup.PinValidation
import com.kyuri.vault.setup.TrivialPinReason

/**
 * Decides whether a PIN is complete and non-trivial (spec "Trivial PIN rejection", design D12). Pure and cheap.
 *
 * The rules are checked in this order and the first match is the reason:
 * 1. [TrivialPinReason.ALL_SAME]: one distinct digit (`000000`, `111111`).
 * 2. [TrivialPinReason.SEQUENCE]: every digit is the previous one plus one (ascending) or minus one (descending),
 *    without wrap-around: `123456`, `234567`, `012345`, `654321`, `987654`, `543210`. `567890` is not a sequence
 *    because 9 to 0 wraps; a zigzag such as `121212` is not one either (it is a repetition).
 * 3. [TrivialPinReason.REPETITION]: a block of two or three digits repeated to fill the PIN: `121212`, `123123`.
 *    A block of one digit is rule 1.
 * 4. [TrivialPinReason.COMMON]: [CommonPins].
 *
 * An incomplete PIN is [PinValidation.Incomplete] and is never judged on its digits. The digits are copied into a
 * local array that is zeroed in `finally`; nothing is logged or stored.
 */
internal object PinValidator {
    /** The only PIN length the policy accepts (`SecurityPolicy.pinLength`). */
    const val PIN_LENGTH: Int = 6

    private const val DIGIT_BASE = 10
    private const val REPETITION_PERIOD_PAIR = 2
    private const val REPETITION_PERIOD_TRIPLE = 3

    /** Validates the digits currently in [pin]. The SDK borrows [pin] and does not keep its array. */
    fun validate(pin: PinInput): PinValidation = pin.useChars { chars, length -> validate(chars, length) }

    /** Validates the first [length] characters of [chars], which must be ASCII digits. */
    @Suppress("ReturnCount") // flat early exits for wrong length and non-digit; the digit copy is zeroed in finally
    fun validate(chars: CharArray, length: Int): PinValidation {
        if (length != PIN_LENGTH) return PinValidation.Incomplete
        val digits = IntArray(PIN_LENGTH)
        try {
            for (index in 0 until PIN_LENGTH) {
                val digit = chars[index] - '0'
                if (digit !in 0 until DIGIT_BASE) return PinValidation.Incomplete
                digits[index] = digit
            }
            val reason = trivialReason(digits)
            return if (reason == null) PinValidation.Valid else PinValidation.Trivial(reason)
        } finally {
            digits.fill(0)
        }
    }

    /** The first rule that [digits] (exactly [PIN_LENGTH] values in 0..9) matches, or `null`. */
    fun trivialReason(digits: IntArray): TrivialPinReason? =
        when {
            isAllSame(digits) -> TrivialPinReason.ALL_SAME
            isSequence(digits) -> TrivialPinReason.SEQUENCE
            isRepetition(digits) -> TrivialPinReason.REPETITION
            CommonPins.matches(digits) -> TrivialPinReason.COMMON
            else -> null
        }

    private fun isAllSame(digits: IntArray): Boolean = digits.all { it == digits[0] }

    private fun isSequence(digits: IntArray): Boolean {
        val step = digits[1] - digits[0]
        return (step == 1 || step == -1) && (1 until digits.size).all { digits[it] - digits[it - 1] == step }
    }

    private fun isRepetition(digits: IntArray): Boolean =
        listOf(REPETITION_PERIOD_PAIR, REPETITION_PERIOD_TRIPLE)
            .any { period -> (period until digits.size).all { digits[it] == digits[it - period] } }
}
