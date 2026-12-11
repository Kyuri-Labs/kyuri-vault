package com.kyuri.vault.app.register

import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.entries.ValidationError
import com.kyuri.vault.entries.ValidationWarning
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Every error, warning and failure the form can show has its own message. */
class EntryFormStringsTest {
    @Test
    fun `every validation error of the SDK has a message`() {
        ValidationError.entries.forEach { error ->
            assertTrue(ERROR_MESSAGES.containsKey(error), "no message for $error")
            EntryType.entries.forEach { type -> assertNotEquals(0, error.messageRes(type)) }
        }
    }

    @Test
    fun `no two validation errors share a message`() {
        assertEquals(ValidationError.entries.size, ERROR_MESSAGES.values.toSet().size)
    }

    @Test
    fun `an empty note title asks for a title and the other names ask for a name`() {
        assertNotEquals(
            ValidationError.NameRequired.messageRes(EntryType.NOTE),
            ValidationError.NameRequired.messageRes(EntryType.LOGIN),
        )
        assertEquals(
            ValidationError.NameRequired.messageRes(EntryType.CARD),
            ValidationError.NameRequired.messageRes(EntryType.WIFI),
        )
    }

    @Test
    fun `every warning, failed save and type has a message or title`() {
        ValidationWarning.entries.forEach { assertNotEquals(0, it.messageRes()) }
        SaveError.entries.forEach { assertNotEquals(0, it.messageRes()) }
        EntryType.entries.forEach { assertNotEquals(0, it.formTitleRes()) }
        assertNotEquals(SaveError.DISK_FULL.messageRes(), SaveError.LOCKED.messageRes())
        assertNotEquals(SaveError.DISK_FULL.messageRes(), SaveError.STORAGE.messageRes())
    }
}
