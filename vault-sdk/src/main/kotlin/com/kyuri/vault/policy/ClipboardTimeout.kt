package com.kyuri.vault.policy

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Time after which the SDK clears what it copied to the clipboard. */
public enum class ClipboardTimeout(public val duration: Duration) {
    /** 15 seconds. */
    SECONDS_15(15.seconds),

    /** 30 seconds. */
    SECONDS_30(30.seconds),

    /** 60 seconds. */
    SECONDS_60(60.seconds),
}
