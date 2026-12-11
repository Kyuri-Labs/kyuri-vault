package com.kyuri.vault.entries

/**
 * Result of [EntryRepository.validate]: every error and every warning of a draft, with no secret value.
 *
 * Reports from the SDK list errors in the order of the form fields.
 */
public data class ValidationReport(
    /** Problems that prevent saving. */
    val errors: List<FieldError>,
    /** Problems that do not prevent saving. */
    val warnings: List<FieldWarning>,
) {
    /** True when there is no error; warnings never block saving. */
    public val canSave: Boolean get() = errors.isEmpty()
}

/** An [error] on one [field]. */
public data class FieldError(val field: DraftField, val error: ValidationError)

/** A [warning] on one [field]. */
public data class FieldWarning(val field: DraftField, val warning: ValidationWarning)

/** The fields of the entry forms. */
public enum class DraftField {
    /** Name, card name, network name or note title. */
    NAME,

    /** Username of a login. */
    USERNAME,

    /** Password of a login. */
    PASSWORD,

    /** Cardholder. */
    CARD_HOLDER,

    /** Card number. */
    CARD_NUMBER,

    /** Card expiry date. */
    CARD_EXPIRY,

    /** Card CVV. */
    CARD_CVV,

    /** Wi-Fi security mode. */
    WIFI_SECURITY,

    /** Wi-Fi password. */
    WIFI_PASSWORD,

    /** Content of a note. */
    NOTE_CONTENT,
}

/** Why a draft cannot be saved. Same codes as section 6 of the local database document. */
public enum class ValidationError {
    /** The name is empty. */
    NameRequired,

    /** The name has more than 100 characters. */
    NameTooLong,

    /** The username has more than 256 characters. */
    UsernameTooLong,

    /** The password is empty. */
    PasswordRequired,

    /** The password has more than 1,024 characters. */
    PasswordTooLong,

    /** The cardholder is empty. */
    HolderRequired,

    /** The card number is not 12 to 19 digits or fails the Luhn check. */
    CardNumberInvalid,

    /** The expiry date is not a valid month and year. */
    ExpiryInvalid,

    /** The CVV is not 3 or 4 digits. */
    CvvInvalid,

    /** No Wi-Fi security mode was chosen. */
    SecurityRequired,

    /** The Wi-Fi network needs a password. */
    WifiPasswordRequired,

    /** The Wi-Fi password is not valid for the mode. */
    WifiPasswordInvalid,

    /** The note is empty. */
    ContentRequired,

    /** The note is longer than 64 KiB. */
    ContentTooLong,

    /**
     * The field holds malformed UTF-16 (an unpaired surrogate, which only arrives by pasting broken text), so it
     * cannot be stored exactly as typed. The error names the field only, never its content or position.
     */
    InvalidCharacters,
}

/** A problem that does not block saving. */
public enum class ValidationWarning {
    /** The card has already expired. */
    CardExpired,

    /** WEP is obsolete and insecure. */
    WepObsolete,
}
