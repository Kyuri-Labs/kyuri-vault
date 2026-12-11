package com.kyuri.vault.app.register

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.entries.DraftField
import com.kyuri.vault.entries.EntryDraft
import com.kyuri.vault.entries.EntryRepository
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.entries.ValidationReport
import com.kyuri.vault.entries.WifiSecurity
import com.kyuri.vault.secrets.SecretValue
import com.kyuri.vault.session.VaultSession
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * State and glue of the Register screen (design D9). The SDK owns every rule: this class only turns the form into a
 * draft, asks the SDK to validate or create it, and shows the answer.
 *
 * Where the secrets are. Each secret field is a [TextFieldState] in [secrets], owned here and never saved: this class
 * has no `SavedStateHandle`, and [EntryFormUiState] has no secret. A secret leaves its field only inside
 * [toSecretValue], into a [SecretValue] that belongs to a temporary [EntryDraft]; that draft is closed in a `finally`
 * right after `validate` or `create` returns, so no secret copy outlives one call. No code here builds a `String`
 * from a secret.
 *
 * Validation runs on every change. The non-secret fields call [revalidate] themselves; the secret fields are watched
 * with `snapshotFlow`, which sees every edit of the text (typed, pasted or cleared) without the screen having to
 * report it. [onSecretEdited] is only the user-activity and "touched" signal.
 *
 * The secret fields are cleared on a type change, after a successful save, as soon as the vault leaves `Unlocked`
 * (the navigation drops this screen a moment later) and in [onCleared].
 */
// One function per UI event (a field change, a type tile, save, discard): the class exists to carry them.
@Suppress("TooManyFunctions")
@HiltViewModel
internal class EntryFormViewModel @Inject constructor(
    private val session: VaultSession,
    private val entries: EntryRepository,
    vaultState: @JvmSuppressWildcards StateFlow<VaultState>,
) : ViewModel() {
    /** The secret fields, shown by the screen and never saved. */
    val secrets = EntryFormSecrets()

    private val _state = MutableStateFlow(EntryFormUiState())
    val state: StateFlow<EntryFormUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            // The list holds the current `CharSequence`s only to compare with the next one: Compose owns that text.
            snapshotFlow { secrets.watched() }.collect { revalidate() }
        }
        viewModelScope.launch {
            vaultState.collect { if (it !is VaultState.Unlocked) secrets.clearAll() }
        }
    }

    /** A type tile was chosen. The name stays; every secret field is cleared. */
    fun onTypeSelected(type: EntryType) {
        if (type == _state.value.type) return
        session.onUserInteraction()
        secrets.clearAll()
        _state.update {
            it.copy(type = type, touched = it.touched.intersect(setOf(DraftField.NAME)), saveError = null)
        }
        revalidate()
    }

    fun onNameChange(value: String) = edit(DraftField.NAME) { it.copy(name = value) }

    fun onUsernameChange(value: String) = edit(DraftField.USERNAME) { it.copy(username = value) }

    fun onHolderChange(value: String) = edit(DraftField.CARD_HOLDER) { it.copy(holder = value) }

    fun onExpiryChange(value: String) = edit(DraftField.CARD_EXPIRY) { it.copy(expiry = value) }

    /** A Wi-Fi security tile was chosen. "Abierta" stores no password, so a typed one is cleared. */
    fun onSecurityChange(value: WifiSecurity) {
        if (value == WifiSecurity.OPEN) secrets.clearWifiPassword()
        edit(DraftField.WIFI_SECURITY) { it.copy(security = value) }
    }

    /**
     * The user edited a secret field. The text itself is validated by the `snapshotFlow` of [init]; this only
     * forwards the activity to the SDK (IME input does not reach `onUserInteraction`) and marks the field touched.
     */
    fun onSecretEdited(field: DraftField) {
        session.onUserInteraction()
        _state.update { it.copy(touched = it.touched + field, saveError = null) }
    }

    /** Save was pressed. Ignored while invalid, while a save runs and after it finished. */
    fun onSave() {
        val current = _state.value
        if (!current.canSave || current.saving || current.saved) return
        session.onUserInteraction()
        _state.update { it.copy(saving = true, saveError = null) }
        viewModelScope.launch {
            val draft = buildDraft(current)
            try {
                // A CancellationException from `create` is not caught: it leaves through the `finally` below.
                finishSave(entries.create(draft))
            } finally {
                draft.close()
            }
        }
    }

    /** The user confirmed leaving the form: its secrets go now, not when the navigation disposes the screen. */
    fun onDiscard() {
        secrets.clearAll()
    }

    override fun onCleared() {
        secrets.clearAll()
    }

    private fun finishSave(result: VaultResult<*>) {
        when (result) {
            is VaultResult.Success -> {
                secrets.clearAll()
                _state.update { it.copy(saving = false, saved = true) }
            }
            is VaultResult.Failure -> {
                val error = result.error
                if (error is VaultError.Validation) applyReport(error.report)
                _state.update { it.copy(saving = false, saveError = error.toSaveError()) }
            }
        }
    }

    private fun VaultError.toSaveError(): SaveError? = when (this) {
        // The report is shown on the fields instead.
        is VaultError.Validation -> null
        VaultError.Locked -> SaveError.LOCKED
        is VaultError.Storage -> if (problem == StorageProblem.DISK_FULL) SaveError.DISK_FULL else SaveError.STORAGE
        else -> SaveError.FAILED
    }

    /** Applies a change of a non-secret field: marks it touched, tells the SDK the user is active, validates. */
    private fun edit(field: DraftField, change: (EntryFormUiState) -> EntryFormUiState) {
        session.onUserInteraction()
        _state.update { change(it).copy(touched = it.touched + field, saveError = null) }
        revalidate()
    }

    /**
     * Builds a temporary draft from the form, asks the SDK to validate it and closes it in a `finally`, whatever
     * `validate` does. The draft holds copies of the secrets only for the duration of this call.
     */
    private fun revalidate() {
        val current = _state.value
        val draft = buildDraft(current)
        val report = try {
            entries.validate(draft)
        } finally {
            draft.close()
        }
        applyReport(report)
    }

    private fun applyReport(report: ValidationReport) {
        _state.update {
            it.copy(
                errors = report.errors.distinctBy { e -> e.field }.associate { e -> e.field to e.error },
                warnings = report.warnings,
                canSave = report.canSave,
                isDirty = it.isDirtyWith(secrets),
                noteBytes = if (it.type == EntryType.NOTE) utf8Length(secrets.noteContent.text) else 0,
            )
        }
    }

    private fun buildDraft(form: EntryFormUiState): EntryDraft = when (form.type) {
        EntryType.LOGIN -> EntryDraft.Login(
            name = form.name,
            username = form.username.ifEmpty { null },
            password = secrets.loginPassword.toSecretValue(),
        )
        EntryType.CARD -> {
            val number = secrets.cardNumber.toSecretValue()
            var cvv: SecretValue? = null
            try {
                cvv = secrets.cardCvv.toSecretValue()
                EntryDraft.Card(form.name, form.holder, number, form.expiry, cvv)
            } finally {
                // The first copy has no draft to close it when the second copy fails.
                if (cvv == null) number.close()
            }
        }
        EntryType.WIFI -> EntryDraft.Wifi(
            name = form.name,
            security = form.security,
            password = if (form.security == WifiSecurity.OPEN) null else secrets.wifiPassword.toSecretValue(),
        )
        EntryType.NOTE -> EntryDraft.Note(form.name, secrets.noteContent.toSecretValue())
    }
}

/** The five texts, in a list that `snapshotFlow` compares by content to notice a change. */
private fun EntryFormSecrets.watched(): List<CharSequence> =
    listOf(loginPassword.text, cardNumber.text, cardCvv.text, wifiPassword.text, noteContent.text)

private fun EntryFormUiState.isDirtyWith(secrets: EntryFormSecrets): Boolean =
    name.isNotEmpty() || secrets.anyNotEmpty() || when (type) {
        EntryType.LOGIN -> username.isNotEmpty()
        EntryType.CARD -> holder.isNotEmpty() || expiry.isNotEmpty()
        EntryType.WIFI -> security != null
        EntryType.NOTE -> false
    }

/**
 * Copies the field's characters into a new [SecretValue], straight from the `CharSequence` without `toString()`. The
 * temporary `CharArray` is zeroed in a `finally` (`SecretValue.wrap` copies and zeroes it too, so the zeroing here
 * covers only a failure between the two).
 */
private fun TextFieldState.toSecretValue(): SecretValue {
    val source = text
    val chars = CharArray(source.length)
    try {
        for (i in chars.indices) chars[i] = source[i]
        return SecretValue.wrap(chars)
    } finally {
        chars.fill('\u0000')
    }
}

/** UTF-8 length of [text] computed in place, for the note counter. A lone surrogate counts as 3 bytes. */
internal fun utf8Length(text: CharSequence): Int {
    var bytes = 0
    var i = 0
    while (i < text.length) {
        val c = text[i]
        when {
            c.code < ONE_BYTE_LIMIT -> bytes += 1
            c.code < TWO_BYTE_LIMIT -> bytes += TWO_BYTES
            Character.isHighSurrogate(c) && i + 1 < text.length && Character.isLowSurrogate(text[i + 1]) -> {
                bytes += FOUR_BYTES
                i++
            }
            else -> bytes += THREE_BYTES
        }
        i++
    }
    return bytes
}

// UTF-8 sizes, and the first code points that need two and three bytes.
private const val TWO_BYTES = 2
private const val THREE_BYTES = 3
private const val FOUR_BYTES = 4
private const val ONE_BYTE_LIMIT = 0x80
private const val TWO_BYTE_LIMIT = 0x800
