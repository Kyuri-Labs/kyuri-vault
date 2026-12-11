package com.kyuri.vault.app.register

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.ConfirmButton
import com.kyuri.vault.app.ui.KyuriColors
import com.kyuri.vault.app.ui.KyuriText
import com.kyuri.vault.app.ui.TestTags
import com.kyuri.vault.app.vault.TypeChip
import com.kyuri.vault.app.vault.labelRes
import com.kyuri.vault.entries.DraftField
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.entries.WifiSecurity

/**
 * Stateful entry of the Register screen. Navigation is a lambda of the caller: the ViewModel never navigates. The
 * screen goes back through [onBack] after a save and after the user confirms discarding the form.
 */
@Composable
internal fun EntryFormRoute(onBack: () -> Unit, viewModel: EntryFormViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = EntryFormActions(
        onBack = onBack,
        onDiscard = {
            viewModel.onDiscard()
            onBack()
        },
        onTypeSelected = viewModel::onTypeSelected,
        onNameChange = viewModel::onNameChange,
        onUsernameChange = viewModel::onUsernameChange,
        onHolderChange = viewModel::onHolderChange,
        onExpiryChange = viewModel::onExpiryChange,
        onSecurityChange = viewModel::onSecurityChange,
        onSecretEdited = viewModel::onSecretEdited,
        onSave = viewModel::onSave,
    )
    EntryFormScreen(
        state = state,
        secrets = viewModel.secrets,
        actions = actions,
        revealLastTyped = rememberShowPasswordsSetting(),
    )
}

/** The events of the Register screen, grouped so the stateless screen takes the state and one parameter for them. */
@Immutable
// One lambda per UI event: this class exists to carry them, so a shorter list would only hide an event.
@Suppress("LongParameterList")
internal class EntryFormActions(
    val onBack: () -> Unit = {},
    val onDiscard: () -> Unit = {},
    val onTypeSelected: (EntryType) -> Unit = {},
    val onNameChange: (String) -> Unit = {},
    val onUsernameChange: (String) -> Unit = {},
    val onHolderChange: (String) -> Unit = {},
    val onExpiryChange: (String) -> Unit = {},
    val onSecurityChange: (WifiSecurity) -> Unit = {},
    val onSecretEdited: (DraftField) -> Unit = {},
    val onSave: () -> Unit = {},
)

/**
 * The Register screen (Figma nodes `12:205`, `12:129`, `12:155`, `12:183`): back arrow and title, the type tiles, the
 * fields of the selected type, and at the bottom the save button with the footer. Stateless: it receives the state,
 * the secret fields owned by the ViewModel, and lambdas only.
 *
 * Back, from the arrow or the system, asks for confirmation when the form holds something; it is ignored while a save
 * runs. The dialog flag is a plain boolean, the only thing this screen saves.
 *
 * [revealLastTyped] is the system "Show passwords" setting, resolved by the caller: when on, a secret field shows the
 * last typed character briefly; by default every typed character is hidden at once.
 */
@Composable
internal fun EntryFormScreen(
    state: EntryFormUiState,
    secrets: EntryFormSecrets,
    actions: EntryFormActions,
    modifier: Modifier = Modifier,
    revealLastTyped: Boolean = false,
) {
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    // A saved entry returns to the Vault; the same lambda serves "discard", which has nothing to save.
    LaunchedEffect(state.saved) { if (state.saved) actions.onBack() }
    val requestBack = {
        when {
            state.saving -> Unit
            state.isDirty -> confirmDiscard = true
            else -> actions.onBack()
        }
    }
    BackHandler(enabled = state.isDirty || state.saving, onBack = requestBack)
    Scaffold(
        modifier = modifier.testTag(TestTags.ENTRY_CREATE_SCREEN),
        containerColor = KyuriColors.Background,
        // Includes the keyboard, so the save button rides above it while the user types.
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Header(state.type, onBack = requestBack)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .testTag(TestTags.ENTRY_FORM_BODY),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TypeSelector(state.type, enabled = !state.saving, onSelect = actions.onTypeSelected)
                EntryFormFields(state, secrets, actions, revealLastTyped)
            }
            SaveBar(state, onSave = actions.onSave)
        }
    }
    if (confirmDiscard) {
        DiscardDialog(
            onKeepEditing = { confirmDiscard = false },
            onDiscard = {
                confirmDiscard = false
                actions.onDiscard()
            },
        )
    }
}

@Composable
private fun Header(type: EntryType, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp).testTag(TestTags.ENTRY_FORM_BACK)) {
            Icon(
                painterResource(R.drawable.ic_arrow_back),
                contentDescription = stringResource(R.string.entry_form_back),
            )
        }
        Text(
            text = stringResource(type.formTitleRes()),
            style = KyuriText.ScreenTitle,
            modifier = Modifier.semantics { heading() },
        )
    }
}

/** "Selecciona un tipo" and the four tiles, single choice. The name survives a change; the secrets do not. */
@Composable
private fun TypeSelector(selected: EntryType, enabled: Boolean, onSelect: (EntryType) -> Unit) {
    Text(stringResource(R.string.entry_form_choose_type), style = KyuriText.BodySemiBold)
    Row(
        modifier = Modifier.selectableGroup().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        EntryType.entries.forEach { type ->
            TypeChip(
                label = stringResource(type.labelRes),
                selected = selected == type,
                modifier = Modifier.testTag(TestTags.ENTRY_FORM_TYPE_PREFIX + type.name),
            ) { if (enabled) onSelect(type) }
        }
    }
}

/** The failure message, the save button and the footer. The button stays disabled while there are errors. */
@Composable
private fun SaveBar(state: EntryFormUiState, onSave: () -> Unit) {
    Column(
        modifier = Modifier.padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        state.saveError?.let { SaveErrorMessage(stringResource(it.messageRes())) }
        ConfirmButton(
            text = stringResource(if (state.saving) R.string.entry_form_saving else R.string.entry_form_save),
            onClick = onSave,
            enabled = state.canSave && !state.saving,
            modifier = Modifier.testTag(TestTags.ENTRY_FORM_SAVE),
        )
        Text(
            text = stringResource(R.string.entry_form_footer),
            style = KyuriText.Caption,
            color = KyuriColors.SecondaryText,
        )
    }
}

@Composable
private fun SaveErrorMessage(text: String) {
    Row(
        modifier = Modifier
            .testTag(TestTags.ENTRY_FORM_SAVE_ERROR)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Decorative: the text carries the meaning.
        Image(painterResource(R.drawable.ic_alert), contentDescription = null, modifier = Modifier.size(16.dp))
        Text(text = text, style = KyuriText.Caption, color = KyuriColors.SecondaryText)
    }
}

/** The unsaved-changes dialog. It inherits the window's secure flag (the default `securePolicy`). */
@Composable
private fun DiscardDialog(onKeepEditing: () -> Unit, onDiscard: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        title = { Text(stringResource(R.string.entry_form_discard_title)) },
        text = { Text(stringResource(R.string.entry_form_discard_body)) },
        confirmButton = {
            TextButton(
                onClick = onDiscard,
                modifier = Modifier.heightIn(min = 48.dp).testTag(TestTags.ENTRY_FORM_DISCARD_CONFIRM),
            ) {
                Text(stringResource(R.string.entry_form_discard_confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onKeepEditing,
                modifier = Modifier.heightIn(min = 48.dp).testTag(TestTags.ENTRY_FORM_DISCARD_DISMISS),
            ) {
                Text(stringResource(R.string.entry_form_discard_dismiss))
            }
        },
    )
}
