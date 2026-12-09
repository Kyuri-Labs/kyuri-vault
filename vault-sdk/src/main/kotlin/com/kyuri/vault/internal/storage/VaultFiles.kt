package com.kyuri.vault.internal.storage

import java.io.File

/** Locates the vault files on disk. Names come from `docs/architecture/oss-local-database.md`. */
internal class VaultFiles(
    private val keysFile: File,
    private val databaseFile: File,
) {
    /** Blocking disk access: call only from the `io` dispatcher. */
    fun anyExists(): Boolean = keysFile.exists() || databaseFile.exists()
}
