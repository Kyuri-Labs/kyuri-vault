package com.kyuri.vault.internal.keys

import com.kyuri.vault.policy.AutoLockTimeout
import com.kyuri.vault.policy.SecurityPolicy
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class KeysFileRecordTest {
    @Test
    fun `toString shows nothing`() {
        assertEquals("KeysFileRecord(***)", sampleRecord(biometric = true).toString())
    }

    @Test
    fun `equality compares array contents and hash codes agree`() {
        assertEquals(sampleRecord(), sampleRecord())
        assertEquals(sampleRecord().hashCode(), sampleRecord().hashCode())
        assertNotEquals(sampleRecord(), sampleRecord(biometric = true))
        assertNotEquals(sampleRecord(), sampleRecord().copy(failedAttempts = 8))
        assertNotEquals(sampleRecord(), sampleRecord().copy(attemptsMac = ByteArray(32)))
        assertNotEquals(sampleRecord(), sampleRecord().copy(autoLock = AutoLockTimeout.SECONDS_30))
        @Suppress("EqualsNullCall") // deliberately exercises equals(null) to cover the null branch of equals
        val equalsNull = sampleRecord().equals(null)
        assertFalse(equalsNull)
        assertFalse(sampleRecord().equals("x"))
    }

    @Test
    fun `the constructor copies its arrays so later changes do not reach the record`() {
        val salt = ByteArray(16) { 5 }
        val mac = ByteArray(32) { 6 }
        val record = KeysFileRecord(
            salt, sampleRecord().kdf, ByteArray(61), null, 0, 0, 0, false,
            AutoLockTimeout.MINUTE_1, sampleRecord().clipboardTimeout, 0, mac,
        )
        salt.fill(0)
        mac.fill(0)
        assertArrayEquals(ByteArray(16) { 5 }, record.kdfSalt)
        assertArrayEquals(ByteArray(32) { 6 }, record.attemptsMac)
    }

    @Test
    fun `copy changes only the named fields and never shares arrays`() {
        val original = sampleRecord(biometric = true)
        val changed = original.copy(failedAttempts = 9, lockoutRemainingMs = 5)
        assertEquals(9, changed.failedAttempts)
        assertEquals(5, changed.lockoutRemainingMs)
        assertArrayEquals(original.kdfSalt, changed.kdfSalt)
        assertFalse(original.kdfSalt === changed.kdfSalt)
        assertFalse(original.vkWrappedByPin === changed.vkWrappedByPin)
        assertEquals(7, original.failedAttempts)
    }

    @Test
    fun `limits come from the lockout schedule of the policy`() {
        val limits = KeysFileLimits.from(SecurityPolicy.DEFAULT)
        assertEquals(5, limits.stepCount)
        assertEquals(1.hours.inWholeMilliseconds, limits.maxLockoutWaitMs)
        val longer = KeysFileLimits.from(
            SecurityPolicy(lockoutSchedule = listOf(30.seconds, 1.minutes, 5.minutes, 15.minutes, 2.hours)),
        )
        assertEquals(2.hours.inWholeMilliseconds, longer.maxLockoutWaitMs)
        assertEquals(5, longer.stepCount)
    }
}
