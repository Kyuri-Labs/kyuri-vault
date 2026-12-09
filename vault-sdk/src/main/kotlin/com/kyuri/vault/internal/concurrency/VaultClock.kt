package com.kyuri.vault.internal.concurrency

import android.os.SystemClock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** Time source of the SDK; replaced in tests so timing behavior never depends on real time. */
internal interface VaultClock {
    /** Monotonic time since boot; the only source for security decisions such as lockout. */
    fun elapsedRealtime(): Duration

    /** Wall-clock time; informational only, the user can change it. */
    fun now(): Instant

    companion object {
        /** Production clock backed by [SystemClock] and the system wall clock. */
        val System: VaultClock =
            object : VaultClock {
                override fun elapsedRealtime(): Duration = SystemClock.elapsedRealtime().milliseconds

                override fun now(): Instant = Instant.fromEpochMilliseconds(java.lang.System.currentTimeMillis())
            }
    }
}
