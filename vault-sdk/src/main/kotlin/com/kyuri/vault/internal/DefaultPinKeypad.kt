package com.kyuri.vault.internal

import com.kyuri.vault.keypad.KeypadLayout
import com.kyuri.vault.keypad.KeypadMode
import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.keypad.PinKeypad
import java.security.SecureRandom
import java.util.Random

private const val DIGIT_COUNT = 10

/**
 * The keypad behind `KyuriVault.keypad` (spec "Own keypad with shuffled layout", design D11).
 *
 * - [KeypadMode.SHUFFLED]: the digits 0 to 9 in a new order on every call, from a Fisher-Yates shuffle driven by
 *   [random]. Every one of the 10! orders is equally likely when [random] is uniform.
 * - [KeypadMode.FIXED]: `1 2 3 4 5 6 7 8 9 0`.
 *
 * [random] is a [SecureRandom] in production. The parameter exists only so the uniformity test can inject a seeded
 * `java.util.Random`; nothing else may pass one. A layout is shown on screen, so it is not secret. The class holds
 * no state besides [random] (thread-safe for [SecureRandom]) and the [inputs] registry (also thread-safe), so
 * layouts and inputs can be requested from any thread. Every input it hands out is tracked so a lock can close it.
 */
internal class DefaultPinKeypad(
    private val pinLength: Int,
    private val random: Random = SecureRandom(),
    private val inputs: OpenInputs = OpenInputs(),
) : PinKeypad {
    override fun newLayout(mode: KeypadMode): KeypadLayout =
        when (mode) {
            KeypadMode.FIXED -> KeypadLayout(mode, FIXED_DIGITS)
            KeypadMode.SHUFFLED -> KeypadLayout(mode, shuffledDigits())
        }

    override fun newInput(): PinInput = inputs.track(PinInput(pinLength))

    /** Fisher-Yates: from the last position down, swap with a uniformly chosen position at or before it. */
    private fun shuffledDigits(): List<Int> {
        val digits = IntArray(DIGIT_COUNT) { it }
        for (last in DIGIT_COUNT - 1 downTo 1) {
            val pick = random.nextInt(last + 1)
            val swapped = digits[last]
            digits[last] = digits[pick]
            digits[pick] = swapped
        }
        return digits.toList()
    }

    private companion object {
        val FIXED_DIGITS: List<Int> = listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0)
    }
}
