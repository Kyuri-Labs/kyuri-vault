package com.kyuri.vault.internal

import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.setup.PinValidation
import com.kyuri.vault.setup.TrivialPinReason
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.YearMonth
import java.util.Locale

/**
 * Trivial-PIN rules (spec "Trivial PIN rejection", design D12). The `COMMON` rule is the generated fallback, so it
 * is checked case by case and against an independent oracle over all 1,000,000 six-digit PINs.
 */
class PinValidatorTest {
    private fun check(pin: String): PinValidation = PinInput(6).use { input ->
        pin.forEach { input.append(it - '0') }
        PinValidator.validate(input)
    }

    private fun trivial(reason: TrivialPinReason) = PinValidation.Trivial(reason)

    private fun assertReason(reason: TrivialPinReason, vararg pins: String) =
        pins.forEach { assertEquals(trivial(reason), check(it), "PIN $it") }

    private fun assertValid(vararg pins: String) =
        pins.forEach { assertEquals(PinValidation.Valid, check(it), "PIN $it") }

    // --- Incomplete ---

    @Test
    fun `fewer than six digits is Incomplete, even when the digits look trivial`() {
        assertEquals(PinValidation.Incomplete, check(""))
        listOf("1", "12", "123", "1234", "12345", "00000", "11111", "12121").forEach {
            assertEquals(PinValidation.Incomplete, check(it), "PIN $it")
        }
    }

    @Test
    fun `a closed PIN input is refused as a programming error, not judged`() {
        val input = PinInput(6)
        input.close()
        org.junit.jupiter.api.Assertions
            .assertThrows(IllegalStateException::class.java) { PinValidator.validate(input) }
    }

    @Test
    fun `a length other than six or a non-digit character is Incomplete`() {
        assertEquals(PinValidation.Incomplete, PinValidator.validate(charArrayOf('1', '2', '3', '4', '5', '6', '7'), 7))
        assertEquals(PinValidation.Incomplete, PinValidator.validate(charArrayOf('1', '2', '3', '4', '5', 'a'), 6))
        assertEquals(PinValidation.Incomplete, PinValidator.validate(charArrayOf('1', '2', '3', '4', '5', '/'), 6))
        assertEquals(PinValidation.Incomplete, PinValidator.validate(charArrayOf('1', '2', '3', '4', '5', ':'), 6))
    }

    @Test
    fun `validation never alters or keeps the digits`() {
        PinInput(6).use { input ->
            "483915".forEach { input.append(it - '0') }
            PinValidator.validate(input)
            assertEquals(6, input.length)
            input.useChars { chars, length -> assertEquals("483915", String(chars, 0, length)) }
        }
    }

    // --- ALL_SAME ---

    @Test
    fun `all six digits equal is ALL_SAME`() {
        assertReason(TrivialPinReason.ALL_SAME, "000000", "111111", "222222", "555555", "999999")
        assertEquals(10, (0..9).count { check("$it$it$it$it$it$it") == trivial(TrivialPinReason.ALL_SAME) })
    }

    @Test
    fun `five equal digits and one different is not ALL_SAME`() {
        assertValid("777778", "877777", "777877")
    }

    // --- SEQUENCE ---

    @Test
    fun `an ascending run is SEQUENCE`() {
        assertReason(TrivialPinReason.SEQUENCE, "123456", "234567", "345678", "456789", "012345")
    }

    @Test
    fun `a descending run is SEQUENCE`() {
        assertReason(TrivialPinReason.SEQUENCE, "654321", "987654", "876543", "765432", "543210")
    }

    @Test
    fun `a run that wraps around, breaks or zigzags is not a SEQUENCE`() {
        // 567890 and 901234 wrap; 123457 and 123465 break; 121234 and 123212 zigzag.
        assertValid("567890", "901234", "123457", "123465", "654322")
        assertEquals(trivial(TrivialPinReason.REPETITION), check("121212"))
        assertEquals(null, PinValidator.trivialReason(intArrayOf(1, 2, 3, 2, 1, 5)))
    }

    // --- REPETITION ---

    @Test
    fun `a block of two digits repeated is REPETITION`() {
        assertReason(TrivialPinReason.REPETITION, "121212", "565656", "787878", "909090", "454545")
    }

    @Test
    fun `a block of three digits repeated is REPETITION`() {
        assertReason(TrivialPinReason.REPETITION, "123123", "456456", "789789", "100100", "385385")
    }

    @Test
    fun `breaking the repetition at any digit makes the PIN valid`() {
        // None of these is a date, a year or a keypad pattern either.
        assertValid("565657", "575656", "553553".replaceRange(5, 6, "4"), "385386", "385395", "485385")
    }

    @Test
    fun `ALL_SAME wins over REPETITION and SEQUENCE wins over a coincidence with COMMON`() {
        assertEquals(trivial(TrivialPinReason.ALL_SAME), check("222222"))
        assertEquals(trivial(TrivialPinReason.SEQUENCE), check("123456"))
        assertEquals(trivial(TrivialPinReason.SEQUENCE), check("456789"))
    }

    // --- COMMON: dates ---

    @Test
    fun `a DDMMYY date is COMMON`() {
        assertReason(TrivialPinReason.COMMON, "150790", "311299", "010100", "280215", "271083")
    }

    @Test
    fun `a MMDDYY date is COMMON`() {
        assertReason(TrivialPinReason.COMMON, "071590", "123199", "010100", "022815", "102783")
    }

    @Test
    fun `a YYMMDD date is COMMON`() {
        assertReason(TrivialPinReason.COMMON, "900715", "991231", "000101", "150228", "831027")
    }

    @Test
    fun `the 29th of February is a date in any year`() {
        assertReason(TrivialPinReason.COMMON, "290200", "290284", "022900", "840229", "290223")
    }

    @Test
    fun `an impossible day or month is not a date in any format`() {
        // 30 Feb, 31 Apr, month 13, day 00, month 00: none of these reads as a date in the three formats.
        assertValid("300200", "310400", "003200", "320100", "401300", "780000")
    }

    @Test
    fun `the last valid and first invalid day of every month`() {
        val longest = listOf(31, 29, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
        longest.forEachIndexed { index, days ->
            val month = String.format(Locale.ROOT, "%02d", index + 1)
            val pin = String.format(Locale.ROOT, "%02d%s80", days, month)
            assertEquals(trivial(TrivialPinReason.COMMON), check(pin), "last day of $month")
        }
        // Day 32 never exists; the day after the last of a 30-day month and of February is not a date (DDMMYY).
        assertValid("320180", "310480", "300280", "310680", "310980", "311180")
    }

    // --- COMMON: years ---

    @Test
    fun `a year from 1900 to 2099 followed by any two digits is COMMON`() {
        assertReason(TrivialPinReason.COMMON, "199012", "190000", "199999", "200000", "209999", "201577")
    }

    @Test
    fun `a year preceded by any two digits is COMMON`() {
        assertReason(TrivialPinReason.COMMON, "121990", "991900", "992099", "502020", "671999")
    }

    @Test
    fun `years outside 1900 to 2099 are not COMMON by the year rule`() {
        // 18xx and 21xx are not covered, and neither is a year in the middle four digits (1955 in 519551).
        assertValid("185577", "215577", "519551", "520551")
    }

    // --- COMMON: keypad ---

    @Test
    fun `the keypad lines are the 18 straight lines of three keys`() {
        val expected = setOf(
            "123", "321", "456", "654", "789", "987",
            "147", "741", "258", "852", "369", "963", "580", "085",
            "159", "951", "357", "753",
        )
        assertEquals(expected, CommonPins.keypadLines.toSet())
        assertEquals(18, CommonPins.keypadLines.size)
    }

    @Test
    fun `two keypad lines one after the other are COMMON`() {
        assertReason(
            TrivialPinReason.COMMON,
            "147258", "258369", "369258", "159357", "753951", "147852", "741852", "123789", "321654", "789123",
            "147369", "369147", "852963", "580159", "085580",
        )
    }

    @Test
    fun `every pair of keypad lines is COMMON, a line with one wrong key is not`() {
        CommonPins.keypadLines.forEach { first ->
            CommonPins.keypadLines.forEach { second ->
                assertTrue(PinValidator.trivialReason((first + second).map { it - '0' }.toIntArray()) != null)
            }
        }
        assertValid("147259", "147358", "148258", "247258", "157258")
    }

    @Test
    fun `the middle column run 2580 or 0852 with any two digits before or after is COMMON`() {
        assertReason(
            TrivialPinReason.COMMON,
            "258000", "258099", "258012", "085212", "085299", "002580", "992580", "120852",
        )
        assertEquals(400, (0..99).sumOf { xx ->
            val pair = String.format(Locale.ROOT, "%02d", xx)
            listOf("2580$pair", "0852$pair", "${pair}2580", "${pair}0852").count { check(it) is PinValidation.Trivial }
        })
    }

    @Test
    fun `near misses of the middle column run are valid`() {
        assertValid("258137", "358062", "718062", "857062")
    }

    @Test
    fun `other valid PINs`() {
        assertValid("123457", "993112", "147259", "565657", "385386", "729461", "846513", "926704")
    }

    @Test
    fun `121213 is COMMON because it reads as the 12th of December 2013`() {
        assertEquals(trivial(TrivialPinReason.COMMON), check("121213"))
    }

    // --- Oracle over the whole PIN space ---

    /** The expected reason, computed independently of [CommonPins] with `java.time` and key coordinates. */
    private class Oracle {
        private val sequences: Set<String> =
            ((0..4).map { start -> (start..start + 5).joinToString("") } +
                (5..9).map { start -> (start downTo start - 5).joinToString("") }).toSet()

        val dates: Set<String> = buildSet {
            for (month in 1..12) {
                // Year 2000 is a leap year: February has 29 days, as the rule counts it.
                for (day in 1..YearMonth.of(2000, month).lengthOfMonth()) {
                    for (year in 0..99) {
                        val d = String.format(Locale.ROOT, "%02d", day)
                        val m = String.format(Locale.ROOT, "%02d", month)
                        val y = String.format(Locale.ROOT, "%02d", year)
                        add(d + m + y)
                        add(m + d + y)
                        add(y + m + d)
                    }
                }
            }
        }

        // Phone keypad coordinates: 1 2 3 / 4 5 6 / 7 8 9 / _ 0 _
        private val position: Map<Char, Pair<Int, Int>> =
            mapOf(
                '1' to (0 to 0), '2' to (0 to 1), '3' to (0 to 2),
                '4' to (1 to 0), '5' to (1 to 1), '6' to (1 to 2),
                '7' to (2 to 0), '8' to (2 to 1), '9' to (2 to 2),
                '0' to (3 to 1),
            )
        private val keyAt: Map<Pair<Int, Int>, Char> = position.entries.associate { (key, at) -> at to key }

        /** Runs of [length] keys in a straight line with equal steps in one of the 8 directions. */
        private fun runs(length: Int): Set<String> = buildSet {
            for ((_, at) in position) {
                for (dr in -1..1) for (dc in -1..1) {
                    if (dr == 0 && dc == 0) continue
                    val keys = (0 until length).map { keyAt[at.first + dr * it to at.second + dc * it] }
                    if (keys.all { it != null }) add(keys.joinToString("") + "")
                }
            }
        }

        val threeRuns: Set<String> = runs(3)
        val fourRuns: Set<String> = runs(4)

        val keypad: Set<String> = buildSet {
            for (a in threeRuns) for (b in threeRuns) add(a + b)
            for (run in fourRuns) for (xx in 0..99) {
                add(run + String.format(Locale.ROOT, "%02d", xx))
                add(String.format(Locale.ROOT, "%02d", xx) + run)
            }
        }

        fun yearPins(): Set<String> = (0 until 1_000_000).map { String.format(Locale.ROOT, "%06d", it) }.filter {
            it.substring(0, 2) in setOf("19", "20") || it.substring(2, 4) in setOf("19", "20")
        }.toSet()

        fun reason(pin: String): TrivialPinReason? =
            when {
                pin.toSet().size == 1 -> TrivialPinReason.ALL_SAME
                pin in sequences -> TrivialPinReason.SEQUENCE
                pin.substring(0, 2).repeat(3) == pin || pin.substring(0, 3).repeat(2) == pin ->
                    TrivialPinReason.REPETITION
                pin in dates || pin.substring(0, 2) in setOf("19", "20") ||
                    pin.substring(2, 4) in setOf("19", "20") || pin in keypad -> TrivialPinReason.COMMON
                else -> null
            }
    }

    @Test
    fun `the size of each COMMON rule is pinned`() {
        val oracle = Oracle()
        val years = oracle.yearPins()
        assertEquals(84_232, oracle.dates.size, "dates: 3 formats x 366 day-month pairs x 100 years, overlaps removed")
        assertEquals(39_600, years.size, "years: first or last four digits are 19xx or 20xx")
        assertEquals(720, oracle.keypad.size, "keypad: 324 line pairs and 400 runs of 2580 or 0852 with two digits")
        assertEquals(720, CommonPins.keypadPinCount)
        assertEquals(119_688, (oracle.dates + years + oracle.keypad).size, "union of the three COMMON rules")
    }

    @Test
    fun `the oracle derives the same keypad lines as the documented list`() {
        val oracle = Oracle()
        assertEquals(CommonPins.keypadLines.toSet(), oracle.threeRuns)
        assertEquals(setOf("2580", "0852"), oracle.fourRuns)
    }

    @Test
    fun `all 1000000 PINs get the same reason as the independent oracle, and the counts are pinned`() {
        val oracle = Oracle()
        val counts = HashMap<TrivialPinReason?, Int>()
        val digits = IntArray(6)
        for (value in 0 until 1_000_000) {
            var rest = value
            for (index in 5 downTo 0) {
                digits[index] = rest % 10
                rest /= 10
            }
            val actual = PinValidator.trivialReason(digits)
            val expected = oracle.reason(String.format(Locale.ROOT, "%06d", value))
            if (actual != expected) assertEquals(expected, actual, String.format(Locale.ROOT, "PIN %06d", value))
            counts[actual] = (counts[actual] ?: 0) + 1
        }
        assertEquals(
            mapOf<TrivialPinReason?, Int>(
                TrivialPinReason.ALL_SAME to 10,
                TrivialPinReason.SEQUENCE to 10,
                TrivialPinReason.REPETITION to 1_080,
                TrivialPinReason.COMMON to 119_533,
                null to 879_367,
            ),
            counts,
        )
    }
}
