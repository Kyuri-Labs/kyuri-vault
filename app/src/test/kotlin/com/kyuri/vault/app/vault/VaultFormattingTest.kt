package com.kyuri.vault.app.vault

import java.time.ZoneId
import java.util.Locale
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VaultFormattingTest {
    // 3 December 2026, 23:30 UTC.
    private val instant = Instant.fromEpochMilliseconds(1_796_340_600_000)
    private val utc = ZoneId.of("UTC")

    @Test
    fun `English uses the English medium date format`() {
        assertEquals("Dec 3, 2026", formatModifiedDate(instant, Locale.US, utc))
    }

    @Test
    fun `Spanish uses its own format and not the English one`() {
        val spanish = formatModifiedDate(instant, Locale.forLanguageTag("es-ES"), utc)

        assertNotEquals(formatModifiedDate(instant, Locale.US, utc), spanish)
        assertTrue(spanish.contains("dic"), spanish)
        assertTrue(spanish.contains("2026"), spanish)
    }

    @Test
    fun `the date is taken in the device time zone`() {
        val tokyo = ZoneId.of("Asia/Tokyo")

        assertEquals("Dec 4, 2026", formatModifiedDate(instant, Locale.US, tokyo))
    }
}
