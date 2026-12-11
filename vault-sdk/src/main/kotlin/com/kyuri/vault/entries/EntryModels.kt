package com.kyuri.vault.entries

import kotlin.time.Instant

/** Identifier of an entry: a UUID v4 in text form. It reveals neither the order nor the number of entries. */
@JvmInline
public value class EntryId(public val value: String)

/** Kind of an entry. */
public enum class EntryType {
    /** A website or app login. */
    LOGIN,

    /** A payment card. */
    CARD,

    /** A Wi-Fi network. */
    WIFI,

    /** A secure note. */
    NOTE,
}

/** Security mode of a Wi-Fi network. */
public enum class WifiSecurity {
    /** WPA3. */
    WPA3,

    /** WPA2. */
    WPA2,

    /** WEP: allowed for old networks and flagged as obsolete. */
    WEP,

    /** No password. */
    OPEN,
}

/**
 * Filter of [EntryRepository.observeSummaries].
 *
 * @property text matched against the name of every entry and the username of logins, ignoring case and diacritics.
 * An empty text matches everything.
 * @property type only entries of this type, or every type when `null`.
 */
public data class EntryQuery(val text: String = "", val type: EntryType? = null)

/**
 * One row of the vault list. It carries no secret.
 *
 * `createdAt` and `updatedAt` are informational and are never used for security decisions.
 */
public data class EntrySummary(
    /** Identifier of the entry. */
    val id: EntryId,
    /** Kind of the entry. */
    val type: EntryType,
    /** Name, card name, network name or note title. */
    val name: String,
    /** Second line of the list item, or `null` for notes and for logins without a username. */
    val subtitle: EntrySubtitle?,
    /** When the entry was created. */
    val createdAt: Instant,
    /** When the entry last changed. */
    val updatedAt: Instant,
)

/**
 * Second line of a list item, as data: the app localizes and formats it (for example `•••• 1234` or "Abierta").
 * It never carries a secret.
 */
public sealed interface EntrySubtitle {
    /** The username of a login. */
    public data class Username(val value: String) : EntrySubtitle

    /** The last four digits of a card number, exactly four digits and never more of the number. */
    public data class CardLast4(val last4: String) : EntrySubtitle

    /** The security mode of a Wi-Fi network. */
    public data class Network(val security: WifiSecurity) : EntrySubtitle
}

/** Card expiry date; [year] has four digits. */
public data class CardExpiry(val month: Int, val year: Int)

/** Reference to a secret of an entry, without its value. */
public data class SecretRef(val entryId: EntryId, val field: SecretField)

/** The secret columns of an entry. */
public enum class SecretField {
    /** Password of a login. */
    LOGIN_PASSWORD,

    /** Number of a card. */
    CARD_NUMBER,

    /** CVV of a card. */
    CARD_CVV,

    /** Password of a Wi-Fi network. */
    WIFI_PASSWORD,

    /** Content of a secure note. */
    NOTE_CONTENT,
}

/** Everything about one entry except its secret values, which are [SecretRef]s. */
public sealed interface EntryDetail {
    /** Identifier of the entry. */
    public val id: EntryId

    /** Kind of the entry. */
    public val type: EntryType

    /** Name, card name, network name or note title. */
    public val name: String

    /** When the entry was created. */
    public val createdAt: Instant

    /** When the entry last changed. */
    public val updatedAt: Instant

    /** A login. */
    public data class Login(
        override val id: EntryId,
        override val name: String,
        override val createdAt: Instant,
        override val updatedAt: Instant,
        /** Username, or `null` when none was given. */
        val username: String?,
        /** The password. */
        val password: SecretRef,
    ) : EntryDetail {
        override val type: EntryType get() = EntryType.LOGIN
    }

    /** A payment card. */
    public data class Card(
        override val id: EntryId,
        override val name: String,
        override val createdAt: Instant,
        override val updatedAt: Instant,
        /** Cardholder name. */
        val holder: String,
        /** Last four digits, shown as `•••• 1234`. */
        val last4: String,
        /** Expiry date. */
        val expiry: CardExpiry,
        /** True when the card expired before the current month, by the device date. */
        val isExpired: Boolean,
        /** The card number. */
        val number: SecretRef,
        /** The CVV. */
        val cvv: SecretRef,
    ) : EntryDetail {
        override val type: EntryType get() = EntryType.CARD
    }

    /** A Wi-Fi network. */
    public data class Wifi(
        override val id: EntryId,
        override val name: String,
        override val createdAt: Instant,
        override val updatedAt: Instant,
        /** Security mode. */
        val security: WifiSecurity,
        /** The password, or `null` for an open network. */
        val password: SecretRef?,
    ) : EntryDetail {
        override val type: EntryType get() = EntryType.WIFI
    }

    /** A secure note; [name] is its title. */
    public data class Note(
        override val id: EntryId,
        override val name: String,
        override val createdAt: Instant,
        override val updatedAt: Instant,
        /** The text of the note. */
        val content: SecretRef,
    ) : EntryDetail {
        override val type: EntryType get() = EntryType.NOTE
    }
}
