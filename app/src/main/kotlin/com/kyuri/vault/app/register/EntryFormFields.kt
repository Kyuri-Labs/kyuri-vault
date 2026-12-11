package com.kyuri.vault.app.register

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.KyuriColors
import com.kyuri.vault.app.ui.KyuriText
import com.kyuri.vault.app.ui.NoPersonalizedLearning
import com.kyuri.vault.app.ui.TestTags
import com.kyuri.vault.app.vault.TypeChip
import com.kyuri.vault.app.vault.labelRes
import com.kyuri.vault.entries.DraftField
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.entries.WifiSecurity
import java.text.NumberFormat

/** The fields of the selected type: the name first, then the ones that belong to the type. */
@Composable
internal fun EntryFormFields(
    state: EntryFormUiState,
    secrets: EntryFormSecrets,
    actions: EntryFormActions,
    revealLastTyped: Boolean,
) {
    val isNote = state.type == EntryType.NOTE
    val nameLabel = if (isNote) R.string.entry_form_label_note_title else R.string.entry_form_label_name
    FormTextField(
        value = state.name,
        onChange = actions.onNameChange,
        spec = state.specFor(nameLabel, DraftField.NAME, TestTags.ENTRY_FORM_NAME),
        keyboardOptions = textKeyboard(),
    )
    when (state.type) {
        EntryType.LOGIN -> LoginFields(state, secrets, actions, revealLastTyped)
        EntryType.CARD -> CardFields(state, secrets, actions, revealLastTyped)
        EntryType.WIFI -> WifiFields(state, secrets, actions, revealLastTyped)
        EntryType.NOTE -> NoteField(state, secrets.noteContent, actions.onSecretEdited)
    }
}

private fun textKeyboard(
    type: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.Sentences,
) = KeyboardOptions(keyboardType = type, capitalization = capitalization, imeAction = ImeAction.Next)

@Composable
private fun LoginFields(
    state: EntryFormUiState,
    secrets: EntryFormSecrets,
    actions: EntryFormActions,
    revealLastTyped: Boolean,
) {
    FormTextField(
        value = state.username,
        onChange = actions.onUsernameChange,
        spec = state.specFor(R.string.entry_form_label_username, DraftField.USERNAME, TestTags.ENTRY_FORM_USERNAME),
        keyboardOptions = textKeyboard(KeyboardType.Email, KeyboardCapitalization.None),
    )
    SecretField(
        secrets.loginPassword,
        state.specFor(R.string.entry_form_label_password, DraftField.PASSWORD, TestTags.ENTRY_FORM_PASSWORD),
        DraftField.PASSWORD,
        actions.onSecretEdited,
        SecretInput(revealLastTyped),
    )
}

@Composable
private fun CardFields(
    state: EntryFormUiState,
    secrets: EntryFormSecrets,
    actions: EntryFormActions,
    revealLastTyped: Boolean,
) {
    FormTextField(
        value = state.holder,
        onChange = actions.onHolderChange,
        spec = state.specFor(R.string.entry_form_label_holder, DraftField.CARD_HOLDER, TestTags.ENTRY_FORM_HOLDER),
        keyboardOptions = textKeyboard(capitalization = KeyboardCapitalization.Characters),
    )
    SecretField(
        secrets.cardNumber,
        state.specFor(R.string.entry_form_label_card_number, DraftField.CARD_NUMBER, TestTags.ENTRY_FORM_CARD_NUMBER),
        DraftField.CARD_NUMBER,
        actions.onSecretEdited,
        SecretInput(revealLastTyped, numeric = true),
    )
    FormTextField(
        value = state.expiry,
        onChange = actions.onExpiryChange,
        spec = state.specFor(R.string.entry_form_label_expiry, DraftField.CARD_EXPIRY, TestTags.ENTRY_FORM_EXPIRY),
        keyboardOptions = textKeyboard(KeyboardType.Number),
    )
    SecretField(
        secrets.cardCvv,
        state.specFor(R.string.entry_form_label_cvv, DraftField.CARD_CVV, TestTags.ENTRY_FORM_CVV),
        DraftField.CARD_CVV,
        actions.onSecretEdited,
        SecretInput(revealLastTyped, numeric = true),
    )
}

@Composable
private fun WifiFields(
    state: EntryFormUiState,
    secrets: EntryFormSecrets,
    actions: EntryFormActions,
    revealLastTyped: Boolean,
) {
    SecurityTiles(state.security, enabled = !state.saving, onSelect = actions.onSecurityChange)
    state.messageFor(DraftField.WIFI_SECURITY)?.let { FieldMessageText(it) }
    // "Abierta" stores no password, so there is nothing to type.
    if (state.security != WifiSecurity.OPEN) {
        SecretField(
            secrets.wifiPassword,
            state.specFor(
                R.string.entry_form_label_wifi_password,
                DraftField.WIFI_PASSWORD,
                TestTags.ENTRY_FORM_WIFI_PASSWORD,
            ),
            DraftField.WIFI_PASSWORD,
            actions.onSecretEdited,
            SecretInput(revealLastTyped),
        )
    }
}

@Composable
private fun SecurityTiles(selected: WifiSecurity?, enabled: Boolean, onSelect: (WifiSecurity) -> Unit) {
    Text(stringResource(R.string.entry_form_label_security), style = KyuriText.BodySemiBold)
    Row(
        modifier = Modifier.selectableGroup().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        WifiSecurity.entries.forEach { security ->
            TypeChip(
                label = stringResource(security.labelRes),
                selected = selected == security,
                modifier = Modifier.testTag(TestTags.ENTRY_FORM_SECURITY_PREFIX + security.name),
            ) { if (enabled) onSelect(security) }
        }
    }
}

/**
 * The note body: several lines and a size counter against the 64 KiB limit. A note is typed as free text, so this is
 * a multi-line `OutlinedTextField` over the ViewModel's [TextFieldState]: the Material secure field is single-line.
 * It uses the plain text keyboard (a Password keyboard is hard to write prose with) with autocorrect off and no
 * capitalization, and [NoPersonalizedLearning] asks the keyboard not to learn from it.
 */
@Composable
private fun NoteField(state: EntryFormUiState, content: TextFieldState, onEdited: (DraftField) -> Unit) {
    val spec = state.specFor(
        R.string.entry_form_label_note_content,
        DraftField.NOTE_CONTENT,
        TestTags.ENTRY_FORM_NOTE_CONTENT,
    )
    NoPersonalizedLearning {
        OutlinedTextField(
            state = content,
            enabled = spec.enabled,
            label = { Text(spec.label) },
            inputTransformation = rememberEditedTransformation(DraftField.NOTE_CONTENT, onEdited),
            textStyle = FIELD_VALUE_STYLE,
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = NOTE_MIN_LINES),
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Text,
                capitalization = KeyboardCapitalization.None,
            ),
            isError = spec.message?.isError == true,
            supportingText = spec.message?.let { { FieldMessageText(it) } },
            colors = formFieldColors(),
            modifier = Modifier.fillMaxWidth().fieldSemantics(spec.message).testTag(spec.tag),
        )
    }
    val format = NumberFormat.getIntegerInstance()
    Text(
        text = stringResource(
            R.string.entry_form_note_counter,
            format.format(state.noteBytes),
            format.format(NOTE_LIMIT_BYTES),
        ),
        // Over the limit the counter turns bold: the red of the design fails the text contrast on the page background.
        style = if (state.noteBytes > NOTE_LIMIT_BYTES) KyuriText.BodySemiBold else KyuriText.Caption,
        color = KyuriColors.SecondaryText,
        modifier = Modifier.testTag(TestTags.ENTRY_FORM_NOTE_COUNTER),
    )
}

private const val NOTE_MIN_LINES = 6
