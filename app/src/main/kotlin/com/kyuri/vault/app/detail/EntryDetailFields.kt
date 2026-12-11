package com.kyuri.vault.app.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.JetBrainsMono
import com.kyuri.vault.app.ui.KyuriColors
import com.kyuri.vault.app.ui.KyuriText
import com.kyuri.vault.app.ui.TestTags
import com.kyuri.vault.app.vault.labelRes
import com.kyuri.vault.entries.EntryDetail
import java.util.Locale

/** Two-digit year of the `MM/AA` format. */
private const val YEAR_DIGITS_MODULO = 100

private val FIELD_VALUE_STYLE = TextStyle(fontFamily = JetBrainsMono, fontSize = 16.sp)

/**
 * The fields of an entry, per type (Figma nodes `12:311`, `12:333`, `12:357`, `12:379`). Every secret is a
 * [MaskedField]: the screen never has a secret value, only the `SecretRef`s of [detail], which it does not even read.
 *
 * A note shows its title in the header and its content as a masked "Contenido" row: the content itself is never shown
 * (spec "Note detail").
 */
@Composable
internal fun EntryDetailFields(detail: EntryDetail) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (detail) {
            is EntryDetail.Login -> {
                detail.username?.let { TextField(R.string.entry_form_label_username, it, FIELD_USERNAME) }
                MaskedField(R.string.entry_form_label_password, FIELD_PASSWORD)
            }
            is EntryDetail.Card -> {
                TextField(R.string.entry_form_label_holder, detail.holder, FIELD_HOLDER)
                TextField(
                    R.string.entry_form_label_card_number,
                    stringResource(R.string.vault_subtitle_card, detail.last4),
                    FIELD_CARD_NUMBER,
                )
                TextField(R.string.entry_detail_label_expiry, expiryText(detail), FIELD_EXPIRY)
                MaskedField(R.string.entry_form_label_cvv, FIELD_CVV)
            }
            is EntryDetail.Wifi -> {
                TextField(R.string.entry_form_label_security, stringResource(detail.security.labelRes), FIELD_SECURITY)
                // An open network has no password, so there is nothing to mask.
                if (detail.password != null) MaskedField(R.string.entry_form_label_wifi_password, FIELD_WIFI_PASSWORD)
            }
            is EntryDetail.Note -> MaskedField(R.string.entry_form_label_note_content, FIELD_NOTE_CONTENT)
        }
    }
}

/** `MM/AA`, with digits that do not depend on the device locale. */
private fun expiryText(card: EntryDetail.Card): String =
    String.format(Locale.ROOT, "%02d/%02d", card.expiry.month, card.expiry.year % YEAR_DIGITS_MODULO)

@Composable
private fun TextField(labelRes: Int, value: String, field: String) {
    FieldBox(labelRes, field) {
        Text(text = value, style = FIELD_VALUE_STYLE)
    }
}

/**
 * A secret, shown as a fixed mask whatever its length (the length is not leaked) and announced as "oculto"
 * ("hidden") instead of reading the dots out. There is no control to reveal or copy it (change 4b).
 */
@Composable
private fun MaskedField(labelRes: Int, field: String) {
    val hidden = stringResource(R.string.entry_detail_hidden)
    FieldBox(labelRes, field) {
        Text(
            text = stringResource(R.string.entry_detail_mask),
            style = FIELD_VALUE_STYLE,
            modifier = Modifier.clearAndSetSemantics { contentDescription = hidden },
        )
    }
}

/** A grey box with a small label above its value (Figma `12:400`), one node for TalkBack: "label, value". */
@Composable
private fun FieldBox(labelRes: Int, field: String, value: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(TestTags.ENTRY_DETAIL_FIELD_PREFIX + field)
            .background(KyuriColors.KeyGrey, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(text = stringResource(labelRes), style = KyuriText.Caption, color = KyuriColors.SecondaryText)
        value()
    }
}

internal const val FIELD_USERNAME = "username"
internal const val FIELD_PASSWORD = "password"
internal const val FIELD_HOLDER = "holder"
internal const val FIELD_CARD_NUMBER = "card_number"
internal const val FIELD_EXPIRY = "expiry"
internal const val FIELD_CVV = "cvv"
internal const val FIELD_SECURITY = "security"
internal const val FIELD_WIFI_PASSWORD = "wifi_password"
internal const val FIELD_NOTE_CONTENT = "note_content"
