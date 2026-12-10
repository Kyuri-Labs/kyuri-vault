package com.kyuri.vault.keypad

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class KeypadLayoutTest {
    @Test
    fun `every mode is reachable in an exhaustive when`() {
        val names =
            KeypadMode.entries.map { mode ->
                when (mode) {
                    KeypadMode.SHUFFLED -> "shuffled"
                    KeypadMode.FIXED -> "fixed"
                }
            }
        assertEquals(2, names.toSet().size)
    }

    @Test
    fun `a layout exposes its mode and digits`() {
        val layout = KeypadLayout(KeypadMode.FIXED, listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0))

        assertEquals(KeypadMode.FIXED, layout.mode)
        assertEquals(10, layout.digits.size)
    }
}
