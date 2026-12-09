package com.kyuri.vault.policy

/**
 * Argon2id cost parameters: [memoryKiB] of memory, [iterations] passes and [parallelism] lanes.
 *
 * Plain values; [SecurityPolicy] validates them against the minimums of the PIN and export derivations.
 */
public data class KdfParams(val memoryKiB: Int, val iterations: Int, val parallelism: Int) {
    public companion object {
        /** PIN derivation: 65 536 KiB, 3 iterations, parallelism 1. */
        public val DEFAULT: KdfParams = KdfParams(memoryKiB = 65_536, iterations = 3, parallelism = 1)

        /** Backup export derivation: 262 144 KiB, 4 iterations, parallelism 1. */
        public val EXPORT_DEFAULT: KdfParams = KdfParams(memoryKiB = 262_144, iterations = 4, parallelism = 1)
    }
}
