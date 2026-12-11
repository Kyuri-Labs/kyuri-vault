package com.kyuri.vault.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.kyuri.vault.app.create.CreatePinEntryRoute
import com.kyuri.vault.app.create.CreateStep
import com.kyuri.vault.app.create.CreateWarningRoute
import com.kyuri.vault.app.detail.EntryDetailRoute
import com.kyuri.vault.app.register.EntryFormRoute
import com.kyuri.vault.app.splash.SplashScreen
import com.kyuri.vault.app.unlock.UnlockRoute
import com.kyuri.vault.app.unrecoverable.RestorePendingRoute
import com.kyuri.vault.app.unrecoverable.UnrecoverableEraseRoute
import com.kyuri.vault.app.unrecoverable.UnrecoverableRoute
import com.kyuri.vault.app.vault.VaultRoute

/** Stateful root of the app: renders the stack owned by [RootViewModel]. */
@Composable
internal fun AppNavigation(modifier: Modifier = Modifier, viewModel: RootViewModel = hiltViewModel()) {
    NavDisplay(
        backStack = viewModel.backStack,
        modifier = modifier,
        // On the root entry NavDisplay does not intercept back, so the activity finishes.
        onBack = viewModel::back,
        // The ViewModelStore decorator gives every entry its own ViewModelStore (a popped or
        // replaced entry clears its ViewModels); it needs the saveable-state decorator next to it.
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        entryProvider = entryProvider<AppKey> {
            entry<Splash> { SplashScreen() }
            entry<CreateEnterPin> {
                CreatePinEntryRoute(CreateStep.ENTER, onNavigate = viewModel::navigate, onBack = viewModel::back)
            }
            entry<CreateConfirmPin> {
                CreatePinEntryRoute(CreateStep.CONFIRM, onNavigate = viewModel::navigate, onBack = viewModel::back)
            }
            entry<CreateWarning> {
                CreateWarningRoute(onNavigate = viewModel::navigate, onBack = viewModel::back)
            }
            entry<Unlock> { UnlockRoute() }
            entry<Vault> {
                VaultRoute(
                    onCreate = { viewModel.navigate(EntryCreate) },
                    onOpen = { id -> viewModel.navigate(EntryDetail(id.value)) },
                )
            }
            entry<EntryCreate> { EntryFormRoute(onBack = viewModel::back) }
            entry<EntryDetail> { key -> EntryDetailRoute(entryId = key.id, onBack = viewModel::back) }
            entry<Unrecoverable> { UnrecoverableRoute(onNavigate = viewModel::navigate) }
            entry<UnrecoverableErase> { UnrecoverableEraseRoute(onBack = viewModel::back) }
            entry<RestorePending> { RestorePendingRoute(onBack = viewModel::back) }
        },
    )
}
