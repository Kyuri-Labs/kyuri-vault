package com.kyuri.vault

import com.kyuri.vault.policy.SecurityPolicy

private const val DEFAULT_DATABASE_NAME = "kyuri_vault.db"

/**
 * Configuration of the single [KyuriVault] of a process: the [policy] that enforces every security rule and
 * the [databaseName] of the encrypted database.
 *
 * Equality is structural over the public fields (the policy field by field, lists element by element), so two
 * separately built configurations with the same values are equal and have the same hash code. No field may be
 * an array or a type with identity equality.
 *
 * The first [KyuriVault.create] call fixes the configuration for the process. Calling it again with a different
 * configuration throws `IllegalStateException`: that is a programming error, not a recoverable failure.
 */
public data class VaultConfig(
    val policy: SecurityPolicy = SecurityPolicy.DEFAULT,
    val databaseName: String = DEFAULT_DATABASE_NAME,
)
