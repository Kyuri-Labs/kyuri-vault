package com.kyuri.vault.keypad

/** Source of keypad layouts and PIN buffers. Obtained from `KyuriVault.keypad`; only the SDK implements it. */
public interface PinKeypad {
    /** Returns a new layout; call it on every keypad appearance. Cheap and main-safe. */
    public fun newLayout(mode: KeypadMode): KeypadLayout

    /** Returns an empty [PinInput] sized to the policy's PIN length. The caller owns it and must close it. */
    public fun newInput(): PinInput
}

/** How digits are placed on the keypad. */
public enum class KeypadMode {
    /** Random order, new on every layout. */
    SHUFFLED,

    /** `1 2 3 4 5 6 7 8 9 0`; used with TalkBack, where a shuffled order cannot be explored. */
    FIXED,
}

/**
 * Digits placed on the keypad. The layout is shown on screen, so it is not secret.
 *
 * @property mode the mode it was built for.
 * @property digits 10 elements: the digit at each position, top to bottom and left to right.
 */
public class KeypadLayout internal constructor(
    public val mode: KeypadMode,
    public val digits: List<Int>,
)
