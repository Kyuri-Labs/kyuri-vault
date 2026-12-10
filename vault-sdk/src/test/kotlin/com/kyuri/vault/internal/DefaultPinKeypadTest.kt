package com.kyuri.vault.internal

import com.kyuri.vault.keypad.KeypadMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Random

/** The keypad of spec "Own keypad with shuffled layout" (design D11). */
class DefaultPinKeypadTest {
    private val fixedOrder = listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0)

    /** A random source that returns scripted picks and records the bounds it was asked for. */
    private class ScriptedRandom(private val pick: (bound: Int) -> Int) : Random() {
        val bounds = mutableListOf<Int>()

        override fun nextInt(bound: Int): Int {
            bounds += bound
            return pick(bound)
        }
    }

    // --- Layout contents ---

    @Test
    fun `a shuffled layout contains each digit 0 to 9 exactly once`() {
        val keypad = DefaultPinKeypad(pinLength = 6)
        repeat(2_000) {
            val layout = keypad.newLayout(KeypadMode.SHUFFLED)
            assertEquals(KeypadMode.SHUFFLED, layout.mode)
            assertEquals((0..9).toList(), layout.digits.sorted())
        }
    }

    @Test
    fun `successive shuffled layouts are not all the same`() {
        val keypad = DefaultPinKeypad(pinLength = 6)
        val distinct = (1..200).map { keypad.newLayout(KeypadMode.SHUFFLED).digits }.toSet()
        assertTrue(distinct.size > 150, "only ${distinct.size} distinct layouts out of 200")
    }

    @Test
    fun `the fixed layout is 1 to 9 then 0 on every call and never asks for randomness`() {
        val keypad = DefaultPinKeypad(pinLength = 6, random = ScriptedRandom { error("FIXED must not use randomness") })
        repeat(5) {
            val layout = keypad.newLayout(KeypadMode.FIXED)
            assertEquals(KeypadMode.FIXED, layout.mode)
            assertEquals(fixedOrder, layout.digits)
        }
    }

    // --- Fisher-Yates ---

    @Test
    fun `the shuffle asks for a position in 0 to i for i from 9 down to 1`() {
        val random = ScriptedRandom { it - 1 }
        DefaultPinKeypad(pinLength = 6, random = random).newLayout(KeypadMode.SHUFFLED)
        assertEquals(listOf(10, 9, 8, 7, 6, 5, 4, 3, 2), random.bounds)
    }

    @Test
    fun `picking the last position every time leaves the digits in 0 to 9 order`() {
        val random = ScriptedRandom { it - 1 }
        val layout = DefaultPinKeypad(pinLength = 6, random = random).newLayout(KeypadMode.SHUFFLED)
        assertEquals((0..9).toList(), layout.digits)
    }

    @Test
    fun `picking the first position every time gives the hand-computed order`() {
        val random = ScriptedRandom { 0 }
        val layout = DefaultPinKeypad(pinLength = 6, random = random).newLayout(KeypadMode.SHUFFLED)
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0), layout.digits)
    }

    @Test
    fun `a scripted mixed sequence gives the hand-computed order`() {
        // Picks for i = 9..1: 3, 0, 5, 5, 1, 2, 0, 1, 0 applied by hand to [0..9]:
        //  i=9 swap(9,3): 0 1 2 9 4 5 6 7 8 3
        //  i=8 swap(8,0): 8 1 2 9 4 5 6 7 0 3
        //  i=7 swap(7,5): 8 1 2 9 4 7 6 5 0 3
        //  i=6 swap(6,5): 8 1 2 9 4 6 7 5 0 3
        //  i=5 swap(5,1): 8 6 2 9 4 1 7 5 0 3
        //  i=4 swap(4,2): 8 6 4 9 2 1 7 5 0 3
        //  i=3 swap(3,0): 9 6 4 8 2 1 7 5 0 3
        //  i=2 swap(2,1): 9 4 6 8 2 1 7 5 0 3
        //  i=1 swap(1,0): 4 9 6 8 2 1 7 5 0 3
        val picks = ArrayDeque(listOf(3, 0, 5, 5, 1, 2, 0, 1, 0))
        val layout = DefaultPinKeypad(pinLength = 6, random = ScriptedRandom { picks.removeFirst() })
            .newLayout(KeypadMode.SHUFFLED)
        assertEquals(listOf(4, 9, 6, 8, 2, 1, 7, 5, 0, 3), layout.digits)
    }

    // --- Uniformity: spec scenario "Uniform distribution" ---

    /** Chi-square statistic per position over [samples] layouts: 10 digits, 9 degrees of freedom. */
    private fun chiSquarePerPosition(samples: Int, layout: () -> List<Int>): List<Double> {
        val counts = Array(10) { IntArray(10) }
        repeat(samples) { layout().forEachIndexed { position, digit -> counts[position][digit]++ } }
        val expected = samples / 10.0
        return counts.map { row -> row.sumOf { (it - expected) * (it - expected) / expected } }
    }

    @Test
    fun `100000 seeded layouts put each digit in each position about 10 percent of the time`() {
        val keypad = DefaultPinKeypad(pinLength = 6, random = Random(20_261_209L))
        val samples = 100_000
        val statistics = chiSquarePerPosition(samples) { keypad.newLayout(KeypadMode.SHUFFLED).digits }
        // chi-square with 9 degrees of freedom: the 0.999 quantile is 27.88; a fair shuffle stays below it.
        statistics.forEachIndexed { position, value ->
            assertTrue(value < CHI_SQUARE_9_DF_P999, "position $position: chi-square $value")
        }
    }

    @Test
    fun `no digit-position cell deviates more than 3 percent from 10 percent`() {
        val keypad = DefaultPinKeypad(pinLength = 6, random = Random(77L))
        val counts = Array(10) { IntArray(10) }
        repeat(100_000) { keypad.newLayout(KeypadMode.SHUFFLED).digits.forEachIndexed { p, d -> counts[p][d]++ } }
        counts.forEach { row -> row.forEach { assertTrue(it in 9_700..10_300, "cell $it") } }
    }

    @Test
    fun `the uniformity check is able to fail on a biased shuffle`() {
        // The classic mistake: swap every position with a position drawn from the whole range.
        val random = Random(20_261_209L)
        val biased = {
            val digits = IntArray(10) { it }
            for (i in 0 until 10) {
                val j = random.nextInt(10)
                val swapped = digits[i]
                digits[i] = digits[j]
                digits[j] = swapped
            }
            digits.toList()
        }
        val statistics = chiSquarePerPosition(100_000, biased)
        assertTrue(statistics.any { it > CHI_SQUARE_9_DF_P999 }, "statistics $statistics")
    }

    // --- Inputs ---

    @Test
    fun `newInput gives an empty input sized to the PIN length`() {
        DefaultPinKeypad(pinLength = 6).newInput().use { input ->
            assertEquals(0, input.length)
            repeat(7) { input.append(it) }
            assertEquals(6, input.length)
            assertTrue(input.isComplete)
        }
    }

    @Test
    fun `two inputs are independent buffers`() {
        val keypad = DefaultPinKeypad(pinLength = 6)
        keypad.newInput().use { first ->
            keypad.newInput().use { second ->
                first.append(1)
                assertEquals(1, first.length)
                assertEquals(0, second.length)
            }
        }
    }

    private companion object {
        const val CHI_SQUARE_9_DF_P999 = 27.877
    }
}
