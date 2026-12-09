package com.kyuri.vault.policy

import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val PIN_LENGTH = 6
private const val MAX_FREE_ATTEMPTS = 5
private const val MAX_WIPE_ATTEMPT = 10
private const val MIN_EXPORT_PASSWORD_LENGTH = 12
private const val MIN_PIN_KDF_MEMORY_KIB = 65_536
private const val MIN_PIN_KDF_ITERATIONS = 3
private const val MIN_EXPORT_KDF_MEMORY_KIB = 262_144
private const val MIN_EXPORT_KDF_ITERATIONS = 4
private const val MIN_PARALLELISM = 1
private val MAX_REVEAL_DURATION: Duration = 15.seconds
private val MAX_AUTH_TOKEN_TTL: Duration = 30.seconds

// Shortest allowed waits after the free attempts; an app may only lengthen them.
private val MIN_LOCKOUT_SCHEDULE: List<Duration> = listOf(30.seconds, 1.minutes, 5.minutes, 15.minutes, 1.hours)

/**
 * Every security rule of the SDK in one value. The app may tighten the defaults and never relax them: building a
 * policy below [MINIMUMS] throws `IllegalArgumentException`, a programming error. The message names the offending
 * field and never its value.
 *
 * Accepted values:
 * - [pinLength] exactly 6;
 * - [freeAttempts] from 1 to 5;
 * - [lockoutSchedule] as long as the default, each wait at least the default one;
 * - [wipeAtAttempt] above [freeAttempts] and at most 10;
 * - [revealDuration] above zero and at most 15 seconds;
 * - [authTokenTtl] above zero and at most 30 seconds;
 * - [kdf] at least 65 536 KiB, 3 iterations and parallelism 1;
 * - [exportKdf] at least 262 144 KiB, 4 iterations, parallelism 1 and as much memory as [kdf];
 * - [minExportPasswordLength] at least 12;
 * - [defaultAutoLock] and [defaultClipboardTimeout] any enum value, because the user can choose any of them.
 *
 * It is a `data class` over immutable values (the schedule is a `List`), so equality is structural.
 */
public data class SecurityPolicy(
    val pinLength: Int = PIN_LENGTH,
    val freeAttempts: Int = MAX_FREE_ATTEMPTS,
    val lockoutSchedule: List<Duration> = MIN_LOCKOUT_SCHEDULE,
    val wipeAtAttempt: Int = MAX_WIPE_ATTEMPT,
    val defaultAutoLock: AutoLockTimeout = AutoLockTimeout.MINUTE_1,
    val defaultClipboardTimeout: ClipboardTimeout = ClipboardTimeout.SECONDS_30,
    val revealDuration: Duration = MAX_REVEAL_DURATION,
    val authTokenTtl: Duration = MAX_AUTH_TOKEN_TTL,
    val kdf: KdfParams = KdfParams.DEFAULT,
    val exportKdf: KdfParams = KdfParams.EXPORT_DEFAULT,
    val minExportPasswordLength: Int = MIN_EXPORT_PASSWORD_LENGTH,
) {
    init {
        require(pinLength == PIN_LENGTH) { "pinLength must be exactly $PIN_LENGTH" }
        require(freeAttempts in 1..MAX_FREE_ATTEMPTS) { "freeAttempts is out of range" }
        require(lockoutSchedule.size == MIN_LOCKOUT_SCHEDULE.size) { "lockoutSchedule has the wrong length" }
        require(lockoutSchedule.indices.all { lockoutSchedule[it] >= MIN_LOCKOUT_SCHEDULE[it] }) {
            "lockoutSchedule has a wait below the minimum"
        }
        require(wipeAtAttempt > freeAttempts) { "wipeAtAttempt must be above freeAttempts" }
        require(wipeAtAttempt <= MAX_WIPE_ATTEMPT) { "wipeAtAttempt is above the maximum" }
        require(revealDuration > Duration.ZERO && revealDuration <= MAX_REVEAL_DURATION) {
            "revealDuration is out of range"
        }
        require(authTokenTtl > Duration.ZERO && authTokenTtl <= MAX_AUTH_TOKEN_TTL) {
            "authTokenTtl is out of range"
        }
        require(kdf.memoryKiB >= MIN_PIN_KDF_MEMORY_KIB) { "kdf.memoryKiB is below the minimum" }
        require(kdf.iterations >= MIN_PIN_KDF_ITERATIONS) { "kdf.iterations is below the minimum" }
        require(kdf.parallelism >= MIN_PARALLELISM) { "kdf.parallelism is below the minimum" }
        require(exportKdf.memoryKiB >= MIN_EXPORT_KDF_MEMORY_KIB) { "exportKdf.memoryKiB is below the minimum" }
        require(exportKdf.iterations >= MIN_EXPORT_KDF_ITERATIONS) { "exportKdf.iterations is below the minimum" }
        require(exportKdf.parallelism >= MIN_PARALLELISM) { "exportKdf.parallelism is below the minimum" }
        require(exportKdf.memoryKiB >= kdf.memoryKiB) { "exportKdf.memoryKiB must not be below kdf.memoryKiB" }
        require(minExportPasswordLength >= MIN_EXPORT_PASSWORD_LENGTH) {
            "minExportPasswordLength is below the minimum"
        }
    }

    public companion object {
        /** The secure defaults. */
        public val DEFAULT: SecurityPolicy = SecurityPolicy()

        /** The weakest accepted policy; equal to [DEFAULT]. */
        public val MINIMUMS: SecurityPolicy = DEFAULT
    }
}
