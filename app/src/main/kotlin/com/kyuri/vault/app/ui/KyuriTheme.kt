package com.kyuri.vault.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val KyuriColorScheme = lightColorScheme(
    primary = Color.Black,
    onPrimary = Color.White,
    secondary = KyuriColors.KeyGrey,
    onSecondary = Color.Black,
    secondaryContainer = KyuriColors.KeyGrey,
    onSecondaryContainer = Color.Black,
    tertiary = KyuriColors.ConfirmGreen,
    onTertiary = Color.Black,
    background = KyuriColors.Background,
    onBackground = Color.Black,
    surface = KyuriColors.Background,
    onSurface = Color.Black,
    onSurfaceVariant = Color.Black,
    error = KyuriColors.Destructive,
    onError = Color.White,
)

/**
 * App theme. The design only defines a light palette, so the app is light-only: it ignores the system dark
 * mode, and `MainActivity` asks for dark system bar icons so they stay legible over the light background.
 */
@Composable
internal fun KyuriTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = KyuriColorScheme,
        typography = KyuriTypography,
        content = content,
    )
}
