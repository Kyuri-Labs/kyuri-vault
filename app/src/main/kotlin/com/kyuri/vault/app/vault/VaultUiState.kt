package com.kyuri.vault.app.vault

import androidx.compose.runtime.Immutable
import com.kyuri.vault.app.messages.UserMessage
import com.kyuri.vault.entries.EntrySummary
import com.kyuri.vault.entries.EntryType

/** Everything the Vault screen draws. Immutable; the ViewModel replaces it whole. */
@Immutable
internal data class VaultUiState(
    /** What the search box holds. Not a secret. */
    val searchText: String = "",
    /** The selected type of the filter row; `null` is "Todos" ("All"). */
    val typeFilter: EntryType? = null,
    val content: VaultContent = VaultContent.Loading,
    /** A notice to show once, or `null`. */
    val message: UserMessage? = null,
)

/** The body of the Vault screen. Exactly one applies at a time. */
@Immutable
internal sealed interface VaultContent {
    /** Nothing was emitted yet. */
    data object Loading : VaultContent

    /** The vault has no entries at all. */
    data object EmptyVault : VaultContent

    /** The vault has entries but none matches the search and the type filter. */
    data object NoResults : VaultContent

    /** The SDK could not open or read the database. Never shown as an empty vault. */
    data object ReadFailed : VaultContent

    /** The entries that match, newest change first. */
    data class Entries(val items: List<EntrySummary>) : VaultContent
}

/** True when the vault has entries and was read: the filter row and the create button next to "lock" are shown. */
internal val VaultContent.hasEntries: Boolean
    get() = this is VaultContent.Entries || this is VaultContent.NoResults
