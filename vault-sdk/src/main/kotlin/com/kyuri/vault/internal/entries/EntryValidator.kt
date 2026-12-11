package com.kyuri.vault.internal.entries

import com.kyuri.vault.entries.CardExpiry
import com.kyuri.vault.entries.DraftField
import com.kyuri.vault.entries.EntryDraft
import com.kyuri.vault.entries.FieldError
import com.kyuri.vault.entries.FieldWarning
import com.kyuri.vault.entries.ValidationError
import com.kyuri.vault.entries.ValidationReport
import com.kyuri.vault.entries.ValidationWarning
import com.kyuri.vault.entries.WifiSecurity
import com.kyuri.vault.secrets.SecretValue
import java.time.YearMonth

/**
 * The rules of `oss-local-database.md` section 6 (design D7 and D12). Pure and non-suspend: it reads only the draft
 * and the month of [currentMonth], which is injected so the expiry rule never depends on the real clock in tests.
 * Secret values are read inside [SecretValue.useChars]: lengths, digits and byte counts are computed from the
 * characters in place, so no `String` or copy of a secret exists. Errors are listed in the order of the form fields.
 *
 * A text field with an unpaired surrogate, secret or not, gets [ValidationError.InvalidCharacters] and no other
 * error: it could not be stored exactly as typed. The error names the field only.
 *
 * Lengths count characters as Unicode code points, the same unit SQLite's `length()` uses in the trigger rules, so a
 * draft that validates is never rejected by the database.
 */
internal class EntryValidator(private val currentMonth: () -> YearMonth) {
    fun validate(draft: EntryDraft): ValidationReport {
        val errors = mutableListOf<FieldError>()
        val warnings = mutableListOf<FieldWarning>()
        when (draft) {
            is EntryDraft.Login -> validateLogin(draft, errors)
            is EntryDraft.Card -> validateCard(draft, errors, warnings)
            is EntryDraft.Wifi -> validateWifi(draft, errors, warnings)
            is EntryDraft.Note -> validateNote(draft, errors)
        }
        return ValidationReport(errors, warnings)
    }

    /** True when the card expired before the current month: it is valid through the last day of its month. */
    fun isExpired(expiry: CardExpiry): Boolean = YearMonth.of(expiry.year, expiry.month) < currentMonth()

    private fun validateLogin(draft: EntryDraft.Login, errors: MutableList<FieldError>) {
        checkName(draft.name, errors)
        val username = draft.username
        if (username != null) {
            when {
                hasUnpairedSurrogate(username) -> errors.invalid(DraftField.USERNAME)
                username.codePointLength() > MAX_USERNAME ->
                    errors += FieldError(DraftField.USERNAME, ValidationError.UsernameTooLong)
            }
        }
        draft.password.useChars { chars ->
            val length = Character.codePointCount(chars, 0, chars.size)
            when {
                hasUnpairedSurrogate(chars) -> errors.invalid(DraftField.PASSWORD)
                length < 1 -> errors += FieldError(DraftField.PASSWORD, ValidationError.PasswordRequired)
                length > MAX_PASSWORD -> errors += FieldError(DraftField.PASSWORD, ValidationError.PasswordTooLong)
            }
        }
    }

    private fun validateCard(
        draft: EntryDraft.Card,
        errors: MutableList<FieldError>,
        warnings: MutableList<FieldWarning>,
    ) {
        checkName(draft.name, errors)
        // The table has one error for the holder, `HolderRequired`; a holder over 100 characters is the same error
        // because the database rule is 1 to 100 and no public `HolderTooLong` exists (user decision).
        if (hasUnpairedSurrogate(draft.holder)) {
            errors.invalid(DraftField.CARD_HOLDER)
        } else if (draft.holder.trim().codePointLength() !in 1..MAX_NAME) {
            errors += FieldError(DraftField.CARD_HOLDER, ValidationError.HolderRequired)
        }
        draft.number.useChars { chars ->
            when {
                hasUnpairedSurrogate(chars) -> errors.invalid(DraftField.CARD_NUMBER)
                !isValidCardNumber(chars) ->
                    errors += FieldError(DraftField.CARD_NUMBER, ValidationError.CardNumberInvalid)
            }
        }
        checkExpiry(draft.expiry, errors, warnings)
        draft.cvv.useChars { chars ->
            when {
                hasUnpairedSurrogate(chars) -> errors.invalid(DraftField.CARD_CVV)
                !isValidCvv(chars) -> errors += FieldError(DraftField.CARD_CVV, ValidationError.CvvInvalid)
            }
        }
    }

    private fun checkExpiry(text: String, errors: MutableList<FieldError>, warnings: MutableList<FieldWarning>) {
        val expiry = if (hasUnpairedSurrogate(text)) null else parseExpiry(text)
        when {
            hasUnpairedSurrogate(text) -> errors.invalid(DraftField.CARD_EXPIRY)
            expiry == null -> errors += FieldError(DraftField.CARD_EXPIRY, ValidationError.ExpiryInvalid)
            isExpired(expiry) -> warnings += FieldWarning(DraftField.CARD_EXPIRY, ValidationWarning.CardExpired)
        }
    }

    private fun validateWifi(
        draft: EntryDraft.Wifi,
        errors: MutableList<FieldError>,
        warnings: MutableList<FieldWarning>,
    ) {
        checkName(draft.name, errors)
        val security = draft.security
        if (security == null) {
            errors += FieldError(DraftField.WIFI_SECURITY, ValidationError.SecurityRequired)
            return
        }
        if (security == WifiSecurity.WEP) {
            warnings += FieldWarning(DraftField.WIFI_SECURITY, ValidationWarning.WepObsolete)
        }
        // An open network stores no password: whatever the draft holds is ignored.
        if (security != WifiSecurity.OPEN) checkWifiPassword(draft.password, security, errors)
    }

    private fun checkWifiPassword(password: SecretValue?, security: WifiSecurity, errors: MutableList<FieldError>) {
        val required = FieldError(DraftField.WIFI_PASSWORD, ValidationError.WifiPasswordRequired)
        if (password == null) {
            errors += required
        } else {
            password.useChars { chars ->
                when {
                    hasUnpairedSurrogate(chars) -> errors.invalid(DraftField.WIFI_PASSWORD)
                    chars.isEmpty() -> errors += required
                    security != WifiSecurity.WEP && !isValidWpaPassword(chars) ->
                        errors += FieldError(DraftField.WIFI_PASSWORD, ValidationError.WifiPasswordInvalid)
                }
            }
        }
    }

    private fun validateNote(draft: EntryDraft.Note, errors: MutableList<FieldError>) {
        checkName(draft.title, errors)
        draft.content.useChars { chars ->
            when {
                hasUnpairedSurrogate(chars) -> errors.invalid(DraftField.NOTE_CONTENT)
                chars.isEmpty() -> errors += FieldError(DraftField.NOTE_CONTENT, ValidationError.ContentRequired)
                utf8Length(chars) > MAX_NOTE_BYTES ->
                    errors += FieldError(DraftField.NOTE_CONTENT, ValidationError.ContentTooLong)
            }
        }
    }

    private fun checkName(name: String, errors: MutableList<FieldError>) {
        if (hasUnpairedSurrogate(name)) {
            errors.invalid(DraftField.NAME)
        } else {
            when (name.trim().codePointLength()) {
                0 -> errors += FieldError(DraftField.NAME, ValidationError.NameRequired)
                in 1..MAX_NAME -> Unit
                else -> errors += FieldError(DraftField.NAME, ValidationError.NameTooLong)
            }
        }
    }

    private fun MutableList<FieldError>.invalid(field: DraftField) {
        this += FieldError(field, ValidationError.InvalidCharacters)
    }

    internal companion object {
        const val MAX_NAME = 100
        const val MAX_USERNAME = 256
        const val MAX_PASSWORD = 1024
        const val MAX_NOTE_BYTES = 64 * 1024
        const val MIN_CARD_DIGITS = 12
        const val MAX_CARD_DIGITS = 19
        const val MIN_CVV = 3
        const val MAX_CVV = 4
        const val MIN_WPA_LENGTH = 8
        const val MAX_WPA_LENGTH = 63
        const val WPA_HEX_LENGTH = 64

        // `MM/AA` and `MM/AAAA`: the month has two digits, then a slash, then a two or four digit year.
        private const val MONTH_DIGITS = 2
        private const val SHORT_EXPIRY_LENGTH = 5
        private const val LONG_EXPIRY_LENGTH = 7
        private const val LAST_MONTH = 12
        private const val FIRST_YEAR = 2000
        private const val LAST_YEAR = 2099

        // Decimal digits; Luhn doubles every second digit from the right, and a doubled digit above 9 loses 9.
        private const val DECIMAL = 10
        private const val LAST_DIGIT = 9

        /**
         * Parses `MM/AA` as the year 20AA and `MM/AAAA` for the years 2000 to 2099; any other shape, month or year is
         * `null`. Only ASCII digits count.
         */
        fun parseExpiry(text: String): CardExpiry? {
            val twoDigitYear = text.length == SHORT_EXPIRY_LENGTH
            val shaped = (twoDigitYear || text.length == LONG_EXPIRY_LENGTH) && text[MONTH_DIGITS] == '/'
            val month = if (shaped) digitsToInt(text, 0, MONTH_DIGITS) else null
            val typedYear = if (shaped) digitsToInt(text, MONTH_DIGITS + 1, text.length) else null
            val year = typedYear?.let { if (twoDigitYear) FIRST_YEAR + it else it }
            val valid = month != null && year != null
            return if (valid && month in 1..LAST_MONTH && year in FIRST_YEAR..LAST_YEAR) {
                CardExpiry(month, year)
            } else {
                null
            }
        }

        private fun digitsToInt(text: String, from: Int, to: Int): Int? {
            var value = 0
            var valid = true
            for (index in from until to) {
                val digit = text[index] - '0'
                if (digit in 0..LAST_DIGIT) value = value * DECIMAL + digit else valid = false
            }
            return if (valid) value else null
        }

        private fun String.codePointLength(): Int = codePointCount(0, length)

        /** 12 to 19 digits once spaces and hyphens are ignored, and the Luhn check. Reads [chars] in place. */
        fun isValidCardNumber(chars: CharArray): Boolean =
            digitCount(chars) in MIN_CARD_DIGITS..MAX_CARD_DIGITS && passesLuhn(chars)

        /** The number of digits, or -1 when [chars] holds anything but digits, spaces and hyphens. */
        private fun digitCount(chars: CharArray): Int {
            var digits = 0
            var valid = true
            for (c in chars) {
                if (isAsciiDigit(c)) digits++ else if (c != ' ' && c != '-') valid = false
            }
            return if (valid) digits else -1
        }

        private fun passesLuhn(chars: CharArray): Boolean {
            var sum = 0
            var fromRight = 0
            for (index in chars.indices.reversed()) {
                val c = chars[index]
                if (!isAsciiDigit(c)) continue
                var digit = c - '0'
                if (fromRight % 2 == 1) {
                    digit *= 2
                    if (digit > LAST_DIGIT) digit -= LAST_DIGIT
                }
                sum += digit
                fromRight++
            }
            return sum % DECIMAL == 0
        }

        /** The CVV is 3 or 4 ASCII digits. */
        fun isValidCvv(chars: CharArray): Boolean = chars.size in MIN_CVV..MAX_CVV && chars.all(::isAsciiDigit)

        /** 8 to 63 printable ASCII characters, or exactly 64 hexadecimal characters. */
        fun isValidWpaPassword(chars: CharArray): Boolean =
            when (chars.size) {
                in MIN_WPA_LENGTH..MAX_WPA_LENGTH -> chars.all { it in ' '..'~' }
                WPA_HEX_LENGTH -> chars.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
                else -> false
            }

        private fun isAsciiDigit(c: Char): Boolean = c in '0'..'9'
    }
}
