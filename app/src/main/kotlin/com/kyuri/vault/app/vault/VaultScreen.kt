package com.kyuri.vault.app.vault

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyuri.vault.app.R
import com.kyuri.vault.app.messages.UserMessage
import com.kyuri.vault.app.ui.KyuriColors
import com.kyuri.vault.app.ui.KyuriText
import com.kyuri.vault.app.ui.TestTags
import com.kyuri.vault.entries.EntryId
import com.kyuri.vault.entries.EntryType
import kotlinx.coroutines.launch

/** Stateful entry of the Vault screen. Navigation is a lambda of the caller: the ViewModel never navigates. */
@Composable
internal fun VaultRoute(
    onCreate: () -> Unit,
    onOpen: (EntryId) -> Unit,
    viewModel: VaultViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = VaultActions(
        onSearchChange = viewModel::onSearchChange,
        onTypeSelected = viewModel::onTypeSelected,
        onClearFilters = viewModel::onClearFilters,
        onCreate = onCreate,
        onOpen = onOpen,
        onLock = viewModel::onLock,
        onMessageShown = viewModel::onMessageShown,
    )
    VaultScreen(state = state, actions = actions)
}

/** The events of the Vault screen, grouped so the stateless screen takes the state and one parameter for them. */
@Immutable
// One lambda per UI event: this class exists to carry them, so a shorter list would only hide an event.
@Suppress("LongParameterList")
internal class VaultActions(
    val onSearchChange: (String) -> Unit = {},
    val onTypeSelected: (EntryType?) -> Unit = {},
    val onClearFilters: () -> Unit = {},
    val onCreate: () -> Unit = {},
    val onOpen: (EntryId) -> Unit = {},
    val onLock: () -> Unit = {},
    val onMessageShown: () -> Unit = {},
)

/**
 * The Vault screen (Figma node `12:84`): title, search box, type filter, the list or one of its states, and at the
 * bottom the round lock button with the create button. The black tab bar of the design waits for change 4c. Stateless:
 * it receives the state and lambdas only.
 */
@Composable
internal fun VaultScreen(state: VaultUiState, actions: VaultActions, modifier: Modifier = Modifier) {
    val snackbarHost = remember { SnackbarHostState() }
    MessageEffect(state.message, snackbarHost, actions.onMessageShown)
    Scaffold(
        modifier = modifier.testTag(TestTags.VAULT_SCREEN),
        containerColor = KyuriColors.Background,
        snackbarHost = { SnackbarHost(snackbarHost) },
        // Includes the keyboard, so the bottom buttons ride above it while the user types a search.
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
            Text(
                text = stringResource(R.string.vault_title),
                style = KyuriText.ScreenTitle,
                modifier = Modifier.padding(top = 16.dp).semantics { heading() },
            )
            SearchField(state.searchText, actions.onSearchChange)
            if (state.content.hasEntries) VaultTypeFilter(state.typeFilter, actions.onTypeSelected)
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                VaultBody(state, actions)
            }
            BottomBar(showCreate = state.content.hasEntries, onLock = actions.onLock, onCreate = actions.onCreate)
        }
    }
}

/**
 * Shows [message] in the snackbar once. The pending message is consumed before the snackbar is shown, and the
 * snackbar runs in its own scope, so consuming (which clears the key of this effect) does not dismiss it.
 */
@Composable
private fun MessageEffect(message: UserMessage?, host: SnackbarHostState, onShown: () -> Unit) {
    val scope = rememberCoroutineScope()
    val text = message?.let { stringResource(it.text) }
    LaunchedEffect(message) {
        if (text != null) {
            onShown()
            scope.launch { host.showSnackbar(text) }
        }
    }
}

@Composable
private fun VaultBody(state: VaultUiState, actions: VaultActions) {
    when (val content = state.content) {
        VaultContent.Loading -> Unit
        VaultContent.EmptyVault -> VaultEmptyState(actions.onCreate)
        VaultContent.NoResults -> VaultNoResultsState(state.searchText, actions.onClearFilters)
        VaultContent.ReadFailed -> VaultReadFailedState()
        is VaultContent.Entries -> LazyColumn(
            modifier = Modifier.fillMaxSize().testTag(TestTags.VAULT_LIST),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items = content.items, key = { it.id.value }) { VaultListItem(it, actions.onOpen) }
        }
    }
}

/** The search box: white, 8 dp corners, a search icon and the hint "Buscar en bóveda". */
@Composable
private fun SearchField(text: String, onChange: (String) -> Unit) {
    TextField(
        value = text,
        onValueChange = onChange,
        singleLine = true,
        placeholder = { Text(stringResource(R.string.vault_search_hint), style = KyuriText.Body) },
        // Decorative: the field's own label says what it is.
        leadingIcon = { Image(painterResource(R.drawable.ic_search), contentDescription = null, Modifier.size(24.dp)) },
        shape = RoundedCornerShape(8.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.White,
            unfocusedContainerColor = Color.White,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            focusedPlaceholderColor = KyuriColors.HintText,
            unfocusedPlaceholderColor = KyuriColors.HintText,
        ),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
        modifier = Modifier.fillMaxWidth().testTag(TestTags.VAULT_SEARCH),
    )
}

/** The round grey lock button at the left and, when the vault has entries, the green "+" at the right. */
@Composable
private fun BottomBar(showCreate: Boolean, onLock: () -> Unit, onCreate: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onLock,
            modifier = Modifier.size(56.dp).testTag(TestTags.VAULT_LOCK),
            colors = IconButtonDefaults.iconButtonColors(
                containerColor = KyuriColors.KeyGrey,
                contentColor = Color.Black,
            ),
        ) {
            Icon(painterResource(R.drawable.ic_lock), contentDescription = stringResource(R.string.vault_lock_button))
        }
        Box(modifier = Modifier.weight(1f))
        if (showCreate) {
            FloatingActionButton(
                onClick = onCreate,
                shape = CircleShape,
                containerColor = KyuriColors.ConfirmGreen,
                contentColor = Color.Black,
                modifier = Modifier.testTag(TestTags.VAULT_CREATE),
            ) {
                Icon(
                    painterResource(R.drawable.ic_add),
                    contentDescription = stringResource(R.string.vault_create_description),
                )
            }
        }
    }
}
