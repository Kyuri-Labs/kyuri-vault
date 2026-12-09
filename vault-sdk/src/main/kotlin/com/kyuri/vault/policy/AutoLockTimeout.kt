package com.kyuri.vault.policy

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Idle time after which the vault locks itself. */
public enum class AutoLockTimeout(public val duration: Duration) {
    /** 30 seconds. */
    SECONDS_30(30.seconds),

    /** 1 minute. */
    MINUTE_1(1.minutes),

    /** 5 minutes. */
    MINUTES_5(5.minutes),

    /** 15 minutes. */
    MINUTES_15(15.minutes),
}
