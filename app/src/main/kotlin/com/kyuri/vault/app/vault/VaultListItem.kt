package com.kyuri.vault.app.vault

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.KyuriColors
import com.kyuri.vault.app.ui.KyuriText
import com.kyuri.vault.app.ui.TestTags
import com.kyuri.vault.entries.EntryId
import com.kyuri.vault.entries.EntrySubtitle
import com.kyuri.vault.entries.EntrySummary

/**
 * One row of the list (Figma component `12:2`): the type icon, the name, a second line and the type label. The whole
 * row is one clickable node, so TalkBack reads "name, second line, type" as a single item.
 */
@Composable
internal fun VaultListItem(summary: EntrySummary, onOpen: (EntryId) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .testTag(TestTags.VAULT_ITEM)
            .fillMaxWidth()
            .background(Color.White, RoundedCornerShape(8.dp))
            .clickable { onOpen(summary.id) }
            .defaultMinSize(minHeight = 68.dp)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier.size(44.dp).background(KyuriColors.Background, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            // Decorative: the type label on the right says the same.
            Image(painterResource(summary.type.iconRes), contentDescription = null, modifier = Modifier.size(24.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = summary.name, style = KyuriText.BodySemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = subtitleText(summary),
                style = KyuriText.Caption,
                color = KyuriColors.SecondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = stringResource(summary.type.labelRes),
            style = KyuriText.Caption,
            color = KyuriColors.SecondaryText,
            maxLines = 1,
        )
    }
}

/** The formatted second line: the subtitle, or "Modificado <fecha>" when the SDK has none. */
@Composable
private fun subtitleText(summary: EntrySummary): String = when (val subtitle = summary.subtitle) {
    is EntrySubtitle.Username -> subtitle.value
    is EntrySubtitle.CardLast4 -> stringResource(R.string.vault_subtitle_card, subtitle.last4)
    is EntrySubtitle.Network -> stringResource(subtitle.security.labelRes)
    null -> {
        val locale = LocalConfiguration.current.locales[0]
        val date = remember(summary.updatedAt, locale) { formatModifiedDate(summary.updatedAt, locale) }
        stringResource(R.string.vault_subtitle_modified, date)
    }
}
