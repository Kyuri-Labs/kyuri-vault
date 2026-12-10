package com.kyuri.vault.app.ui.keypad

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.KyuriText

private const val EMPTY_DOT = "\u00B7"
private const val FILLED_DOT = "\u2022"

/**
 * Row of [pinLength] dots spread across the width, the first [count] of them filled (a bullet instead of the
 * small middle dot). The whole row is ONE accessibility node that announces only how many digits were
 * entered, never which ones.
 */
@Composable
internal fun PinDots(count: Int, pinLength: Int, modifier: Modifier = Modifier) {
    val filled = count.coerceIn(0, pinLength)
    val description = pluralStringResource(R.plurals.pin_dots_description, filled, filled, pinLength)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 64.dp, vertical = 24.dp)
            .clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        repeat(pinLength) { index ->
            Text(text = if (index < filled) FILLED_DOT else EMPTY_DOT, style = KyuriText.Dots)
        }
    }
}
