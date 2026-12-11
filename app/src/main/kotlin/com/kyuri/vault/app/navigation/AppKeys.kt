package com.kyuri.vault.app.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * The top-level screen groups. Each one corresponds to exactly one kind of
 * [com.kyuri.vault.VaultState]; the mapping lives in [rootKeyFor].
 */
enum class TopLevel { SPLASH, CREATE, UNLOCK, VAULT, UNRECOVERABLE }

/**
 * Every navigation key of the app. Keys are `@Serializable` data objects or classes, never route
 * strings, and they never carry secrets (no PIN digits, entry content or keys): a key may be
 * written to saved state, so it must be safe there.
 *
 * [topLevel] ties a key to the vault state that owns it, so an event that arrives late (for
 * example a click after the vault locked) cannot push a key onto the wrong stack.
 */
@Serializable
sealed interface AppKey : NavKey {
    val topLevel: TopLevel
}

/** Neutral splash shown while the vault is `Initializing`. */
@Serializable
data object Splash : AppKey {
    override val topLevel: TopLevel get() = TopLevel.SPLASH
}

/** First step of the creation flow: "Ingresa PIN" ("Enter PIN"). */
@Serializable
data object CreateEnterPin : AppKey {
    override val topLevel: TopLevel get() = TopLevel.CREATE
}

/** Second step of the creation flow: "Confirma PIN" ("Confirm PIN"). */
@Serializable
data object CreateConfirmPin : AppKey {
    override val topLevel: TopLevel get() = TopLevel.CREATE
}

/** Last step of the creation flow: the non-recovery warning. */
@Serializable
data object CreateWarning : AppKey {
    override val topLevel: TopLevel get() = TopLevel.CREATE
}

/** The unlock screen shown while the vault is `Locked`. */
@Serializable
data object Unlock : AppKey {
    override val topLevel: TopLevel get() = TopLevel.UNLOCK
}

/** The vault screen shown while the vault is `Unlocked`. */
@Serializable
data object Vault : AppKey {
    override val topLevel: TopLevel get() = TopLevel.VAULT
}

/** The Register screen (a new entry), reached from [Vault]. Discarded with the rest of the stack on a lock. */
@Serializable
data object EntryCreate : AppKey {
    override val topLevel: TopLevel get() = TopLevel.VAULT
}

/**
 * The Detail screen of one entry, reached from [Vault]. [id] is the entry id (a random UUID, not a secret), so the
 * key is safe in saved state.
 */
@Serializable
data class EntryDetail(val id: String) : AppKey {
    override val topLevel: TopLevel get() = TopLevel.VAULT
}

/** Explanation shown while the vault is `Unrecoverable`, with the erase and restore options. */
@Serializable
data object Unrecoverable : AppKey {
    override val topLevel: TopLevel get() = TopLevel.UNRECOVERABLE
}

/** Destructive erase confirmation, reached from [Unrecoverable]. */
@Serializable
data object UnrecoverableErase : AppKey {
    override val topLevel: TopLevel get() = TopLevel.UNRECOVERABLE
}

/** "Not available yet" destination for restoring a backup, reached from [Unrecoverable]. */
@Serializable
data object RestorePending : AppKey {
    override val topLevel: TopLevel get() = TopLevel.UNRECOVERABLE
}
