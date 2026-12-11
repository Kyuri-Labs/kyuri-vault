package com.kyuri.vault.app.register

import androidx.annotation.StringRes
import com.kyuri.vault.app.R
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.entries.ValidationError
import com.kyuri.vault.entries.ValidationWarning

/**
 * The message of each validation error. The ViewModel keeps the typed error and the UI resolves this resource, so no
 * `Resources` reach the ViewModel. A map keeps the function small; `EntryFormStringsTest` fails when a new SDK error
 * has no entry, so none is shown as a crash at runtime.
 */
internal val ERROR_MESSAGES: Map<ValidationError, Int> = mapOf(
    ValidationError.NameRequired to R.string.entry_form_error_name_required,
    ValidationError.NameTooLong to R.string.entry_form_error_name_too_long,
    ValidationError.UsernameTooLong to R.string.entry_form_error_username_too_long,
    ValidationError.PasswordRequired to R.string.entry_form_error_password_required,
    ValidationError.PasswordTooLong to R.string.entry_form_error_password_too_long,
    ValidationError.HolderRequired to R.string.entry_form_error_holder_required,
    ValidationError.CardNumberInvalid to R.string.entry_form_error_card_number_invalid,
    ValidationError.ExpiryInvalid to R.string.entry_form_error_expiry_invalid,
    ValidationError.CvvInvalid to R.string.entry_form_error_cvv_invalid,
    ValidationError.SecurityRequired to R.string.entry_form_error_security_required,
    ValidationError.WifiPasswordRequired to R.string.entry_form_error_wifi_password_required,
    ValidationError.WifiPasswordInvalid to R.string.entry_form_error_wifi_password_invalid,
    ValidationError.ContentRequired to R.string.entry_form_error_content_required,
    ValidationError.ContentTooLong to R.string.entry_form_error_content_too_long,
    ValidationError.InvalidCharacters to R.string.entry_form_error_invalid_characters,
)

/** The message of a validation [ValidationError]; [type] only picks "título" over "nombre" for a note's name. */
@StringRes
internal fun ValidationError.messageRes(type: EntryType): Int =
    if (this == ValidationError.NameRequired && type == EntryType.NOTE) {
        R.string.entry_form_error_title_required
    } else {
        ERROR_MESSAGES.getValue(this)
    }

/** The message of a validation warning. */
@StringRes
internal fun ValidationWarning.messageRes(): Int = when (this) {
    ValidationWarning.CardExpired -> R.string.entry_form_warning_card_expired
    ValidationWarning.WepObsolete -> R.string.entry_form_warning_wep_obsolete
}

/** The message of a failed save. */
@StringRes
internal fun SaveError.messageRes(): Int = when (this) {
    SaveError.DISK_FULL -> R.string.entry_form_save_error_disk_full
    SaveError.STORAGE, SaveError.FAILED -> R.string.entry_form_save_error_failed
    SaveError.LOCKED -> R.string.entry_form_save_error_locked
}

/** Title of the screen for the selected type. */
@StringRes
internal fun EntryType.formTitleRes(): Int = when (this) {
    EntryType.LOGIN -> R.string.entry_form_title_login
    EntryType.CARD -> R.string.entry_form_title_card
    EntryType.WIFI -> R.string.entry_form_title_wifi
    EntryType.NOTE -> R.string.entry_form_title_note
}
