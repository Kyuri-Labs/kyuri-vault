package com.kyuri.vault.app.ui.keypad

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.KyuriColors
import com.kyuri.vault.app.ui.KyuriText
import com.kyuri.vault.app.ui.TestTags

/** The PIN length of the policy (closed decision: 6 digits); the SDK does not expose it publicly. */
internal const val PIN_LENGTH = 6

// Design size (Figma): 80 dp keys, 24 dp gaps, so the pad is 288 dp wide. On narrower windows both scale down
// together, and a key never goes below the 48 dp minimum touch target.
private val KeySize = 80.dp
private val KeySpacing = 24.dp
private val MinKeySize = 48.dp
private val KeyShape = RoundedCornerShape(8.dp)
private const val GRID_ROWS = 3
private const val GRID_COLUMNS = 3
private const val LAST_DIGIT_INDEX = 9
private const val DIGIT_COUNT = 10

private val DigitKeys = mapOf(
    Key.Zero to 0, Key.One to 1, Key.Two to 2, Key.Three to 3, Key.Four to 4,
    Key.Five to 5, Key.Six to 6, Key.Seven to 7, Key.Eight to 8, Key.Nine to 9,
    Key.NumPad0 to 0, Key.NumPad1 to 1, Key.NumPad2 to 2, Key.NumPad3 to 3, Key.NumPad4 to 4,
    Key.NumPad5 to 5, Key.NumPad6 to 6, Key.NumPad7 to 7, Key.NumPad8 to 8, Key.NumPad9 to 9,
)

/**
 * Stateless PIN keypad. [digits] holds the 10 digits in the order given by the SDK's
 * `KeypadLayout.digits`: positions 0..8 fill a 3x3 grid row by row and position 9 sits in the
 * bottom middle, between delete and confirm. The pad never sees the digits already entered, only
 * their [count]; the ViewModel owns the `PinInput`.
 *
 * Key styling uses the default transient ripple only: no selected or toggled state exists, so
 * nothing stays highlighted after release (a persistent highlight would leak which keys were
 * pressed). Hardware keyboards: number keys, Backspace/Delete and Enter map to the same lambdas
 * (the pad must hold focus, e.g. after Tab). Every key press, touch or hardware, calls
 * [onInteraction] so the caller can forward it to the SDK's auto-lock timer.
 */
@Composable
internal fun PinPad(
    state: PinPadState,
    actions: PinPadActions,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
) {
    val digits = state.digits
    val enabled = state.enabled
    val canDelete = enabled && state.count > 0
    val canConfirm = enabled && state.count == state.pinLength

    // The key handler sits outside the focus target so it also sees events when the pad itself holds focus
    // (a hardware keyboard works without tabbing to a key).
    val focusModifier = if (focusRequester != null) Modifier.focusRequester(focusRequester).focusable() else Modifier
    BoxWithConstraints(modifier) {
        val metrics = keyMetrics(maxWidth)
        Column(
            modifier = Modifier
                .alpha(if (enabled) 1f else KyuriColors.DISABLED_ALPHA)
                .onPreviewKeyEvent { event ->
                    handleKey(event, KeyAvailability(enabled, canDelete, canConfirm), actions)
                }
                .then(focusModifier),
            verticalArrangement = Arrangement.spacedBy(metrics.spacing),
        ) {
            for (row in 0 until GRID_ROWS) {
                Row(horizontalArrangement = Arrangement.spacedBy(metrics.spacing)) {
                    for (column in 0 until GRID_COLUMNS) {
                        DigitKey(digits[row * GRID_COLUMNS + column], enabled, actions, metrics.key)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(metrics.spacing)) {
                val deleteLabel = stringResource(R.string.pin_delete_description)
                PadKey(
                    onClick = { actions.onInteraction(); actions.onDelete() },
                    enabled = canDelete,
                    colors = keyColors(Color.Black, Color.White),
                    modifier = Modifier
                        .size(metrics.key)
                        .unavailableWhen(enabled && !canDelete)
                        .semantics { contentDescription = deleteLabel },
                ) {
                    Icon(painterResource(R.drawable.ic_pin_delete), contentDescription = null, tint = Color.Unspecified)
                }
                DigitKey(digits[LAST_DIGIT_INDEX], enabled, actions, metrics.key)
                val confirmLabel = stringResource(R.string.pin_confirm_description)
                PadKey(
                    onClick = { actions.onInteraction(); actions.onConfirm() },
                    enabled = canConfirm,
                    colors = keyColors(KyuriColors.ConfirmGreen, Color.White),
                    modifier = Modifier
                        .size(metrics.key)
                        .unavailableWhen(enabled && !canConfirm)
                        .testTag(TestTags.PIN_CONFIRM)
                        .semantics { contentDescription = confirmLabel },
                ) {
                    Icon(
                        painterResource(R.drawable.ic_pin_confirm),
                        contentDescription = null,
                        tint = Color.Unspecified,
                    )
                }
            }
        }
    }
}

/** Key size and gap for the available width: the design size when it fits, else both scaled, keys ≥ 48 dp. */
internal data class KeyMetrics(val key: Dp, val spacing: Dp)

internal fun keyMetrics(availableWidth: Dp): KeyMetrics {
    val designWidth = KeySize * GRID_COLUMNS + KeySpacing * (GRID_COLUMNS - 1)
    if (availableWidth >= designWidth) return KeyMetrics(KeySize, KeySpacing)
    val scale = availableWidth / designWidth
    return KeyMetrics(
        key = (KeySize * scale).coerceAtLeast(MinKeySize),
        spacing = min(KeySpacing, KeySpacing * scale),
    )
}

/**
 * What the pad renders. [digits] is `KeypadLayout.digits` (exactly 10); [count] is how many digits
 * are entered, never which ones. [enabled] is false during a lockout.
 */
@Immutable
internal data class PinPadState(
    val digits: List<Int>,
    val count: Int,
    val pinLength: Int,
    val enabled: Boolean = true,
) {
    init {
        require(digits.size == DIGIT_COUNT) { "The keypad needs exactly $DIGIT_COUNT digits" }
    }
}

/** Events the pad sends up. [onInteraction] fires on every key press so the caller can feed auto-lock. */
@Immutable
internal class PinPadActions(
    val onDigit: (Int) -> Unit,
    val onDelete: () -> Unit,
    val onConfirm: () -> Unit,
    val onInteraction: () -> Unit = {},
)

private class KeyAvailability(val canType: Boolean, val canDelete: Boolean, val canConfirm: Boolean)

@Composable
private fun DigitKey(digit: Int, enabled: Boolean, actions: PinPadActions, size: Dp) {
    PadKey(
        onClick = { actions.onInteraction(); actions.onDigit(digit) },
        enabled = enabled,
        colors = keyColors(KyuriColors.KeyGrey, Color.Black),
        modifier = Modifier.size(size).testTag(TestTags.PIN_KEY_PREFIX + digit),
    ) { Text(text = digit.toString(), style = KyuriText.KeyDigit) }
}

/**
 * One key; callers set its square size (80 dp at design size, see [keyMetrics]). Disabled colors equal the
 * enabled ones: a locked pad is dimmed as a whole by [PinPad], and a
 * single key that is not usable yet is dimmed through [unavailableWhen].
 */
@Composable
private fun PadKey(
    onClick: () -> Unit,
    enabled: Boolean,
    colors: ButtonColors,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = KeyShape,
        colors = colors,
        contentPadding = PaddingValues(0.dp),
        modifier = modifier,
    ) { content() }
}

/** A key that cannot be used yet while the pad itself is live (delete when empty, confirm when incomplete). */
private fun Modifier.unavailableWhen(unavailable: Boolean): Modifier =
    if (unavailable) alpha(KyuriColors.DISABLED_ALPHA) else this

@Composable
private fun keyColors(container: Color, content: Color): ButtonColors = ButtonDefaults.buttonColors(
    containerColor = container,
    contentColor = content,
    disabledContainerColor = container,
    disabledContentColor = content,
)

private fun handleKey(event: KeyEvent, available: KeyAvailability, actions: PinPadActions): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    val digit = DigitKeys[event.key]
    val handled = when {
        digit != null -> {
            if (available.canType) actions.onDigit(digit)
            true
        }
        event.key == Key.Backspace || event.key == Key.Delete -> {
            if (available.canDelete) actions.onDelete()
            true
        }
        event.key == Key.Enter || event.key == Key.NumPadEnter -> {
            if (available.canConfirm) actions.onConfirm()
            true
        }
        else -> false
    }
    if (handled) actions.onInteraction()
    return handled
}
