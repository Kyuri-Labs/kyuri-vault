package com.kyuri.vault.app.unlock

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.KyuriColors
import com.kyuri.vault.app.ui.KyuriText
import com.kyuri.vault.app.ui.TestTags
import com.kyuri.vault.app.ui.keypad.PinEntryContent
import com.kyuri.vault.app.ui.keypad.PinEntryState
import com.kyuri.vault.app.ui.keypad.PinPadActions
import com.kyuri.vault.app.ui.keypad.PinTitleBlock
import com.kyuri.vault.app.ui.rememberTouchExplorationEnabled
import java.util.Locale

private const val SECONDS_PER_MINUTE = 60L

/**
 * Stateful unlock screen. It connects [UnlockViewModel] to the stateless [UnlockScreen] and reports to it when the
 * screen appears (first show and every return from the background) and when TalkBack changes. It never navigates:
 * a successful unlock makes the vault `Unlocked` and the root replaces the stack.
 */
@Composable
internal fun UnlockRoute(viewModel: UnlockViewModel = hiltViewModel()) {
    val touchExploration = rememberTouchExplorationEnabled()
    val currentTouchExploration by rememberUpdatedState(touchExploration)
    // Every ON_START builds a new layout. The flag is read when the effect runs, so the first layout already
    // uses the right keypad mode.
    LifecycleStartEffect(viewModel) {
        viewModel.onAppear(currentTouchExploration)
        onStopOrDispose { }
    }
    LaunchedEffect(touchExploration) { viewModel.onTouchExploration(touchExploration) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    UnlockScreen(
        state = state,
        actions = PinPadActions(
            onDigit = viewModel::onDigit,
            onDelete = viewModel::onDelete,
            onConfirm = viewModel::onConfirm,
        ),
    )
}

/**
 * Stateless unlock screen: "Ingresa PIN" with the keypad, or, while a wait runs, the lockout countdown with the
 * keypad and dots disabled.
 */
@Composable
internal fun UnlockScreen(state: UnlockUiState, actions: PinPadActions, modifier: Modifier = Modifier) {
    val lockout = state.lockout
    val errorText = if (lockout == null) state.error?.let { unlockErrorText(it) } else null
    PinEntryContent(
        state = PinEntryState(
            digits = state.digits,
            enteredCount = state.enteredCount,
            errorText = errorText,
            enabled = !state.busy && lockout == null,
            fixedKeypad = state.fixedKeypad,
        ),
        actions = actions,
        modifier = modifier.testTag(TestTags.UNLOCK_SCREEN),
    ) {
        if (lockout != null) {
            LockoutHeader(lockout)
        } else {
            PinTitleBlock(
                title = stringResource(R.string.unlock_title),
                subtitle = stringResource(
                    if (state.waitEnded) R.string.unlock_wait_ended else R.string.unlock_subtitle,
                ),
                // Announced once, when the wait ends; the plain subtitle is not a live region.
                subtitleLive = state.waitEnded,
            )
        }
    }
}

@Composable
private fun unlockErrorText(error: UnlockError): String =
    when (error) {
        is UnlockError.WrongPin ->
            if (error.attemptsLeft > 0) {
                pluralStringResource(R.plurals.unlock_error_wrong_pin_attempts, error.attemptsLeft, error.attemptsLeft)
            } else {
                stringResource(R.string.unlock_error_wrong_pin)
            }
        UnlockError.DeviceLocked -> stringResource(R.string.unlock_error_device_locked)
        UnlockError.OutOfMemory -> stringResource(R.string.unlock_error_memory)
        UnlockError.Failed -> stringResource(R.string.unlock_error_failed)
    }

/**
 * The lockout block. TalkBack must not read every second, so the announcement is split in two nodes:
 * - the label "Intenta de nuevo en" is the only live region (polite) and carries a COARSE description, in whole
 *   minutes rounded up ("Intenta de nuevo en 5 minutos", then "... menos de un minuto"). That text changes at
 *   most once a minute, so TalkBack announces when the wait starts or the screen reopens, then on each minute
 *   change;
 * - the countdown digits are not a live region: they change every second but are read only when the user
 *   explores them, with an exact spoken form ("4 minutos y 32 segundos").
 */
@Composable
private fun LockoutHeader(lockout: UnlockLockout) {
    val coarse = coarseDescription(lockout.remainingSeconds)
    Text(
        text = stringResource(R.string.lockout_title),
        style = KyuriText.ScreenTitle,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { heading() },
    )
    Spacer(Modifier.height(10.dp))
    Text(
        text = stringResource(R.string.lockout_retry_label),
        style = KyuriText.Body,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics {
            liveRegion = LiveRegionMode.Polite
            contentDescription = coarse
        },
    )
    val spoken = spokenDescription(lockout.remainingSeconds)
    Text(
        text = formatCountdown(lockout.remainingSeconds),
        style = KyuriText.Countdown,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { contentDescription = spoken },
    )
    if (lockout.failedAttempts > 0) {
        Text(
            text = pluralStringResource(
                R.plurals.lockout_failed_attempts,
                lockout.failedAttempts,
                lockout.failedAttempts,
            ),
            style = KyuriText.Caption,
            color = KyuriColors.SecondaryText,
            textAlign = TextAlign.Center,
        )
    }
}

/** Whole minutes rounded up; under a minute is "menos de un minuto". Changes at most once a minute. */
@Composable
private fun coarseDescription(remainingSeconds: Long): String {
    if (remainingSeconds < SECONDS_PER_MINUTE) return stringResource(R.string.lockout_retry_in_less_than_minute)
    val minutes = ((remainingSeconds + SECONDS_PER_MINUTE - 1) / SECONDS_PER_MINUTE).toInt()
    return pluralStringResource(R.plurals.lockout_retry_in_minutes, minutes, minutes)
}

@Composable
private fun spokenDescription(remainingSeconds: Long): String {
    val minutes = (remainingSeconds / SECONDS_PER_MINUTE).toInt()
    val seconds = (remainingSeconds % SECONDS_PER_MINUTE).toInt()
    val secondsPart = pluralStringResource(R.plurals.lockout_remaining_seconds, seconds, seconds)
    if (minutes == 0) return secondsPart
    val minutesPart = pluralStringResource(R.plurals.lockout_remaining_minutes, minutes, minutes)
    return if (seconds == 0) minutesPart else stringResource(R.string.lockout_remaining_both, minutesPart, secondsPart)
}

/** "mm:ss"; minutes may exceed 59 for the one-hour wait. */
internal fun formatCountdown(remainingSeconds: Long): String =
    String.format(
        Locale.ROOT,
        "%02d:%02d",
        remainingSeconds / SECONDS_PER_MINUTE,
        remainingSeconds % SECONDS_PER_MINUTE,
    )
