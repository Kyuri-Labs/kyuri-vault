package com.kyuri.vault.entries

import com.kyuri.vault.secrets.SecretValue

/**
 * What the app builds when saving a form. Secrets travel as [SecretValue].
 *
 * The subtypes are regular classes, not `data class`es: there is no `copy` that would share a secret between two
 * drafts, and `toString()` prints no field. [close] closes the secrets the draft holds, and closing twice does
 * nothing. The SDK borrows drafts and never closes them: the caller closes every draft it builds.
 */
public sealed interface EntryDraft : AutoCloseable {
    /** Kind of entry this draft creates. */
    public val type: EntryType

    /**
     * A login.
     *
     * @property name site or app name.
     * @property username username, or `null` when none.
     * @property password the password.
     */
    public class Login(
        public val name: String,
        public val username: String?,
        public val password: SecretValue,
    ) : EntryDraft {
        override val type: EntryType get() = EntryType.LOGIN

        /** Closes [password]. */
        override fun close() {
            password.close()
        }

        override fun toString(): String = "EntryDraft.Login(***)"
    }

    /**
     * A payment card.
     *
     * @property name card name.
     * @property holder cardholder name.
     * @property number card number; spaces and hyphens are accepted.
     * @property expiry expiry date as typed, `MM/YY` or `MM/YYYY`.
     * @property cvv the CVV.
     */
    public class Card(
        public val name: String,
        public val holder: String,
        public val number: SecretValue,
        public val expiry: String,
        public val cvv: SecretValue,
    ) : EntryDraft {
        override val type: EntryType get() = EntryType.CARD

        /** Closes [number] and [cvv]. */
        override fun close() {
            try {
                number.close()
            } finally {
                cvv.close()
            }
        }

        override fun toString(): String = "EntryDraft.Card(***)"
    }

    /**
     * A Wi-Fi network.
     *
     * @property name network name.
     * @property security security mode, or `null` while the user has not chosen one.
     * @property password the password; `null` for an open network.
     */
    public class Wifi(
        public val name: String,
        public val security: WifiSecurity?,
        public val password: SecretValue?,
    ) : EntryDraft {
        override val type: EntryType get() = EntryType.WIFI

        /** Closes [password] when there is one. */
        override fun close() {
            password?.close()
        }

        override fun toString(): String = "EntryDraft.Wifi(***)"
    }

    /**
     * A secure note.
     *
     * @property title title of the note.
     * @property content text of the note.
     */
    public class Note(
        public val title: String,
        public val content: SecretValue,
    ) : EntryDraft {
        override val type: EntryType get() = EntryType.NOTE

        /** Closes [content]. */
        override fun close() {
            content.close()
        }

        override fun toString(): String = "EntryDraft.Note(***)"
    }
}
