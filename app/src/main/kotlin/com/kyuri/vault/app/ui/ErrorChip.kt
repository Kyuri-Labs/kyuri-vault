package com.kyuri.vault.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kyuri.vault.app.R

/**
 * Inline error: alert icon plus a short message, announced politely when it appears. Used under the PIN dots
 * ("El pin no coincide", "PIN muy fácil de adivinar", and the wrong-PIN message of the unlock screen). The
 * message is a resource id so the ViewModel never touches `Resources`.
 */
@Composable
internal fun ErrorChip(@StringRes message: Int, modifier: Modifier = Modifier) {
    ErrorChip(stringResource(message), modifier)
}

/** Same chip for a message already resolved by the caller (a plural, for example). */
@Composable
internal fun ErrorChip(message: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .testTag(TestTags.PIN_ERROR)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .background(KyuriColors.ErrorChip, RoundedCornerShape(8.dp))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Decorative: the text carries the meaning.
        Image(painterResource(R.drawable.ic_alert), contentDescription = null, modifier = Modifier.size(16.dp))
        Text(text = message, style = KyuriText.Caption, color = KyuriColors.SecondaryText)
    }
}
