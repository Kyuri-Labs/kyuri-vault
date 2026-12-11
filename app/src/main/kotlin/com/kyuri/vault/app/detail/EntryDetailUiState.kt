package com.kyuri.vault.app.detail

import androidx.compose.runtime.Immutable
import com.kyuri.vault.entries.EntryDetail

/**
 * Everything the Detail screen draws. Immutable; the ViewModel replaces it whole. It holds an [EntryDetail], which
 * carries `SecretRef`s only: no secret value is ever read, so none can be here.
 */
@Immutable
internal data class EntryDetailUiState(
    val content: DetailContent = DetailContent.Loading,
    /** A delete is running: the button is disabled and back is ignored. */
    val deleting: Boolean = false,
    val deleteError: DeleteError? = null,
    /** The screen has nothing left to show (deleted, or the entry is gone): it goes back to the Vault. */
    val finished: Boolean = false,
)

/** The body of the Detail screen. Exactly one applies at a time. */
@Immutable
internal sealed interface DetailContent {
    data object Loading : DetailContent

    /** The entry could not be read for a reason other than being gone or the vault being locked. */
    data object LoadFailed : DetailContent

    data class Loaded(val detail: EntryDetail) : DetailContent
}

/** Why a deletion failed, without detail. Mapped to a string resource in the UI. */
internal enum class DeleteError {
    /** The vault locked while deleting; the screen is being dropped. */
    LOCKED,

    /** Any other failure. The entry is still there. */
    FAILED,
}
