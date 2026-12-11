package com.kyuri.vault.app.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.KyuriColors
import com.kyuri.vault.app.ui.KyuriText
import com.kyuri.vault.app.ui.TestTags
import com.kyuri.vault.entries.EntryType

private val CHIP_HEIGHT = 35.dp
private val TOUCH_TARGET = 48.dp

/**
 * The "Filtro por tipo" row: "Todos" plus one chip per entry type, single choice. It scrolls sideways when the
 * labels do not fit, so a narrow window or a large font never clips a chip.
 */
@Composable
internal fun VaultTypeFilter(selected: EntryType?, onSelect: (EntryType?) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .testTag(TestTags.VAULT_FILTERS)
            .selectableGroup()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TypeChip(stringResource(R.string.vault_filter_all), selected == null) { onSelect(null) }
        EntryType.entries.forEach { type ->
            TypeChip(stringResource(type.labelRes), selected == type) { onSelect(type) }
        }
    }
}

/**
 * One tile of the design: drawn 35 dp high, with a touch target of at least 48 dp (the outer box). It is a
 * radio-style selectable node, so TalkBack announces its label and whether it is selected. The selected chip is
 * green with black text (11.93:1); the design's white text on that green would be 1.7:1.
 */
@Composable
internal fun TypeChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = TOUCH_TARGET, minHeight = TOUCH_TARGET)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .height(CHIP_HEIGHT)
                .background(if (selected) KyuriColors.ConfirmGreen else Color.White, RoundedCornerShape(8.dp))
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = label, style = KyuriText.BodySemiBold, color = Color.Black)
        }
    }
}
