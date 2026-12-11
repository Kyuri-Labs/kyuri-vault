package com.kyuri.vault.app.register

import com.kyuri.vault.VaultResult
import com.kyuri.vault.entries.DraftField
import com.kyuri.vault.entries.EntryDetail
import com.kyuri.vault.entries.EntryDraft
import com.kyuri.vault.entries.EntryId
import com.kyuri.vault.entries.EntryQuery
import com.kyuri.vault.entries.EntryRepository
import com.kyuri.vault.entries.EntrySummary
import com.kyuri.vault.entries.FieldError
import com.kyuri.vault.entries.FieldWarning
import com.kyuri.vault.entries.ValidationError
import com.kyuri.vault.entries.ValidationReport
import com.kyuri.vault.entries.ValidationWarning
import com.kyuri.vault.entries.WifiSecurity
import com.kyuri.vault.secrets.SecretValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** The secrets a draft holds, whatever its type. */
internal fun EntryDraft.secretValues(): List<SecretValue> = when (this) {
    is EntryDraft.Login -> listOf(password)
    is EntryDraft.Card -> listOf(number, cvv)
    is EntryDraft.Wifi -> listOfNotNull(password)
    is EntryDraft.Note -> listOf(content)
}

/** True when `useChars` refuses the value, that is, the draft closed it. */
internal fun SecretValue.isClosed(): Boolean = try {
    useChars { }
    false
} catch (_: IllegalStateException) {
    true
}

/**
 * Test double of the SDK for the Register screen. It keeps every draft it receives so a test can check that each one
 * was closed, and a copy of the characters of each secret as a `CharArray` (never a `String`) so a test can check
 * what was handed over. Its `validate` applies a few of the real rules, enough to drive the form.
 */
internal class FakeFormEntries : EntryRepository {
    /** Every draft passed to `validate` or `create`, in order. */
    val drafts = mutableListOf<EntryDraft>()

    /** What the secrets of each draft held when the fake looked at them. */
    val seenSecrets = mutableListOf<CharArray>()
    var validateCalls = 0
    var createCalls = 0

    /** Replaces the default rules when set. */
    var validator: ((EntryDraft) -> ValidationReport)? = null

    /** When set, `validate` throws it, after looking at the draft. */
    var validateFailure: RuntimeException? = null

    /** What `create` returns; `gate` makes it wait first. */
    var createResult: VaultResult<EntryId> = VaultResult.Success(EntryId("new"))
    var gate: CompletableDeferred<Unit>? = null

    override fun observeSummaries(query: EntryQuery): Flow<VaultResult<List<EntrySummary>>> = emptyFlow()

    override suspend fun getDetail(id: EntryId): VaultResult<EntryDetail> = error("not used by the form")

    override fun validate(draft: EntryDraft): ValidationReport {
        validateCalls++
        drafts += draft
        val report = (validator ?: ::rules)(draft)
        validateFailure?.let { throw it }
        return report
    }

    override suspend fun create(draft: EntryDraft): VaultResult<EntryId> {
        createCalls++
        drafts += draft
        look(draft)
        gate?.await()
        return createResult
    }

    override suspend fun delete(id: EntryId): VaultResult<Unit> = error("not used by the form")

    private fun look(draft: EntryDraft) {
        draft.secretValues().forEach { value -> value.useChars { seenSecrets += it.copyOf() } }
    }

    private fun rules(draft: EntryDraft): ValidationReport {
        look(draft)
        val errors = mutableListOf<FieldError>()
        val warnings = mutableListOf<FieldWarning>()
        val name = when (draft) {
            is EntryDraft.Login -> draft.name
            is EntryDraft.Card -> draft.name
            is EntryDraft.Wifi -> draft.name
            is EntryDraft.Note -> draft.title
        }
        if (name.isBlank()) errors += FieldError(DraftField.NAME, ValidationError.NameRequired)
        when (draft) {
            is EntryDraft.Login -> errors += loginErrors(draft)
            is EntryDraft.Card -> errors += cardErrors(draft)
            is EntryDraft.Wifi -> wifiRules(draft, errors, warnings)
            is EntryDraft.Note -> if (draft.content.length == 0) {
                errors += FieldError(DraftField.NOTE_CONTENT, ValidationError.ContentRequired)
            }
        }
        return ValidationReport(errors, warnings)
    }

    private fun loginErrors(draft: EntryDraft.Login): List<FieldError> = draft.password.useChars { chars ->
        when {
            hasLoneSurrogate(chars) -> listOf(FieldError(DraftField.PASSWORD, ValidationError.InvalidCharacters))
            chars.isEmpty() -> listOf(FieldError(DraftField.PASSWORD, ValidationError.PasswordRequired))
            else -> emptyList()
        }
    }

    private fun cardErrors(draft: EntryDraft.Card): List<FieldError> = draft.number.useChars { chars ->
        if (chars.contentEquals(VALID_CARD.toCharArray())) {
            emptyList()
        } else {
            listOf(FieldError(DraftField.CARD_NUMBER, ValidationError.CardNumberInvalid))
        }
    }

    private fun wifiRules(
        draft: EntryDraft.Wifi,
        errors: MutableList<FieldError>,
        warnings: MutableList<FieldWarning>,
    ) {
        if (draft.security == null) errors += FieldError(DraftField.WIFI_SECURITY, ValidationError.SecurityRequired)
        if (draft.security == WifiSecurity.WEP) {
            warnings += FieldWarning(DraftField.WIFI_SECURITY, ValidationWarning.WepObsolete)
        }
        if (draft.security != WifiSecurity.OPEN && draft.password?.length == 0) {
            errors += FieldError(DraftField.WIFI_PASSWORD, ValidationError.WifiPasswordRequired)
        }
    }

    private fun hasLoneSurrogate(chars: CharArray): Boolean {
        var i = 0
        while (i < chars.size) {
            val c = chars[i]
            if (Character.isHighSurrogate(c) && i + 1 < chars.size && Character.isLowSurrogate(chars[i + 1])) {
                i++
            } else if (Character.isSurrogate(c)) {
                return true
            }
            i++
        }
        return false
    }

    companion object {
        const val VALID_CARD = "4111111111111111"
    }
}
