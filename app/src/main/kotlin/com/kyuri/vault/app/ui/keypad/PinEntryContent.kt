package com.kyuri.vault.app.ui.keypad

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.ErrorChip
import com.kyuri.vault.app.ui.KyuriColors
import com.kyuri.vault.app.ui.KyuriText

/**
 * Shared body of the PIN screens (creation and unlock): optional TalkBack banner, title, subtitle,
 * dots, a reserved slot for the error chip and the keypad. Edge-to-edge: the [Scaffold] applies the system bar
 * insets and the content scrolls when the screen is short (large font, landscape).
 */
@Composable
internal fun PinEntryContent(
    @StringRes title: Int,
    @StringRes subtitle: Int,
    state: PinEntryState,
    actions: PinPadActions,
    modifier: Modifier = Modifier,
) {
    PinEntryContent(state = state, actions = actions, modifier = modifier) {
        PinTitleBlock(title = stringResource(title), subtitle = stringResource(subtitle))
    }
}

/** Same body with a custom [header] above the dots (the unlock screen swaps it for the lockout countdown). */
@Composable
internal fun PinEntryContent(
    state: PinEntryState,
    actions: PinPadActions,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit,
) {
    Scaffold(modifier = modifier, containerColor = KyuriColors.Background) { innerPadding ->
        Column(Modifier.fillMaxSize().padding(innerPadding)) {
            if (state.fixedKeypad) FixedKeypadBanner()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                header()
                PinDotsAndPad(state, actions)
            }
        }
    }
}

/**
 * Title (a heading) and subtitle of a PIN screen. [subtitleLive] makes the subtitle a polite live region, for a
 * message that must be announced when it changes.
 */
@Composable
internal fun PinTitleBlock(title: String, subtitle: String, subtitleLive: Boolean = false) {
    Text(
        text = title,
        style = KyuriText.PinTitle,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { heading() },
    )
    Spacer(Modifier.height(10.dp))
    Text(
        text = subtitle,
        style = KyuriText.Caption,
        color = KyuriColors.SecondaryText,
        textAlign = TextAlign.Center,
        modifier = if (subtitleLive) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
    )
}

@Composable
private fun PinDotsAndPad(state: PinEntryState, actions: PinPadActions) {
    val dim = if (state.enabled) 1f else KyuriColors.DISABLED_ALPHA
    PinDots(count = state.enteredCount, pinLength = state.pinLength, modifier = Modifier.alpha(dim))
    // The slot keeps its height without an error, so the keypad does not jump when the chip appears.
    Box(Modifier.heightIn(min = 32.dp), contentAlignment = Alignment.Center) {
        val text = state.errorText
        when {
            text != null -> ErrorChip(text)
            state.error != null -> ErrorChip(state.error)
        }
    }
    if (state.digits.size == KEYPAD_DIGITS) {
        val focus = remember { FocusRequester() }
        // A hardware keyboard needs focus inside the pad. With TalkBack on, the pad is explored by touch and an
        // extra focus stop would only be noise.
        val useFocus = !state.fixedKeypad
        LaunchedEffect(useFocus) { if (useFocus) focus.requestFocus() }
        PinPad(
            state = PinPadState(state.digits, state.enteredCount, state.pinLength, state.enabled),
            actions = actions,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            focusRequester = if (useFocus) focus else null,
        )
    }
}

/** Green banner shown while TalkBack forces the fixed keypad order. */
@Composable
private fun FixedKeypadBanner() {
    Text(
        text = stringResource(R.string.pin_fixed_keypad_banner),
        style = KyuriText.BodySemiBold,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
            .background(KyuriColors.ConfirmGreen, RoundedCornerShape(16.dp))
            .padding(16.dp),
    )
}

private const val KEYPAD_DIGITS = 10
