package com.kyuri.vault.app.ui.keypad

import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class KeyMetricsTest {
    @Test
    fun `the design size is kept when 288 dp or more are available`() {
        assertEquals(KeyMetrics(80.dp, 24.dp), keyMetrics(288.dp))
        assertEquals(KeyMetrics(80.dp, 24.dp), keyMetrics(411.dp))
    }

    @Test
    fun `a narrow window scales keys and gaps together so the three columns fit`() {
        // A 320 dp phone leaves 240 dp for the pad (16 dp screen and 24 dp pad padding on each side).
        val metrics = keyMetrics(240.dp)
        assertEquals(240f / 288f * 80f, metrics.key.value, 0.01f)
        assertEquals(20f, metrics.spacing.value, 0.01f)
        assertTrue(metrics.key * 3 + metrics.spacing * 2 <= 240.dp + 0.01.dp)
        assertTrue(metrics.key >= 48.dp)
    }

    @Test
    fun `a key never goes below the 48 dp minimum touch target`() {
        assertEquals(48f, keyMetrics(120.dp).key.value, 0.01f)
        assertEquals(48f, keyMetrics(0.dp).key.value, 0.01f)
    }
}
