package com.kyuri.vault.entries

import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.unusedEntryRepository
import com.kyuri.vault.secrets.SecretValue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.time.Instant

/** Contract of the public entries API (change `entries-core`, design D8). */
class EntriesContractTest {
    private val secretText = "s3cr3t-Value-42"
    private fun secret() = SecretValue.wrap(secretText.toCharArray())

    private val epoch = Instant.fromEpochMilliseconds(0)
    private val id = EntryId("0b1c2d3e-0000-4000-8000-000000000001")

    // --- EntryDraft ---

    private fun allDrafts(): List<EntryDraft> =
        listOf(
            EntryDraft.Login("Mail", "ana", secret()),
            EntryDraft.Card("Visa", "Ana", secret(), "12/30", secret()),
            EntryDraft.Wifi("Home", WifiSecurity.WPA2, secret()),
            EntryDraft.Wifi("Cafe", WifiSecurity.OPEN, null),
            EntryDraft.Note("Title", secret()),
        )

    @Test
    fun `every draft type is reachable in an exhaustive when`() {
        // No else branch: adding a subtype breaks compilation here until it is handled.
        val types =
            allDrafts().map { draft ->
                when (draft) {
                    is EntryDraft.Login -> EntryType.LOGIN
                    is EntryDraft.Card -> EntryType.CARD
                    is EntryDraft.Wifi -> EntryType.WIFI
                    is EntryDraft.Note -> EntryType.NOTE
                }
            }
        assertEquals(listOf(EntryType.LOGIN, EntryType.CARD, EntryType.WIFI, EntryType.WIFI, EntryType.NOTE), types)
        assertEquals(types, allDrafts().map { it.type })
    }

    @Test
    fun `toString of every draft shows no secret and no array`() {
        allDrafts().forEach { draft ->
            val text = draft.toString()
            assertFalse(secretText in text, "$text leaks a secret")
            assertFalse("[B" in text || "[C" in text, "$text prints an array")
            assertFalse("Mail" in text || "ana" in text, "$text prints a field")
            assertTrue(text.startsWith("EntryDraft."))
            draft.close()
        }
    }

    @Test
    fun `closing a draft closes every secret it holds`() {
        val password = secret()
        val number = secret()
        val cvv = secret()
        val wifiPassword = secret()
        val content = secret()
        val drafts =
            listOf(
                EntryDraft.Login("a", null, password),
                EntryDraft.Card("b", "c", number, "01/30", cvv),
                EntryDraft.Wifi("d", WifiSecurity.WPA3, wifiPassword),
                EntryDraft.Note("e", content),
            )

        drafts.forEach { it.close() }

        listOf(password, number, cvv, wifiPassword, content).forEach { secret ->
            assertThrows(IllegalStateException::class.java) { secret.useChars { } }
        }
    }

    @Test
    fun `closing a draft twice and closing an open wifi draft do nothing`() {
        val draft = EntryDraft.Login("a", "b", secret())
        draft.close()
        draft.close()

        EntryDraft.Wifi("open", WifiSecurity.OPEN, null).close()
    }

    @Test
    fun `a card draft closes the cvv even when the number was already closed`() {
        val number = secret()
        val cvv = secret()
        number.close()

        EntryDraft.Card("b", "c", number, "01/30", cvv).close()

        assertThrows(IllegalStateException::class.java) { cvv.useChars { } }
    }

    // --- EntryDetail ---

    private fun allDetails(): List<EntryDetail> =
        listOf(
            EntryDetail.Login(id, "Mail", epoch, epoch, "ana", SecretRef(id, SecretField.LOGIN_PASSWORD)),
            EntryDetail.Card(
                id, "Visa", epoch, epoch, "Ana", "4242", CardExpiry(12, 2030), false,
                SecretRef(id, SecretField.CARD_NUMBER), SecretRef(id, SecretField.CARD_CVV),
            ),
            EntryDetail.Wifi(id, "Home", epoch, epoch, WifiSecurity.WPA2, SecretRef(id, SecretField.WIFI_PASSWORD)),
            EntryDetail.Wifi(id, "Cafe", epoch, epoch, WifiSecurity.OPEN, null),
            EntryDetail.Note(id, "Title", epoch, epoch, SecretRef(id, SecretField.NOTE_CONTENT)),
        )

    @Test
    fun `every detail type is reachable in an exhaustive when and reports its entry type`() {
        val types =
            allDetails().map { detail ->
                val expected =
                    when (detail) {
                        is EntryDetail.Login -> EntryType.LOGIN
                        is EntryDetail.Card -> EntryType.CARD
                        is EntryDetail.Wifi -> EntryType.WIFI
                        is EntryDetail.Note -> EntryType.NOTE
                    }
                assertEquals(expected, detail.type)
                expected
            }
        assertEquals(EntryType.entries.toSet(), types.toSet())
    }

    @Test
    fun `details carry secret references and no secret value`() {
        allDetails().forEach { detail ->
            val text = detail.toString()
            assertFalse("[B" in text || "[C" in text)
            assertEquals(id, detail.id)
        }
        assertEquals(SecretRef(id, SecretField.CARD_CVV), (allDetails()[1] as EntryDetail.Card).cvv)
    }

    @Test
    fun `every subtitle is reachable in an exhaustive when and prints no secret`() {
        val subtitles: List<EntrySubtitle> =
            listOf(
                EntrySubtitle.Username("ana"),
                EntrySubtitle.CardLast4("4242"),
                EntrySubtitle.Network(WifiSecurity.WEP),
            )
        val names =
            subtitles.map { subtitle ->
                when (subtitle) {
                    is EntrySubtitle.Username -> "username"
                    is EntrySubtitle.CardLast4 -> "last4"
                    is EntrySubtitle.Network -> "network"
                }
            }
        assertEquals(3, names.toSet().size)
        val summary = EntrySummary(id, EntryType.NOTE, "Title", null, epoch, epoch)
        assertEquals(null, summary.subtitle)
    }

    // --- Validation ---

    @Test
    fun `a report can be saved only without errors and warnings never block`() {
        assertTrue(ValidationReport(emptyList(), emptyList()).canSave)
        assertTrue(
            ValidationReport(emptyList(), listOf(FieldWarning(DraftField.CARD_EXPIRY, ValidationWarning.CardExpired)))
                .canSave,
        )
        assertFalse(
            ValidationReport(listOf(FieldError(DraftField.NAME, ValidationError.NameRequired)), emptyList()).canSave,
        )
    }

    @Test
    fun `the validation error wraps its report and prints no secret`() {
        val report =
            ValidationReport(listOf(FieldError(DraftField.PASSWORD, ValidationError.PasswordRequired)), emptyList())
        val error = VaultError.Validation(report)

        assertEquals(report, error.report)
        assertEquals(error, VaultError.Validation(report))
        assertEquals(
            "Validation(report=ValidationReport(" +
                "errors=[FieldError(field=PASSWORD, error=PasswordRequired)], warnings=[]))",
            error.toString(),
        )
    }

    // --- Without a session ---

    @Test
    fun `with no session the repository lists nothing and every operation is Locked`() = runTest {
        val repository: EntryRepository = unusedEntryRepository()
        val draft = EntryDraft.Login("Mail", null, secret())

        assertEquals(VaultResult.Success(emptyList<EntrySummary>()), repository.observeSummaries().first())
        assertEquals(VaultResult.Failure(VaultError.Locked), repository.getDetail(id))
        assertEquals(VaultResult.Failure(VaultError.Locked), repository.create(draft))
        assertEquals(VaultResult.Failure(VaultError.Locked), repository.delete(id))
        assertTrue(repository.validate(draft).canSave)
        // The SDK borrows the draft: it must still be open.
        draft.password.useChars { assertEquals(secretText.length, it.size) }
        draft.close()
    }

    @Test
    fun `the query defaults match everything`() {
        val query = EntryQuery()

        assertEquals("", query.text)
        assertEquals(null, query.type)
    }

    @Test
    fun `InvalidCharacters names the field only`() {
        val error = VaultError.Validation(
            ValidationReport(listOf(FieldError(DraftField.PASSWORD, ValidationError.InvalidCharacters)), emptyList()),
        )

        assertTrue(ValidationError.InvalidCharacters in ValidationError.entries)
        assertEquals(
            "Validation(report=ValidationReport(errors=[FieldError(field=PASSWORD, error=InvalidCharacters)], " +
                "warnings=[]))",
            error.toString(),
        )
    }

    @Test
    fun `the list is a result flow, empty and successful while not unlocked`() = runTest {
        val flow: kotlinx.coroutines.flow.Flow<VaultResult<List<EntrySummary>>> =
            com.kyuri.vault.internal.unusedEntryRepository().observeSummaries(EntryQuery("x"))

        assertEquals(VaultResult.Success(emptyList<EntrySummary>()), flow.first())
    }
}
