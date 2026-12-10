package com.kyuri.vault.app.unrecoverable

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyuri.vault.app.R
import com.kyuri.vault.app.navigation.AppKey
import com.kyuri.vault.app.navigation.RestorePending
import com.kyuri.vault.app.navigation.UnrecoverableErase
import com.kyuri.vault.app.ui.DestructiveButton
import com.kyuri.vault.app.ui.ErrorChip
import com.kyuri.vault.app.ui.KyuriColors
import com.kyuri.vault.app.ui.KyuriText
import com.kyuri.vault.app.ui.PrimaryButton
import com.kyuri.vault.app.ui.SecondaryButton
import com.kyuri.vault.app.ui.TestTags

/** Explanation shown in `Unrecoverable`. It only navigates, so it needs no ViewModel. */
@Composable
internal fun UnrecoverableRoute(onNavigate: (AppKey) -> Unit) {
    UnrecoverableScreen(
        onErase = { onNavigate(UnrecoverableErase) },
        onRestore = { onNavigate(RestorePending) },
    )
}

/** Erase destination. Back is swallowed while the reset runs: it cannot be cancelled once started. */
@Composable
internal fun UnrecoverableEraseRoute(onBack: () -> Unit, viewModel: UnrecoverableViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    BackHandler(enabled = state.busy) { /* The erase cannot be interrupted from the screen. */ }
    UnrecoverableEraseScreen(
        state = state,
        onConfirmationChange = viewModel::onConfirmationChange,
        onErase = viewModel::onErase,
        onBack = onBack,
    )
}

/** "Not available yet" destination of the restore option. It deletes nothing. */
@Composable
internal fun RestorePendingRoute(onBack: () -> Unit) {
    RestorePendingScreen(onBack = onBack)
}

/**
 * Stateless explanation: the vault can no longer be opened, with the two options. It shows no technical detail
 * (never the reason code) and no keypad.
 */
@Composable
internal fun UnrecoverableScreen(onErase: () -> Unit, onRestore: () -> Unit, modifier: Modifier = Modifier) {
    UnrecoverableLayout(title = R.string.unrecoverable_title, modifier = modifier) {
        Text(
            text = stringResource(R.string.unrecoverable_body),
            style = KyuriText.Body,
            textAlign = TextAlign.Center,
        )
        DestructiveButton(text = stringResource(R.string.unrecoverable_erase_action), onClick = onErase)
        PrimaryButton(text = stringResource(R.string.unrecoverable_restore_action), onClick = onRestore)
    }
}

/**
 * Stateless erase confirmation: the destruction warning, a field where [ERASE_PHRASE] must be typed, and a button
 * enabled only on an exact match ([UnrecoverableEraseUiState.canErase]).
 */
@Composable
internal fun UnrecoverableEraseScreen(
    state: UnrecoverableEraseUiState,
    onConfirmationChange: (String) -> Unit,
    onErase: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    UnrecoverableLayout(title = R.string.unrecoverable_erase_title, modifier = modifier) {
        Text(
            text = stringResource(R.string.unrecoverable_erase_warning),
            style = KyuriText.BodySemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.unrecoverable_erase_instruction),
            style = KyuriText.Body,
            textAlign = TextAlign.Center,
        )
        val label = stringResource(R.string.unrecoverable_erase_field_label)
        OutlinedTextField(
            value = state.confirmation,
            onValueChange = onConfirmationChange,
            enabled = !state.busy,
            singleLine = true,
            label = { Text(label) },
            // Capitals are a convenience only; the match stays exact (no case folding anywhere).
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { onErase() }),
            modifier = Modifier.fillMaxWidth().testTag(TestTags.ERASE_CONFIRMATION),
        )
        if (state.failed) ErrorChip(R.string.unrecoverable_erase_error)
        DestructiveButton(
            text = stringResource(
                if (state.busy) R.string.unrecoverable_erasing else R.string.unrecoverable_erase_button,
            ),
            onClick = onErase,
            enabled = state.canErase,
        )
        SecondaryButton(
            text = stringResource(R.string.unrecoverable_back),
            onClick = onBack,
            enabled = !state.busy,
        )
    }
}

/** Stateless "not available yet" destination with a back action. */
@Composable
internal fun RestorePendingScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    UnrecoverableLayout(title = R.string.restore_pending_title, modifier = modifier) {
        Text(
            text = stringResource(R.string.restore_pending_body),
            style = KyuriText.Body,
            textAlign = TextAlign.Center,
        )
        SecondaryButton(text = stringResource(R.string.unrecoverable_back), onClick = onBack)
    }
}

/** Shared frame: insets through the Scaffold, IME padding for the text field, scrollable for large fonts. */
@Composable
private fun UnrecoverableLayout(
    @StringRes title: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Scaffold(modifier = modifier, containerColor = KyuriColors.Background) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(title),
                style = KyuriText.ScreenTitle,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            content()
        }
    }
}
