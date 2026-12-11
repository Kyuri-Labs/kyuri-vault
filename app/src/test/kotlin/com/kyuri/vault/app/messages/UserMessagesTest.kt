package com.kyuri.vault.app.messages

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class UserMessagesTest {
    @Test
    fun `nothing is pending at first`() {
        assertNull(UserMessages().pending.value)
    }

    @Test
    fun `a posted message is pending until it is consumed`() {
        val messages = UserMessages()

        messages.post(UserMessage.ENTRY_DELETED)
        assertEquals(UserMessage.ENTRY_DELETED, messages.pending.value)

        messages.consume(UserMessage.ENTRY_DELETED)
        assertNull(messages.pending.value)
    }

    @Test
    fun `consuming twice is harmless`() {
        val messages = UserMessages()
        messages.post(UserMessage.ENTRY_DELETED)

        messages.consume(UserMessage.ENTRY_DELETED)
        messages.consume(UserMessage.ENTRY_DELETED)

        assertNull(messages.pending.value)
    }

    @Test
    fun `clear drops a pending message and is harmless when none is pending`() {
        val messages = UserMessages()
        messages.clear()
        assertNull(messages.pending.value)

        messages.post(UserMessage.ENTRY_DELETED)
        messages.clear()

        assertNull(messages.pending.value)
    }
}
