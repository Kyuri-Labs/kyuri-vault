package com.kyuri.vault.internal.entries

import com.kyuri.vault.entries.EntryId
import com.kyuri.vault.entries.EntryQuery
import com.kyuri.vault.entries.EntrySubtitle
import com.kyuri.vault.entries.EntrySummary
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.internal.storage.SummaryRow
import java.text.Normalizer
import java.util.Locale
import kotlin.time.Instant

/**
 * Text used to compare names and queries (design D4): Unicode NFD, combining marks (`\p{Mn}`) removed, then
 * `lowercase(Locale.ROOT)`. "Ñandú" becomes "nandu" and "CAFE" becomes "cafe". Text that is plain ASCII skips the
 * decomposition, which keeps listing 1,000 entries well inside RNF-19.
 */
internal fun normalizeForSearch(text: String): String {
    val decomposed = if (text.all { it.code < 0x80 }) text else Normalizer.normalize(text, Normalizer.Form.NFD)
    val builder = StringBuilder(decomposed.length)
    for (c in decomposed) {
        if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) builder.append(c)
    }
    return builder.toString().lowercase(Locale.ROOT)
}

/**
 * Turns the rows of one emission of the list query into the summaries that match [query]: the type filter, then the
 * text against the name and, for Logins, the username. Containment is a plain `contains`, so `%` and `_` are literal.
 * The query is normalized once and each name once per emission, never per comparison. Nothing here reads a secret.
 */
internal fun summariesOf(rows: List<SummaryRow>, query: EntryQuery): List<EntrySummary> {
    val needle = if (query.text.isEmpty()) null else normalizeForSearch(query.text)
    val result = ArrayList<EntrySummary>(rows.size)
    for (row in rows) {
        if (query.accepts(row, needle)) result += row.toSummary()
    }
    return result
}

private fun matches(row: SummaryRow, needle: String): Boolean =
    normalizeForSearch(row.name).contains(needle) ||
        (row.type == EntryType.LOGIN && row.username != null && normalizeForSearch(row.username).contains(needle))

private fun SummaryRow.toSummary(): EntrySummary =
    EntrySummary(
        id = EntryId(id),
        type = type,
        name = name,
        subtitle = subtitleOf(),
        createdAt = Instant.fromEpochMilliseconds(createdAt),
        updatedAt = Instant.fromEpochMilliseconds(updatedAt),
    )

/** The subtitle comes from plaintext columns only: `null` for notes and for a Login without a username. */
private fun SummaryRow.subtitleOf(): EntrySubtitle? =
    when (type) {
        EntryType.LOGIN -> username?.takeIf { it.isNotEmpty() }?.let { EntrySubtitle.Username(it) }
        EntryType.CARD -> cardLast4?.let { EntrySubtitle.CardLast4(it) }
        EntryType.WIFI -> security?.let { EntrySubtitle.Network(it) }
        EntryType.NOTE -> null
    }

private fun EntryQuery.accepts(row: SummaryRow, needle: String?): Boolean {
    val typeMatches = type == null || row.type == type
    return typeMatches && (needle == null || matches(row, needle))
}
