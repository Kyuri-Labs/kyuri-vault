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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.YearMonth

/** Section 6 of `oss-local-database.md`: every rule, its limits, Luhn and the expiry rules, with an injected date. */
class EntryValidatorTest {
    private var month: YearMonth = YearMonth.of(2026, 12)
    private val validator = EntryValidator { month }

    private fun secret(text: String) = SecretValue.wrap(text.toCharArray())

    private fun validate(draft: EntryDraft): ValidationReport = draft.use { validator.validate(it) }

    private fun errorsOf(draft: EntryDraft): List<FieldError> = validate(draft).errors

    private fun login(
        name: String = "Mail",
        username: String? = "ana",
        password: String = "p",
    ) = EntryDraft.Login(name, username, secret(password))

    private fun card(
        name: String = "Visa",
        holder: String = "Ana",
        number: String = VALID_CARD,
        expiry: String = "12/30",
        cvv: String = "123",
    ) = EntryDraft.Card(name, holder, secret(number), expiry, secret(cvv))

    private fun wifi(
        security: WifiSecurity? = WifiSecurity.WPA2,
        password: String? = "password1",
        name: String = "Home",
    ) = EntryDraft.Wifi(name, security, password?.let(::secret))

    private fun note(title: String = "Note", content: String = "text") = EntryDraft.Note(title, secret(content))

    private fun error(field: DraftField, error: ValidationError) = FieldError(field, error)

    // --- Name ---

    @Test
    fun `a valid draft of every type has no error and no warning`() {
        listOf(login(), card(), wifi(), wifi(WifiSecurity.OPEN, null), note()).forEach {
            assertEquals(ValidationReport(emptyList(), emptyList()), validate(it))
        }
    }

    @Test
    fun `the name is 1 to 100 characters after trimming`() {
        assertEquals(listOf(error(DraftField.NAME, ValidationError.NameRequired)), errorsOf(login(name = "")))
        assertEquals(listOf(error(DraftField.NAME, ValidationError.NameRequired)), errorsOf(login(name = "  \t ")))
        assertTrue(errorsOf(login(name = "a")).isEmpty())
        assertTrue(errorsOf(login(name = "  " + "a".repeat(100) + "  ")).isEmpty())
        assertEquals(
            listOf(error(DraftField.NAME, ValidationError.NameTooLong)),
            errorsOf(login(name = "a".repeat(101))),
        )
    }

    @Test
    fun `the name counts code points like the database does`() {
        val emoji = "😀" // one code point, two UTF-16 units
        assertTrue(errorsOf(login(name = emoji.repeat(100))).isEmpty())
        assertEquals(
            listOf(error(DraftField.NAME, ValidationError.NameTooLong)),
            errorsOf(login(name = emoji.repeat(101))),
        )
    }

    @Test
    fun `every type validates its name or title`() {
        listOf(card(name = ""), wifi(name = ""), note(title = "")).forEach {
            assertTrue(error(DraftField.NAME, ValidationError.NameRequired) in errorsOf(it))
        }
    }

    // --- Login ---

    @Test
    fun `the username is optional and at most 256 characters`() {
        assertTrue(errorsOf(login(username = null)).isEmpty())
        assertTrue(errorsOf(login(username = "")).isEmpty())
        assertTrue(errorsOf(login(username = "u".repeat(256))).isEmpty())
        assertEquals(
            listOf(error(DraftField.USERNAME, ValidationError.UsernameTooLong)),
            errorsOf(login(username = "u".repeat(257))),
        )
    }

    @Test
    fun `the password is 1 to 1024 characters`() {
        val required = listOf(error(DraftField.PASSWORD, ValidationError.PasswordRequired))
        assertEquals(required, errorsOf(login(password = "")))
        assertTrue(errorsOf(login(password = "p")).isEmpty())
        assertTrue(errorsOf(login(password = "p".repeat(1024))).isEmpty())
        assertEquals(
            listOf(error(DraftField.PASSWORD, ValidationError.PasswordTooLong)),
            errorsOf(login(password = "p".repeat(1025))),
        )
    }

    @Test
    fun `errors come in the order of the form fields`() {
        val report = validate(login(name = "", username = "u".repeat(300), password = ""))

        assertEquals(
            listOf(
                error(DraftField.NAME, ValidationError.NameRequired),
                error(DraftField.USERNAME, ValidationError.UsernameTooLong),
                error(DraftField.PASSWORD, ValidationError.PasswordRequired),
            ),
            report.errors,
        )
        assertFalse(report.canSave)
    }

    // --- Card ---

    @Test
    fun `the holder is 1 to 100 characters after trimming`() {
        val required = listOf(error(DraftField.CARD_HOLDER, ValidationError.HolderRequired))
        assertEquals(required, errorsOf(card(holder = "")))
        assertEquals(required, errorsOf(card(holder = "   ")))
        assertTrue(errorsOf(card(holder = "a")).isEmpty())
        assertTrue(errorsOf(card(holder = "a".repeat(100))).isEmpty())
        assertEquals(required, errorsOf(card(holder = "a".repeat(101))))
    }

    @Test
    fun `the card number has 12 to 19 digits and passes Luhn`() {
        val invalid = listOf(error(DraftField.CARD_NUMBER, ValidationError.CardNumberInvalid))
        // All zeros pass Luhn, so only the length is under test: 11 and 20 digits fail, 12 and 19 pass.
        assertEquals(invalid, errorsOf(card(number = "0".repeat(11))))
        assertTrue(errorsOf(card(number = "0".repeat(12))).isEmpty())
        assertTrue(errorsOf(card(number = "0".repeat(19))).isEmpty())
        assertEquals(invalid, errorsOf(card(number = "0".repeat(20))))
    }

    @Test
    fun `the boundary lengths 12 and 19 are accepted when Luhn holds`() {
        assertTrue(EntryValidator.isValidCardNumber("000000000000".toCharArray()))
        assertTrue(EntryValidator.isValidCardNumber("0000000000000000000".toCharArray()))
        assertFalse(EntryValidator.isValidCardNumber("00000000000".toCharArray()), "11 digits")
        assertFalse(EntryValidator.isValidCardNumber("00000000000000000000".toCharArray()), "20 digits")
    }

    @Test
    fun `spaces and hyphens are ignored and any other character is invalid`() {
        assertTrue(errorsOf(card(number = "4111 1111 1111 1111")).isEmpty())
        assertTrue(errorsOf(card(number = "4111-1111-1111-1111")).isEmpty())
        val invalid = listOf(error(DraftField.CARD_NUMBER, ValidationError.CardNumberInvalid))
        assertEquals(invalid, errorsOf(card(number = "4111 1111 1111 111a")))
        assertEquals(invalid, errorsOf(card(number = "4111.1111.1111.1111")))
        assertEquals(invalid, errorsOf(card(number = "٤111111111111111"))) // an Arabic-Indic digit
        assertEquals(invalid, errorsOf(card(number = "")))
    }

    @Test
    fun `Luhn rejects a number with one wrong digit`() {
        val invalid = listOf(error(DraftField.CARD_NUMBER, ValidationError.CardNumberInvalid))
        assertEquals(invalid, errorsOf(card(number = "4111111111111112")))
        assertTrue(errorsOf(card(number = "5500 0000 0000 0004")).isEmpty())
        assertTrue(errorsOf(card(number = "378282246310005")).isEmpty())
    }

    @Test
    fun `the cvv is 3 or 4 digits`() {
        val invalid = listOf(error(DraftField.CARD_CVV, ValidationError.CvvInvalid))
        assertEquals(invalid, errorsOf(card(cvv = "")))
        assertEquals(invalid, errorsOf(card(cvv = "12")))
        assertTrue(errorsOf(card(cvv = "123")).isEmpty())
        assertTrue(errorsOf(card(cvv = "1234")).isEmpty())
        assertEquals(invalid, errorsOf(card(cvv = "12345")))
        assertEquals(invalid, errorsOf(card(cvv = "12a")))
    }

    // --- Expiry ---

    @Test
    fun `a two digit year is 20AA`() {
        assertEquals(CardExpiry(7, 2029), EntryValidator.parseExpiry("07/29"))
        assertEquals(CardExpiry(1, 2000), EntryValidator.parseExpiry("01/00"))
        assertEquals(CardExpiry(12, 2099), EntryValidator.parseExpiry("12/99"))
    }

    @Test
    fun `a four digit year is accepted only from 2000 to 2099`() {
        assertEquals(CardExpiry(7, 2029), EntryValidator.parseExpiry("07/2029"))
        assertEquals(CardExpiry(7, 2000), EntryValidator.parseExpiry("07/2000"))
        assertEquals(CardExpiry(7, 2099), EntryValidator.parseExpiry("07/2099"))
        assertNull(EntryValidator.parseExpiry("07/1999"))
        assertNull(EntryValidator.parseExpiry("07/2100"))
        val report = errorsOf(card(expiry = "07/1999")) + errorsOf(card(expiry = "07/2100"))
        assertEquals(List(2) { error(DraftField.CARD_EXPIRY, ValidationError.ExpiryInvalid) }, report)
    }

    @Test
    fun `an expiry that is not MM-AA or MM-AAAA with month 1 to 12 is invalid`() {
        listOf(
            "", "7/29", "07/2", "07/202", "07/20299", "13/29", "00/29", "ab/29", "0729", "07-29", "07/ab", " 07/29",
            "07/29 ", "07//29",
        )
            .forEach { assertNull(EntryValidator.parseExpiry(it), "'$it'") }
        listOf("01/30", "12/30", "12/2030").forEach { assertTrue(EntryValidator.parseExpiry(it) != null, it) }
        val invalid = listOf(error(DraftField.CARD_EXPIRY, ValidationError.ExpiryInvalid))
        assertEquals(invalid, errorsOf(card(expiry = "13/30")))
    }

    @Test
    fun `an expiry month that is still the current month has no warning`() {
        month = YearMonth.of(2026, 12)

        assertEquals(emptyList<FieldWarning>(), validate(card(expiry = "12/26")).warnings)
        assertEquals(emptyList<FieldWarning>(), validate(card(expiry = "12/2026")).warnings)
    }

    @Test
    fun `a card is expired from the first day of the month after its expiry month and still saves`() {
        month = YearMonth.of(2026, 12)

        val report = validate(card(expiry = "11/26"))

        assertEquals(listOf(FieldWarning(DraftField.CARD_EXPIRY, ValidationWarning.CardExpired)), report.warnings)
        assertTrue(report.canSave)
        // The boundary across a year change: December 2025 expired on 1 January 2026.
        month = YearMonth.of(2026, 1)
        assertEquals(1, validate(card(expiry = "12/25")).warnings.size)
        assertEquals(0, validate(card(expiry = "01/26")).warnings.size)
        assertTrue(validator.isExpired(CardExpiry(12, 2025)))
        assertFalse(validator.isExpired(CardExpiry(1, 2026)))
    }

    @Test
    fun `an invalid expiry gives no expired warning`() {
        assertEquals(emptyList<FieldWarning>(), validate(card(expiry = "13/20")).warnings)
    }

    // --- Wi-Fi ---

    @Test
    fun `a Wi-Fi network needs a security mode`() {
        val required = listOf(error(DraftField.WIFI_SECURITY, ValidationError.SecurityRequired))
        assertEquals(required, errorsOf(wifi(security = null)))
    }

    @Test
    fun `WPA2 and WPA3 passwords are 8 to 63 printable ASCII characters or 64 hexadecimal`() {
        val invalid = listOf(error(DraftField.WIFI_PASSWORD, ValidationError.WifiPasswordInvalid))
        listOf(WifiSecurity.WPA2, WifiSecurity.WPA3).forEach { security ->
            assertEquals(invalid, errorsOf(wifi(security, "a".repeat(7))))
            assertTrue(errorsOf(wifi(security, "a".repeat(8))).isEmpty())
            assertTrue(errorsOf(wifi(security, "a ~!".repeat(15) + "abc")).isEmpty(), "63 printable characters")
            assertEquals(invalid, errorsOf(wifi(security, "z".repeat(64))), "64 characters that are not all hex")
            assertTrue(errorsOf(wifi(security, "aF09".repeat(16))).isEmpty(), "64 hex characters")
            assertEquals(invalid, errorsOf(wifi(security, "a".repeat(65))))
            assertEquals(invalid, errorsOf(wifi(security, "contraseña1")), "not ASCII")
            assertEquals(invalid, errorsOf(wifi(security, "tab\tinside1")), "a control character")
        }
    }

    @Test
    fun `a password is required unless the network is open`() {
        val required = listOf(error(DraftField.WIFI_PASSWORD, ValidationError.WifiPasswordRequired))
        assertEquals(required, errorsOf(wifi(WifiSecurity.WPA2, null)))
        assertEquals(required, errorsOf(wifi(WifiSecurity.WPA3, "")))
        assertEquals(required, errorsOf(wifi(WifiSecurity.WEP, null)))
        assertTrue(errorsOf(wifi(WifiSecurity.OPEN, null)).isEmpty())
    }

    @Test
    fun `an open network ignores any password in the draft`() {
        assertTrue(errorsOf(wifi(WifiSecurity.OPEN, "short")).isEmpty())
    }

    @Test
    fun `a WEP network warns but saves, and only requires a password`() {
        val report = validate(wifi(WifiSecurity.WEP, "abc"))

        assertEquals(listOf(FieldWarning(DraftField.WIFI_SECURITY, ValidationWarning.WepObsolete)), report.warnings)
        assertTrue(report.canSave)
    }

    // --- Note ---

    @Test
    fun `a note needs content of at most 64 KiB of UTF-8`() {
        val required = listOf(error(DraftField.NOTE_CONTENT, ValidationError.ContentRequired))
        assertEquals(required, errorsOf(note(content = "")))
        assertTrue(errorsOf(note(content = "a")).isEmpty())
        assertTrue(errorsOf(note(content = "a".repeat(65_536))).isEmpty())
        assertEquals(
            listOf(error(DraftField.NOTE_CONTENT, ValidationError.ContentTooLong)),
            errorsOf(note(content = "a".repeat(65_537))),
        )
    }

    @Test
    fun `the note limit counts UTF-8 bytes, not characters`() {
        // 'ñ' is 2 bytes: 32,768 of them are exactly 64 KiB, one more is over.
        assertTrue(errorsOf(note(content = "ñ".repeat(32_768))).isEmpty())
        assertEquals(
            listOf(error(DraftField.NOTE_CONTENT, ValidationError.ContentTooLong)),
            errorsOf(note(content = "ñ".repeat(32_768) + "a")),
        )
        // An emoji is 4 bytes: 16,384 of them are 64 KiB.
        assertTrue(errorsOf(note(content = "😀".repeat(16_384))).isEmpty())
        assertEquals(1, errorsOf(note(content = "😀".repeat(16_384) + "a")).size)
    }

    // --- Ownership ---

    @Test
    fun `validation does not close the draft`() {
        val draft = login()

        validator.validate(draft)

        draft.password.useChars { assertEquals(1, it.size) }
        draft.close()
    }

    @Test
    fun `validating a closed draft is a programming error`() {
        val draft = login()
        draft.close()

        assertThrows(IllegalStateException::class.java) { validator.validate(draft) }
    }
    // --- Text encoding (design D12) ---

    private val broken = "a\uD83Db"
    private val emoji = "😀🧑‍💻"

    @Test
    fun `an unpaired surrogate in any text field is InvalidCharacters on that field only`() {
        fun invalid(field: DraftField) = listOf(error(field, ValidationError.InvalidCharacters))
        assertEquals(invalid(DraftField.NAME), errorsOf(login(name = broken)))
        assertEquals(invalid(DraftField.USERNAME), errorsOf(login(username = broken)))
        assertEquals(invalid(DraftField.PASSWORD), errorsOf(login(password = broken)))
        assertEquals(invalid(DraftField.NAME), errorsOf(card(name = broken)))
        assertEquals(invalid(DraftField.CARD_HOLDER), errorsOf(card(holder = broken)))
        assertEquals(invalid(DraftField.CARD_NUMBER), errorsOf(card(number = broken)))
        assertEquals(invalid(DraftField.CARD_EXPIRY), errorsOf(card(expiry = "0\uD83D/30")))
        assertEquals(invalid(DraftField.CARD_CVV), errorsOf(card(cvv = "1\uDE002")))
        assertEquals(invalid(DraftField.NAME), errorsOf(wifi(name = broken)))
        assertEquals(invalid(DraftField.WIFI_PASSWORD), errorsOf(wifi(password = "12345678$broken")))
        assertEquals(invalid(DraftField.WIFI_PASSWORD), errorsOf(wifi(WifiSecurity.WEP, broken)))
        assertEquals(invalid(DraftField.NAME), errorsOf(note(title = broken)))
        assertEquals(invalid(DraftField.NOTE_CONTENT), errorsOf(note(content = broken)))
    }

    @Test
    fun `a draft with a malformed field cannot be saved`() {
        assertFalse(validate(login(password = broken)).canSave)
    }

    @Test
    fun `every field is reported at once and in form order`() {
        val report = validate(login(name = broken, username = broken, password = broken))

        assertEquals(
            listOf(DraftField.NAME, DraftField.USERNAME, DraftField.PASSWORD),
            report.errors.map { it.field },
        )
        assertTrue(report.errors.all { it.error == ValidationError.InvalidCharacters })
    }

    @Test
    fun `the error holds only the field, never the content`() {
        val report = validate(login(name = "secret-name\uD83D", password = "p4ss\uDE00word"))

        val text = report.toString()
        assertFalse("secret-name" in text || "p4ss" in text || "D83D" in text.uppercase() || "\uD83D" in text)
        assertEquals(
            "ValidationReport(errors=[FieldError(field=NAME, error=InvalidCharacters), " +
                "FieldError(field=PASSWORD, error=InvalidCharacters)], warnings=[])",
            text,
        )
    }

    @Test
    fun `an open network ignores a malformed password it will not store`() {
        assertTrue(errorsOf(wifi(WifiSecurity.OPEN, broken)).isEmpty())
    }

    @Test
    fun `characters outside the BMP are valid in every text field`() {
        assertTrue(errorsOf(login(name = emoji, username = emoji, password = emoji)).isEmpty())
        assertTrue(errorsOf(card(name = emoji, holder = emoji)).isEmpty())
        assertTrue(errorsOf(note(title = emoji, content = emoji.repeat(100))).isEmpty())
        assertTrue(errorsOf(wifi(name = emoji, password = emoji.repeat(2))).isNotEmpty(), "WPA needs printable ASCII")
        assertTrue(errorsOf(wifi(WifiSecurity.WEP, emoji)).isEmpty())
    }

    private companion object {
        const val VALID_CARD = "4111111111111111"
    }
}
