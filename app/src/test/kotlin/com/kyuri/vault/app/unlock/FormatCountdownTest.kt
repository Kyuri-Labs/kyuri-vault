package com.kyuri.vault.app.unlock

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FormatCountdownTest {
    @Test
    fun `zero is 00 00`() = assertEquals("00:00", formatCountdown(0))

    @Test
    fun `under a minute pads the seconds`() {
        assertEquals("00:05", formatCountdown(5))
        assertEquals("00:59", formatCountdown(59))
    }

    @Test
    fun `a whole minute rolls over`() = assertEquals("01:00", formatCountdown(60))

    @Test
    fun `minutes and seconds are both shown`() = assertEquals("04:32", formatCountdown(272))

    @Test
    fun `the one hour wait shows 60 minutes`() = assertEquals("60:00", formatCountdown(3600))
}
