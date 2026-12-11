package com.kyuri.vault.internal.entries

import com.kyuri.vault.entries.EntryId
import com.kyuri.vault.entries.EntryQuery
import com.kyuri.vault.entries.EntrySubtitle
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.entries.WifiSecurity
import com.kyuri.vault.internal.storage.SummaryRow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.time.Instant

/** The in-memory type filter and search of design D4, and the subtitle rules of "Vault list". */
class EntryListingTest {
    private var next = 0

    private fun row(
        name: String,
        type: EntryType = EntryType.LOGIN,
        username: String? = null,
        last4: String? = null,
        security: WifiSecurity? = null,
    ) = SummaryRow("id-${next++}", type, name, 1, 1, username, last4, security)

    private fun names(rows: List<SummaryRow>, query: EntryQuery) = summariesOf(rows, query).map { it.name }

    // --- Normalization ---

    @Test
    fun `normalization removes diacritics and case`() {
        assertEquals("nandu", normalizeForSearch("Ñandú"))
        assertEquals("cafe", normalizeForSearch("CAFE"))
        assertEquals("cafe", normalizeForSearch("Café"))
        assertEquals("n", normalizeForSearch("ñ"))
        assertEquals("", normalizeForSearch(""))
        assertEquals("%_", normalizeForSearch("%_"))
    }

    @Test
    fun `normalization uses the root locale`() {
        // Turkish dotless I must not change the result: 'I' lowercases to 'i' under Locale.ROOT.
        assertEquals("i", normalizeForSearch("I"))
    }

    // --- Search ---

    @Test
    fun `the query is normalized too, so nandu, ñ and CAFE find their entries`() {
        val rows = listOf(row("Ñandú"), row("Café"), row("Other"))

        assertEquals(listOf("Ñandú"), names(rows, EntryQuery("nandu")))
        assertEquals(listOf("Ñandú"), names(rows, EntryQuery("ñ")))
        assertEquals(listOf("Ñandú"), names(rows, EntryQuery("ÑANDÚ")))
        assertEquals(listOf("Café"), names(rows, EntryQuery("CAFE")))
        assertEquals(listOf("Café"), names(rows, EntryQuery("café")))
    }

    @Test
    fun `an empty query matches every entry`() {
        val rows = listOf(row("a"), row("b"))

        assertEquals(listOf("a", "b"), names(rows, EntryQuery()))
    }

    @Test
    fun `search is a containment match`() {
        val rows = listOf(row("GitHub"), row("Bank"))

        assertEquals(listOf("GitHub"), names(rows, EntryQuery("hub")))
        assertEquals(emptyList<String>(), names(rows, EntryQuery("zzz")))
    }

    @Test
    fun `percent and underscore are matched literally`() {
        val rows = listOf(row("100% real"), row("a_b"), row("axb"), row("plain"))

        assertEquals(listOf("100% real"), names(rows, EntryQuery("%")))
        assertEquals(listOf("a_b"), names(rows, EntryQuery("a_b")))
        assertEquals(listOf("a_b"), names(rows, EntryQuery("_")))
    }

    @Test
    fun `a Login is also found by its username, in any case and without accents`() {
        val rows = listOf(row("Mail", username = "José.Pérez"), row("Other", username = "nobody"))

        assertEquals(listOf("Mail"), names(rows, EntryQuery("jose")))
        assertEquals(listOf("Mail"), names(rows, EntryQuery("PÉREZ")))
    }

    @Test
    fun `only Logins are searched by username, never by the subtitle`() {
        val rows =
            listOf(
                row("Visa", EntryType.CARD, last4 = "4417"),
                row("Home", EntryType.WIFI, security = WifiSecurity.WPA3),
                row("Notes", EntryType.NOTE),
            )

        assertEquals(emptyList<String>(), names(rows, EntryQuery("4417")))
        assertEquals(emptyList<String>(), names(rows, EntryQuery("WPA3")))
        // ... unless the name contains it.
        assertEquals(listOf("Home WPA3"), names(rows + row("Home WPA3", EntryType.WIFI), EntryQuery("wpa3")))
    }

    @Test
    fun `a username on a row that is not a Login is not searched`() {
        val rows = listOf(row("Visa", EntryType.CARD, username = "ghost"))

        assertEquals(emptyList<String>(), names(rows, EntryQuery("ghost")))
    }

    // --- Filter ---

    @Test
    fun `the type filter keeps only that type and combines with the text`() {
        val rows = listOf(row("Mail", EntryType.LOGIN), row("Mail card", EntryType.CARD), row("Zed", EntryType.LOGIN))

        assertEquals(listOf("Mail card"), names(rows, EntryQuery(type = EntryType.CARD)))
        assertEquals(listOf("Mail"), names(rows, EntryQuery("mail", EntryType.LOGIN)))
        assertEquals(emptyList<String>(), names(rows, EntryQuery("zed", EntryType.CARD)))
    }

    @Test
    fun `the order of the rows is kept`() {
        val rows = listOf(row("c"), row("a"), row("b"))

        assertEquals(listOf("c", "a", "b"), names(rows, EntryQuery()))
    }

    // --- Subtitle ---

    @Test
    fun `the subtitle comes from plaintext columns and is null for notes and empty usernames`() {
        val rows =
            listOf(
                row("L1", username = "ana"),
                row("L2", username = null),
                row("L3", username = ""),
                row("C", EntryType.CARD, last4 = "1234"),
                row("W", EntryType.WIFI, security = WifiSecurity.OPEN),
                row("N", EntryType.NOTE, username = "leak", last4 = "9999"),
            )

        val subtitles = summariesOf(rows, EntryQuery()).map { it.subtitle }

        assertEquals(
            listOf(
                EntrySubtitle.Username("ana"),
                null,
                null,
                EntrySubtitle.CardLast4("1234"),
                EntrySubtitle.Network(WifiSecurity.OPEN),
                null,
            ),
            subtitles,
        )
    }

    @Test
    fun `a summary carries the id, type and dates of its row`() {
        val row = SummaryRow("abc", EntryType.NOTE, "n", 10, 20, null, null, null)
        val summary = summariesOf(listOf(row), EntryQuery()).single()

        assertEquals(EntryId("abc"), summary.id)
        assertEquals(EntryType.NOTE, summary.type)
        assertEquals(Instant.fromEpochMilliseconds(10), summary.createdAt)
        assertEquals(Instant.fromEpochMilliseconds(20), summary.updatedAt)
    }
}
