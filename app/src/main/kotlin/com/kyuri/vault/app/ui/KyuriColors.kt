package com.kyuri.vault.app.ui

import androidx.compose.ui.graphics.Color

/**
 * Design tokens that have no Material role. The values come from the app design; the contrast of every
 * text/background pair that uses them is recorded next to each color.
 */
internal object KyuriColors {
    /** Page background and Material `surface` (warm off-white). Black on it: 18.95:1. */
    val Background = Color(0xFFF6F3EC)

    /** Digit keys and the secondary button. Black on it: 14.88:1. */
    val KeyGrey = Color(0xFFD9D9D9)

    /** Confirm key and the TalkBack banner. Black text on it: 11.93:1 (the white check icon is not text). */
    val ConfirmGreen = Color(0xFF5EDC6C)

    /** Error chip background. Its text (black at 80 %) has 5.97:1. */
    val ErrorChip = Color(0xFFFF6B5B)

    /** Destructive actions. White text on it: 4.63:1. It is not used as text on [Background] (4.18:1). */
    val Destructive = Color(0xFFDB3333)

    /** Border and text of the outlined "Eliminar" button (design `#2F7A2A`). 4.81:1 on [Background]. */
    val DeleteOutline = Color(0xFF2F7A2A)

    /** Secondary text: black at 80 %, 11.76:1 on [Background]. */
    val SecondaryText = Color(0xCC000000)

    /**
     * Placeholder text on a white field. The design's `#9D9D9D` is 2.7:1 on white, so this is the closest grey that
     * passes: 4.61:1 on white.
     */
    val HintText = Color(0xFF757575)

    /** Opacity of a disabled keypad and its dots. Disabled content is exempt from the contrast minimum. */
    const val DISABLED_ALPHA = 0.35f
}
