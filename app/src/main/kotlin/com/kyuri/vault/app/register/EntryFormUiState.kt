package com.kyuri.vault.app.register

import androidx.compose.runtime.Immutable
import com.kyuri.vault.entries.DraftField
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.entries.FieldWarning
import com.kyuri.vault.entries.ValidationError
import com.kyuri.vault.entries.WifiSecurity

/**
 * Everything the Register screen draws, except the text of the secret fields, which live in [EntryFormSecrets] and
 * never enter this class. Immutable; the ViewModel replaces it whole.
 *
 * The non-secret fields are plain strings. Nothing here is saved to `SavedStateHandle`: a process death also ends
 * the unlocked session, so the form would be discarded by the lock anyway.
 */
@Immutable
internal data class EntryFormUiState(
    val type: EntryType = EntryType.LOGIN,
    /** Name of a login, card or network, or the title of a note. Kept when the type changes. */
    val name: String = "",
    val username: String = "",
    val holder: String = "",
    val expiry: String = "",
    /** `null` until the user picks one. */
    val security: WifiSecurity? = null,
    /** The first error of every field, as the SDK reported it. Use [visibleError] to draw it. */
    val errors: Map<DraftField, ValidationError> = emptyMap(),
    val warnings: List<FieldWarning> = emptyList(),
    /** Fields the user has edited. An error is shown only on a touched field, so a fresh form shows none. */
    val touched: Set<DraftField> = emptySet(),
    /** No error: the SDK would accept this draft. Warnings never block. */
    val canSave: Boolean = false,
    /** True when the user typed or chose something, so leaving needs a confirmation. */
    val isDirty: Boolean = false,
    /** UTF-8 size of the note, for the counter. Display only; the SDK enforces the limit. */
    val noteBytes: Int = 0,
    val saving: Boolean = false,
    val saveError: SaveError? = null,
    /** The entry was stored: the screen goes back to the Vault. */
    val saved: Boolean = false,
) {
    /**
     * The error to draw on [field], or `null`. A field shows its error once it was touched. The Wi-Fi security row
     * has no text to touch, so it shows "choose one" as soon as any other field was edited.
     */
    fun visibleError(field: DraftField): ValidationError? {
        val show = field in touched || (field == DraftField.WIFI_SECURITY && touched.isNotEmpty())
        return if (show) errors[field] else null
    }

    /** The warning on [field], or `null`. Warnings are always shown: they carry no "untouched" noise. */
    fun warningOn(field: DraftField) = warnings.firstOrNull { it.field == field }?.warning
}

/** Why saving failed, without any detail. Mapped to a string resource in the UI. */
internal enum class SaveError {
    /** `Storage(DISK_FULL)`. */
    DISK_FULL,

    /** Any other storage error. */
    STORAGE,

    /** The vault locked while saving; the form is being discarded. */
    LOCKED,

    /** Any other failure. */
    FAILED,
}

/** UTF-8 limit of a note, `64 KiB`, used only to draw the counter; the SDK validates the real rule. */
internal const val NOTE_LIMIT_BYTES = 64 * 1024
