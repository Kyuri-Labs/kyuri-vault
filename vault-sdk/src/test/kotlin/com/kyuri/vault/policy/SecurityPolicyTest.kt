package com.kyuri.vault.policy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class SecurityPolicyTest {
    private val default = SecurityPolicy.DEFAULT

    /** Asserts the policy is rejected and the message names [field] and never carries [forbidden] values. */
    private fun assertRejected(field: String, vararg forbidden: String, build: () -> SecurityPolicy) {
        val error = assertThrows(IllegalArgumentException::class.java) { build() }
        val message = error.message.orEmpty()
        assertTrue(field in message, "message '$message' does not name $field")
        forbidden.forEach { assertFalse(it in message, "message leaks the value $it") }
    }

    // --- Single security policy ---

    @Test
    fun `defaults are the values of the catalog`() {
        assertEquals(6, default.pinLength)
        assertEquals(5, default.freeAttempts)
        assertEquals(listOf(30.seconds, 1.minutes, 5.minutes, 15.minutes, 1.hours), default.lockoutSchedule)
        assertEquals(10, default.wipeAtAttempt)
        assertEquals(AutoLockTimeout.MINUTE_1, default.defaultAutoLock)
        assertEquals(ClipboardTimeout.SECONDS_30, default.defaultClipboardTimeout)
        assertEquals(15.seconds, default.revealDuration)
        assertEquals(30.seconds, default.authTokenTtl)
        assertEquals(KdfParams(65_536, 3, 1), default.kdf)
        assertEquals(KdfParams(262_144, 4, 1), default.exportKdf)
        assertEquals(12, default.minExportPasswordLength)
    }

    @Test
    fun `MINIMUMS equals DEFAULT`() {
        assertEquals(SecurityPolicy.DEFAULT, SecurityPolicy.MINIMUMS)
        assertSame(SecurityPolicy.DEFAULT, SecurityPolicy.MINIMUMS)
    }

    @Test
    fun `relaxed policy is rejected`() {
        assertThrows(IllegalArgumentException::class.java) { SecurityPolicy(freeAttempts = 6, wipeAtAttempt = 10) }
        assertThrows(IllegalArgumentException::class.java) { SecurityPolicy(pinLength = 4) }
        assertThrows(IllegalArgumentException::class.java) { SecurityPolicy(minExportPasswordLength = 8) }
    }

    @Test
    fun `limits are accepted and equal the default`() {
        val atLimits =
            SecurityPolicy(
                pinLength = 6,
                freeAttempts = 5,
                lockoutSchedule = listOf(30.seconds, 1.minutes, 5.minutes, 15.minutes, 1.hours),
                wipeAtAttempt = 10,
                revealDuration = 15.seconds,
                authTokenTtl = 30.seconds,
                kdf = KdfParams(65_536, 3, 1),
                exportKdf = KdfParams(262_144, 4, 1),
                minExportPasswordLength = 12,
            )

        assertEquals(SecurityPolicy.DEFAULT, atLimits)
        assertEquals(SecurityPolicy.DEFAULT.hashCode(), atLimits.hashCode())
    }

    // --- Key derivation limits ---

    @Test
    fun `weaker PIN derivation is rejected`() {
        assertRejected("kdf.memoryKiB", "32768") { SecurityPolicy(kdf = KdfParams(32_768, 3, 1)) }
        assertRejected("kdf.iterations") { SecurityPolicy(kdf = KdfParams(65_536, 2, 1)) }
    }

    @Test
    fun `kdf memory at the limit is accepted and one step below is rejected`() {
        assertNotNull(SecurityPolicy(kdf = KdfParams(65_536, 3, 1)))
        assertRejected("kdf.memoryKiB", "65535") { SecurityPolicy(kdf = KdfParams(65_535, 3, 1)) }
    }

    @Test
    fun `kdf iterations at the limit are accepted and one step below is rejected`() {
        assertNotNull(SecurityPolicy(kdf = KdfParams(65_536, 3, 1)))
        assertRejected("kdf.iterations") { SecurityPolicy(kdf = KdfParams(65_536, 2, 1)) }
    }

    @Test
    fun `kdf parallelism at the limit is accepted and one step below is rejected`() {
        assertNotNull(SecurityPolicy(kdf = KdfParams(65_536, 3, 1)))
        assertRejected("kdf.parallelism") { SecurityPolicy(kdf = KdfParams(65_536, 3, 0)) }
    }

    @Test
    fun `exportKdf memory at the limit is accepted and one step below is rejected`() {
        assertNotNull(SecurityPolicy(exportKdf = KdfParams(262_144, 4, 1)))
        assertRejected("exportKdf.memoryKiB", "262143") { SecurityPolicy(exportKdf = KdfParams(262_143, 4, 1)) }
    }

    @Test
    fun `exportKdf iterations at the limit are accepted and one step below is rejected`() {
        assertNotNull(SecurityPolicy(exportKdf = KdfParams(262_144, 4, 1)))
        assertRejected("exportKdf.iterations") { SecurityPolicy(exportKdf = KdfParams(262_144, 3, 1)) }
    }

    @Test
    fun `exportKdf parallelism at the limit is accepted and one step below is rejected`() {
        assertNotNull(SecurityPolicy(exportKdf = KdfParams(262_144, 4, 1)))
        assertRejected("exportKdf.parallelism") { SecurityPolicy(exportKdf = KdfParams(262_144, 4, 0)) }
    }

    @Test
    fun `export derivation cheaper than the PIN derivation is rejected`() {
        // 300 000 KiB for the PIN with the default export (262 144 KiB) leaves the export cheaper.
        assertRejected("exportKdf.memoryKiB") { SecurityPolicy(kdf = KdfParams(300_000, 3, 1)) }
    }

    @Test
    fun `export memory equal to the PIN memory is accepted and one step less is rejected`() {
        assertNotNull(
            SecurityPolicy(kdf = KdfParams(262_144, 3, 1), exportKdf = KdfParams(262_144, 4, 1)),
        )
        assertRejected("exportKdf.memoryKiB") {
            SecurityPolicy(kdf = KdfParams(262_145, 3, 1), exportKdf = KdfParams(262_144, 4, 1))
        }
    }

    @Test
    fun `stricter derivation is accepted`() {
        val policy = SecurityPolicy(kdf = KdfParams(131_072, 4, 1))

        assertEquals(131_072, policy.kdf.memoryKiB)
        assertEquals(4, policy.kdf.iterations)
    }

    // --- Attempt and timing limits ---

    @Test
    fun `pinLength other than 6 is rejected on both sides`() {
        assertRejected("pinLength", "5") { SecurityPolicy(pinLength = 5) }
        assertRejected("pinLength", "7") { SecurityPolicy(pinLength = 7) }
    }

    @Test
    fun `freeAttempts accepts 1 to 5 and rejects 0 and 6`() {
        assertNotNull(SecurityPolicy(freeAttempts = 1))
        assertNotNull(SecurityPolicy(freeAttempts = 3))
        assertNotNull(SecurityPolicy(freeAttempts = 5))
        assertRejected("freeAttempts") { SecurityPolicy(freeAttempts = 0) }
        assertRejected("freeAttempts") { SecurityPolicy(freeAttempts = 6) }
        assertRejected("freeAttempts") { SecurityPolicy(freeAttempts = -1) }
    }

    @Test
    fun `lockout schedule must have the default length`() {
        assertRejected("lockoutSchedule") { SecurityPolicy(lockoutSchedule = default.lockoutSchedule.dropLast(1)) }
        assertRejected("lockoutSchedule") { SecurityPolicy(lockoutSchedule = default.lockoutSchedule + 2.hours) }
        assertRejected("lockoutSchedule") { SecurityPolicy(lockoutSchedule = emptyList()) }
    }

    @Test
    fun `every lockout wait is checked at its limit and one step below`() {
        default.lockoutSchedule.indices.forEach { index ->
            val atLimit = default.lockoutSchedule.toMutableList()
            assertNotNull(SecurityPolicy(lockoutSchedule = atLimit))

            val longer = default.lockoutSchedule.toMutableList().also { it[index] += 1.milliseconds }
            assertNotNull(SecurityPolicy(lockoutSchedule = longer))

            val shorter = default.lockoutSchedule.toMutableList().also { it[index] -= 1.milliseconds }
            assertRejected("lockoutSchedule") { SecurityPolicy(lockoutSchedule = shorter) }
        }
    }

    @Test
    fun `shorter first lockout wait is rejected`() {
        val schedule = listOf(10.seconds) + default.lockoutSchedule.drop(1)

        assertRejected("lockoutSchedule", "10") { SecurityPolicy(lockoutSchedule = schedule) }
    }

    @Test
    fun `longer lockout waits are accepted`() {
        val schedule = default.lockoutSchedule.map { it * 2 }

        assertEquals(schedule, SecurityPolicy(lockoutSchedule = schedule).lockoutSchedule)
    }

    @Test
    fun `wipeAtAttempt must be above freeAttempts and at most 10`() {
        assertNotNull(SecurityPolicy(freeAttempts = 5, wipeAtAttempt = 6))
        assertNotNull(SecurityPolicy(freeAttempts = 5, wipeAtAttempt = 10))
        assertRejected("wipeAtAttempt") { SecurityPolicy(freeAttempts = 5, wipeAtAttempt = 5) }
        assertRejected("wipeAtAttempt") { SecurityPolicy(freeAttempts = 5, wipeAtAttempt = 11) }
        assertNotNull(SecurityPolicy(freeAttempts = 3, wipeAtAttempt = 4))
        assertRejected("wipeAtAttempt") { SecurityPolicy(freeAttempts = 3, wipeAtAttempt = 3) }
    }

    @Test
    fun `revealDuration is above zero and at most the default`() {
        assertNotNull(SecurityPolicy(revealDuration = 1.milliseconds))
        assertNotNull(SecurityPolicy(revealDuration = 15.seconds))
        assertRejected("revealDuration") { SecurityPolicy(revealDuration = Duration.ZERO) }
        assertRejected("revealDuration") { SecurityPolicy(revealDuration = (-1).seconds) }
        assertRejected("revealDuration") { SecurityPolicy(revealDuration = 15.seconds + 1.milliseconds) }
        assertRejected("revealDuration") { SecurityPolicy(revealDuration = Duration.INFINITE) }
    }

    @Test
    fun `authTokenTtl is above zero and at most the default`() {
        assertNotNull(SecurityPolicy(authTokenTtl = 1.milliseconds))
        assertNotNull(SecurityPolicy(authTokenTtl = 30.seconds))
        assertRejected("authTokenTtl") { SecurityPolicy(authTokenTtl = Duration.ZERO) }
        assertRejected("authTokenTtl") { SecurityPolicy(authTokenTtl = 30.seconds + 1.milliseconds) }
    }

    @Test
    fun `minExportPasswordLength accepts 12 and rejects 11`() {
        assertNotNull(SecurityPolicy(minExportPasswordLength = 12))
        assertNotNull(SecurityPolicy(minExportPasswordLength = 20))
        assertRejected("minExportPasswordLength", "11") { SecurityPolicy(minExportPasswordLength = 11) }
        assertRejected("minExportPasswordLength", "8") { SecurityPolicy(minExportPasswordLength = 8) }
    }

    @Test
    fun `every auto-lock and clipboard timeout is accepted`() {
        AutoLockTimeout.entries.forEach { assertEquals(it, SecurityPolicy(defaultAutoLock = it).defaultAutoLock) }
        ClipboardTimeout.entries.forEach {
            assertEquals(it, SecurityPolicy(defaultClipboardTimeout = it).defaultClipboardTimeout)
        }
    }

    @Test
    fun `enum durations match the catalog`() {
        assertEquals(
            listOf(30.seconds, 1.minutes, 5.minutes, 15.minutes),
            AutoLockTimeout.entries.map { it.duration },
        )
        assertEquals(listOf(15.seconds, 30.seconds, 60.seconds), ClipboardTimeout.entries.map { it.duration })
    }

    @Test
    fun `copy cannot be used to relax a policy`() {
        assertThrows(IllegalArgumentException::class.java) { default.copy(freeAttempts = 6) }
        assertThrows(IllegalArgumentException::class.java) { default.copy(kdf = KdfParams(1, 1, 1)) }
    }

    @Test
    fun `KdfParams defaults match the catalog`() {
        assertEquals(KdfParams(65_536, 3, 1), KdfParams.DEFAULT)
        assertEquals(KdfParams(262_144, 4, 1), KdfParams.EXPORT_DEFAULT)
    }
}
