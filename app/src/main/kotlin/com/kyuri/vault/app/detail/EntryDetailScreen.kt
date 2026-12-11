package com.kyuri.vault.app.detail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.KyuriColors
import com.kyuri.vault.app.ui.KyuriText
import com.kyuri.vault.app.ui.SecondaryButton
import com.kyuri.vault.app.ui.TestTags
import com.kyuri.vault.app.vault.formatModifiedDate
import com.kyuri.vault.app.vault.iconRes
import com.kyuri.vault.app.vault.labelRes
import com.kyuri.vault.entries.EntryDetail

/**
 * Stateful entry of the Detail screen for the entry [entryId]. Navigation is a lambda of the caller: the ViewModel
 * never navigates. The screen goes back through [onBack] after a deletion and when the entry no longer exists.
 */
@Composable
internal fun EntryDetailRoute(
    entryId: String,
    onBack: () -> Unit,
    viewModel: EntryDetailViewModel = hiltViewModel<EntryDetailViewModel, EntryDetailViewModel.Factory>(
        creationCallback = { it.create(entryId) },
    ),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = EntryDetailActions(onBack = onBack, onDelete = viewModel::onDelete, onRetry = viewModel::onRetry)
    EntryDetailScreen(state = state, actions = actions)
}

/** The events of the Detail screen, grouped so the stateless screen takes the state and one parameter for them. */
@Immutable
internal class EntryDetailActions(
    val onBack: () -> Unit = {},
    val onDelete: () -> Unit = {},
    val onRetry: () -> Unit = {},
)

/**
 * The Detail screen (Figma nodes `12:311`, `12:333`, `12:357`, `12:379`): back arrow, the header with the type icon,
 * name and type, the fields of the type, and at the bottom the modification date and "Eliminar". Stateless: it
 * receives the state and lambdas only. The edit pencil, the eye and the copy icons wait for change 4b.
 *
 * "Eliminar" opens a dialog that names the entry; only its confirmation calls [EntryDetailActions.onDelete]. The
 * dialog flag is a plain boolean, the only thing this screen saves. Back is ignored while a delete runs.
 */
@Composable
internal fun EntryDetailScreen(state: EntryDetailUiState, actions: EntryDetailActions, modifier: Modifier = Modifier) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    // The same lambda serves a deletion and an entry that is gone: the Vault shows the notice only for the first.
    LaunchedEffect(state.finished) { if (state.finished) actions.onBack() }
    BackHandler(enabled = state.deleting) {}
    Scaffold(
        modifier = modifier.testTag(TestTags.ENTRY_DETAIL_SCREEN),
        containerColor = KyuriColors.Background,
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
            BackBar(onBack = { if (!state.deleting) actions.onBack() })
            when (val content = state.content) {
                DetailContent.Loading -> Box(Modifier.weight(1f))
                DetailContent.LoadFailed -> LoadFailed(actions.onRetry, Modifier.weight(1f))
                is DetailContent.Loaded -> {
                    Column(
                        modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        DetailHeader(content.detail)
                        EntryDetailFields(content.detail)
                    }
                    DeleteBar(content.detail, state, onDelete = { confirmDelete = true })
                }
            }
        }
    }
    val loaded = state.content as? DetailContent.Loaded
    if (confirmDelete && loaded != null) {
        DeleteDialog(
            name = loaded.detail.name,
            onCancel = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                actions.onDelete()
            },
        )
    }
}

@Composable
private fun BackBar(onBack: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp).testTag(TestTags.ENTRY_DETAIL_BACK)) {
            Icon(
                painterResource(R.drawable.ic_arrow_back),
                contentDescription = stringResource(R.string.entry_detail_back),
            )
        }
    }
}

/** The green round type icon with the name (a heading) and the type label below it. */
@Composable
private fun DetailHeader(detail: EntryDetail) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            modifier = Modifier.size(56.dp).background(KyuriColors.ConfirmGreen, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            // Decorative: the type label below the name says the same.
            Image(painterResource(detail.type.iconRes), contentDescription = null, modifier = Modifier.size(28.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = detail.name,
                style = KyuriText.ScreenTitle,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(TestTags.ENTRY_DETAIL_NAME).semantics { heading() },
            )
            Text(
                text = stringResource(detail.type.labelRes),
                style = KyuriText.Body,
                color = KyuriColors.SecondaryText,
                modifier = Modifier.testTag(TestTags.ENTRY_DETAIL_TYPE),
            )
        }
    }
}

/** The failure to read the entry, with a retry. Back stays available in the bar above. */
@Composable
private fun LoadFailed(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().testTag(TestTags.ENTRY_DETAIL_LOAD_FAILED),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.entry_detail_load_failed_title),
            style = KyuriText.PinTitle,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(R.string.entry_detail_load_failed_body),
            style = KyuriText.Body,
            color = KyuriColors.SecondaryText,
        )
        SecondaryButton(
            text = stringResource(R.string.entry_detail_retry),
            onClick = onRetry,
            modifier = Modifier.testTag(TestTags.ENTRY_DETAIL_RETRY),
        )
    }
}

/** The footer with the modification date, the failure of a deletion if any, and the outlined "Eliminar". */
@Composable
private fun DeleteBar(detail: EntryDetail, state: EntryDetailUiState, onDelete: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val date = remember(detail.updatedAt, locale) { formatModifiedDate(detail.updatedAt, locale) }
    Column(
        modifier = Modifier.padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        state.deleteError?.let { error ->
            Text(
                text = stringResource(error.messageRes()),
                style = KyuriText.Caption,
                color = KyuriColors.SecondaryText,
                modifier = Modifier
                    .testTag(TestTags.ENTRY_DETAIL_DELETE_ERROR)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Text(
            text = stringResource(R.string.entry_detail_footer, date),
            style = KyuriText.Caption,
            color = KyuriColors.SecondaryText,
            modifier = Modifier.testTag(TestTags.ENTRY_DETAIL_MODIFIED),
        )
        OutlinedButton(
            onClick = onDelete,
            enabled = !state.deleting,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, KyuriColors.DeleteOutline),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = KyuriColors.DeleteOutline,
                disabledContentColor = KyuriColors.DeleteOutline,
            ),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(TestTags.ENTRY_DETAIL_DELETE),
        ) {
            val label = if (state.deleting) R.string.entry_detail_deleting else R.string.entry_detail_delete
            Text(text = stringResource(label), style = KyuriText.ButtonLabel)
        }
    }
}

/** The deletion dialog. It names the entry and inherits the window's secure flag (the default `securePolicy`). */
@Composable
private fun DeleteDialog(name: String, onCancel: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.entry_detail_delete_title, name)) },
        text = { Text(stringResource(R.string.entry_detail_delete_body)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = 48.dp).testTag(TestTags.ENTRY_DETAIL_DELETE_CONFIRM),
            ) {
                Text(stringResource(R.string.entry_detail_delete_confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.heightIn(min = 48.dp).testTag(TestTags.ENTRY_DETAIL_DELETE_CANCEL),
            ) {
                Text(stringResource(R.string.entry_detail_delete_cancel))
            }
        },
    )
}

private fun DeleteError.messageRes(): Int = when (this) {
    DeleteError.LOCKED -> R.string.entry_detail_delete_error_locked
    DeleteError.FAILED -> R.string.entry_detail_delete_error_failed
}
