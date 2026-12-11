package com.kyuri.vault.app.register

import androidx.compose.foundation.text.input.TextObfuscationMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** A secret field hides every character unless the system "Show passwords" setting is on. */
class SecretObfuscationTest {
    @Test
    fun `without the show passwords setting every character is hidden`() {
        assertEquals(TextObfuscationMode.Hidden, secretObfuscationMode(revealLastTyped = false))
    }

    @Test
    fun `with the show passwords setting the last typed character is revealed`() {
        assertEquals(TextObfuscationMode.RevealLastTyped, secretObfuscationMode(revealLastTyped = true))
    }
}
