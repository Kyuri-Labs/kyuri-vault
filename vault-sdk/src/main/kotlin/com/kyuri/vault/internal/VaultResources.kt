package com.kyuri.vault.internal

import com.kyuri.vault.internal.crypto.KeyHierarchy
import com.kyuri.vault.internal.crypto.VaultKeyWrapper
import com.kyuri.vault.internal.keys.KeysStorage
import com.kyuri.vault.internal.keystore.KeystoreKey
import com.kyuri.vault.internal.keystore.MacKeystoreKey
import com.kyuri.vault.internal.storage.DatabaseOpener
import com.kyuri.vault.internal.storage.VaultFiles

/**
 * What the vault touches on the device: `vault.keys`, the database files, the two Keystore keys and the key
 * hierarchy that uses them. They are resolved lazily on `io` (building the paths can create directories) and are
 * interfaces or injectable so that unit tests can replace the file system, the Keystore and the native Argon2.
 */
@Suppress("LongParameterList") // one member per device resource, built together in one place
internal class VaultResources(
    val keys: KeysStorage,
    val databaseFiles: VaultFiles,
    val pinKey: KeystoreKey,
    val attemptsKey: MacKeystoreKey,
    val hierarchy: KeyHierarchy,
    val wrapper: VaultKeyWrapper = VaultKeyWrapper(),
    val databaseOpener: DatabaseOpener = DatabaseOpener.Unavailable,
)
