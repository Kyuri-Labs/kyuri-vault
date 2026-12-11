package com.kyuri.vault.app.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Full-width black button of the design (corner 12 dp, 18 dp vertical padding). Disabled is drawn at 35 %. */
@Composable
internal fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    KyuriButton(text, onClick, ButtonTone.PRIMARY, modifier, enabled)
}

/** Full-width green button for the confirming action of a form ("Guardar"). Black on it: 11.93:1. */
@Composable
internal fun ConfirmButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    KyuriButton(text, onClick, ButtonTone.CONFIRM, modifier, enabled)
}

/** Full-width grey button for the secondary action of a screen (back, cancel). Black on it: 14.88:1. */
@Composable
internal fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    KyuriButton(text, onClick, ButtonTone.SECONDARY, modifier, enabled)
}

/** Full-width red button for a destructive action. White on it: 4.63:1. */
@Composable
internal fun DestructiveButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    KyuriButton(text, onClick, ButtonTone.DESTRUCTIVE, modifier, enabled)
}

/** Container and content colors of each button kind; the disabled state keeps them and only lowers the alpha. */
private enum class ButtonTone(val container: Color, val content: Color) {
    PRIMARY(Color.Black, Color.White),
    SECONDARY(KyuriColors.KeyGrey, Color.Black),
    DESTRUCTIVE(KyuriColors.Destructive, Color.White),
    CONFIRM(KyuriColors.ConfirmGreen, Color.Black),
}

@Composable
private fun KyuriButton(
    text: String,
    onClick: () -> Unit,
    tone: ButtonTone,
    modifier: Modifier,
    enabled: Boolean,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = tone.container,
            contentColor = tone.content,
            disabledContainerColor = tone.container,
            disabledContentColor = tone.content,
        ),
        contentPadding = PaddingValues(vertical = 18.dp, horizontal = 16.dp),
        modifier = modifier.fillMaxWidth().alpha(if (enabled) 1f else KyuriColors.DISABLED_ALPHA),
    ) {
        Text(text = text, style = KyuriText.ButtonLabel)
    }
}
