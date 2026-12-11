package com.kyuri.vault.app.register

import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.sp
import com.kyuri.vault.app.ui.JetBrainsMono
import com.kyuri.vault.app.ui.KyuriColors
import com.kyuri.vault.app.ui.KyuriText
import com.kyuri.vault.app.ui.NoPersonalizedLearning
import com.kyuri.vault.entries.DraftField

/** What a field shows under it: an error (blocks saving) or a warning. */
@Immutable
internal class FieldMessage(val text: String, val isError: Boolean)

/** What every field of the form needs besides its value: label, message, test tag and whether it accepts input. */
@Immutable
internal class FieldSpec(val label: String, val message: FieldMessage?, val tag: String, val enabled: Boolean)

/** The error to draw on [field] (once touched), else its warning, resolved to text here in the UI. */
@Composable
internal fun EntryFormUiState.messageFor(field: DraftField): FieldMessage? {
    val error = visibleError(field)?.let { FieldMessage(stringResource(it.messageRes(type)), isError = true) }
    return error ?: warningOn(field)?.let { FieldMessage(stringResource(it.messageRes()), isError = false) }
}

/** The [FieldSpec] of [field] with the label [labelRes] and the test tag [tag]. */
@Composable
internal fun EntryFormUiState.specFor(@StringRes labelRes: Int, field: DraftField, tag: String) =
    FieldSpec(stringResource(labelRes), messageFor(field), tag, enabled = !saving)

/** A plain text field of the form: non-secret, so its text is UI state. */
@Composable
internal fun FormTextField(
    value: String,
    onChange: (String) -> Unit,
    spec: FieldSpec,
    keyboardOptions: KeyboardOptions,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        enabled = spec.enabled,
        singleLine = true,
        label = { Text(spec.label) },
        textStyle = FIELD_VALUE_STYLE,
        keyboardOptions = keyboardOptions,
        isError = spec.message?.isError == true,
        supportingText = spec.message?.let { { FieldMessageText(it) } },
        colors = formFieldColors(),
        modifier = Modifier.fillMaxWidth().fieldSemantics(spec.message).testTag(spec.tag),
    )
}

/** How a secret field takes input: [numeric] for card digits, [revealLastTyped] from the "Show passwords" setting. */
@Immutable
internal class SecretInput(val revealLastTyped: Boolean, val numeric: Boolean = false)

/** The obfuscation of a secret field: the last typed character is shown briefly only when [revealLastTyped] is on. */
internal fun secretObfuscationMode(revealLastTyped: Boolean): TextObfuscationMode =
    if (revealLastTyped) TextObfuscationMode.RevealLastTyped else TextObfuscationMode.Hidden

/**
 * A secret field: a Material 3 `OutlinedSecureTextField` over a [TextFieldState] of the ViewModel. Password keyboard
 * (or the numeric password one for card digits), no autocorrect, and the keyboard is asked not to learn from it
 * ([NoPersonalizedLearning]). The last typed character is shown briefly only when [SecretInput.revealLastTyped] is on
 * (the system "Show passwords" setting); otherwise every character is hidden at once. There is no control to reveal
 * the typed text (design 4a).
 */
@Composable
internal fun SecretField(
    state: TextFieldState,
    spec: FieldSpec,
    field: DraftField,
    onEdited: (DraftField) -> Unit,
    input: SecretInput,
) {
    val edited = rememberEditedTransformation(field, onEdited)
    NoPersonalizedLearning {
        OutlinedSecureTextField(
            state = state,
            enabled = spec.enabled,
            label = { Text(spec.label) },
            inputTransformation = edited,
            textStyle = FIELD_VALUE_STYLE,
            textObfuscationMode = secretObfuscationMode(input.revealLastTyped),
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = false,
                keyboardType = if (input.numeric) KeyboardType.NumberPassword else KeyboardType.Password,
                imeAction = ImeAction.Next,
            ),
            isError = spec.message?.isError == true,
            supportingText = spec.message?.let { { FieldMessageText(it) } },
            colors = formFieldColors(),
            modifier = Modifier.fillMaxWidth().fieldSemantics(spec.message).testTag(spec.tag),
        )
    }
}

/**
 * Tells the ViewModel that the user edited [field]. A transformation runs only for the user's edits (typing, paste,
 * delete), never for the ViewModel's own `clearText`, so a cleared form is not marked as touched. It reads no text.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun rememberEditedTransformation(field: DraftField, onEdited: (DraftField) -> Unit): InputTransformation =
    remember(field, onEdited) {
        InputTransformation { if (changes.changeCount > 0) onEdited(field) }
    }

/** TalkBack reads the message as the field's error, and the text announces itself when it appears. */
internal fun Modifier.fieldSemantics(message: FieldMessage?): Modifier = semantics {
    if (message?.isError == true) error(message.text)
}

@Composable
internal fun FieldMessageText(message: FieldMessage) {
    Text(
        text = message.text,
        style = KyuriText.Caption,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
internal fun formFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = Color.White,
    unfocusedContainerColor = Color.White,
    errorContainerColor = Color.White,
    disabledContainerColor = Color.White,
    unfocusedBorderColor = KyuriColors.KeyGrey,
    unfocusedLabelColor = KyuriColors.SecondaryText,
    unfocusedSupportingTextColor = KyuriColors.SecondaryText,
)

/** Monospace for what the user types, as in the design. */
internal val FIELD_VALUE_STYLE = TextStyle(fontFamily = JetBrainsMono, fontSize = 16.sp)
