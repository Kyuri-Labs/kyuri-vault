package com.kyuri.vault.app.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.kyuri.vault.app.R

private const val WEIGHT_REGULAR = 400
private const val WEIGHT_SEMI_BOLD = 600
private const val WEIGHT_EXTRA_BOLD = 800

private fun variable(resId: Int, weight: Int) =
    Font(resId, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

/** Host Grotesk (SIL OFL 1.1), bundled as a variable font in `res/font`; titles, body and buttons. */
internal val HostGrotesk = FontFamily(
    variable(R.font.host_grotesk, WEIGHT_REGULAR),
    variable(R.font.host_grotesk, WEIGHT_SEMI_BOLD),
    variable(R.font.host_grotesk, WEIGHT_EXTRA_BOLD),
)

/** JetBrains Mono (SIL OFL 1.1), bundled as a variable font in `res/font`; dots, countdown, typed text. */
internal val JetBrainsMono = FontFamily(
    variable(R.font.jetbrains_mono, WEIGHT_REGULAR),
    variable(R.font.jetbrains_mono, WEIGHT_EXTRA_BOLD),
)

/** Named styles of the design, used by the screens next to the Material roles. */
internal object KyuriText {
    val PinTitle = TextStyle(
        fontFamily = HostGrotesk,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    )
    val ScreenTitle = TextStyle(
        fontFamily = HostGrotesk,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    )
    val Body = TextStyle(
        fontFamily = HostGrotesk,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    )
    val BodySemiBold = TextStyle(
        fontFamily = HostGrotesk,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    )
    val Caption = TextStyle(
        fontFamily = HostGrotesk,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    )
    val KeyDigit = TextStyle(
        fontFamily = HostGrotesk,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 32.sp,
        lineHeight = 36.sp,
    )
    val ButtonLabel = TextStyle(
        fontFamily = HostGrotesk,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    )
    val Dots = TextStyle(
        fontFamily = JetBrainsMono,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 40.sp,
        lineHeight = 40.sp,
    )
    val Countdown = TextStyle(
        fontFamily = JetBrainsMono,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 56.sp,
        lineHeight = 64.sp,
    )
    val Badge = TextStyle(
        fontFamily = JetBrainsMono,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 36.sp,
        lineHeight = 40.sp,
    )
}

private fun TextStyle.withFamily() = copy(fontFamily = HostGrotesk)

/** The default Material scale with Host Grotesk everywhere, so any stock component matches the design. */
internal val KyuriTypography: Typography = Typography().let {
    it.copy(
        displayLarge = it.displayLarge.withFamily(),
        displayMedium = it.displayMedium.withFamily(),
        displaySmall = it.displaySmall.withFamily(),
        headlineLarge = it.headlineLarge.withFamily(),
        headlineMedium = it.headlineMedium.withFamily(),
        headlineSmall = it.headlineSmall.withFamily(),
        titleLarge = it.titleLarge.withFamily(),
        titleMedium = it.titleMedium.withFamily(),
        titleSmall = it.titleSmall.withFamily(),
        bodyLarge = it.bodyLarge.withFamily(),
        bodyMedium = it.bodyMedium.withFamily(),
        bodySmall = it.bodySmall.withFamily(),
        labelLarge = it.labelLarge.withFamily(),
        labelMedium = it.labelMedium.withFamily(),
        labelSmall = it.labelSmall.withFamily(),
    )
}
