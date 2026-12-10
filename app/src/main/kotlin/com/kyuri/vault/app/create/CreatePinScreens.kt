package com.kyuri.vault.app.create

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyuri.vault.app.R
import com.kyuri.vault.app.navigation.AppKey
import com.kyuri.vault.app.navigation.CreateConfirmPin
import com.kyuri.vault.app.navigation.CreateWarning
import com.kyuri.vault.app.ui.KyuriColors
import com.kyuri.vault.app.ui.KyuriText
import com.kyuri.vault.app.ui.PrimaryButton
import com.kyuri.vault.app.ui.TestTags
import com.kyuri.vault.app.ui.keypad.PinEntryContent
import com.kyuri.vault.app.ui.keypad.PinEntryState
import com.kyuri.vault.app.ui.keypad.PinPadActions
import com.kyuri.vault.app.ui.rememberTouchExplorationEnabled

/**
 * "Ingresa PIN" ([CreateStep.ENTER]) and "Confirma PIN" ([CreateStep.CONFIRM]). Stateful wrapper: it connects
 * the shared [CreatePinViewModel] to the stateless [CreatePinEntryScreen] and turns its navigation events
 * into [onNavigate] and [onBack] (the root view model owns the stack).
 */
@Composable
internal fun CreatePinEntryRoute(
    step: CreateStep,
    onNavigate: (AppKey) -> Unit,
    onBack: () -> Unit,
    viewModel: CreatePinViewModel = createPinViewModel(),
) {
    CreatePinEffects(step, viewModel, onNavigate, onBack)
    val state by viewModel.state.collectAsStateWithLifecycle()
    CreatePinEntryScreen(
        step = step,
        state = state,
        actions = PinPadActions(
            onDigit = viewModel::onDigit,
            onDelete = viewModel::onDelete,
            onConfirm = viewModel::onConfirm,
        ),
    )
}

/** The non-recovery warning. Back is swallowed while the vault is being created. */
@Composable
internal fun CreateWarningRoute(
    onNavigate: (AppKey) -> Unit,
    onBack: () -> Unit,
    viewModel: CreatePinViewModel = createPinViewModel(),
) {
    CreatePinEffects(CreateStep.WARNING, viewModel, onNavigate, onBack)
    val state by viewModel.state.collectAsStateWithLifecycle()
    BackHandler(enabled = state.busy) { /* The creation cannot be interrupted from the screen. */ }
    CreateWarningScreen(
        acknowledged = state.acknowledged,
        busy = state.busy,
        onAcknowledgedChange = viewModel::onAcknowledgedChange,
        onCreate = viewModel::onCreate,
    )
}

/** Scoped to the activity: Navigation 3 entries cannot share a ViewModel (see [CreatePinViewModel]). */
@Composable
private fun createPinViewModel(): CreatePinViewModel {
    val owner = checkNotNull(LocalActivity.current) as ViewModelStoreOwner
    return hiltViewModel(viewModelStoreOwner = owner)
}

@Composable
private fun CreatePinEffects(
    step: CreateStep,
    viewModel: CreatePinViewModel,
    onNavigate: (AppKey) -> Unit,
    onBack: () -> Unit,
) {
    // Order matters: the keypad mode must be known before the first appearance builds a layout.
    val touchExploration = rememberTouchExplorationEnabled()
    LaunchedEffect(touchExploration) { viewModel.onTouchExploration(touchExploration) }
    LaunchedEffect(step) { viewModel.onAppear(step) }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                CreatePinEvent.TO_CONFIRM -> onNavigate(CreateConfirmPin)
                CreatePinEvent.TO_WARNING -> onNavigate(CreateWarning)
                CreatePinEvent.TO_START -> onBack()
            }
        }
    }
}

/** Stateless PIN entry screen of the creation flow. */
@Composable
internal fun CreatePinEntryScreen(
    step: CreateStep,
    state: CreatePinUiState,
    actions: PinPadActions,
    modifier: Modifier = Modifier,
) {
    val confirming = step == CreateStep.CONFIRM
    PinEntryContent(
        title = if (confirming) R.string.create_confirm_pin_title else R.string.create_enter_pin_title,
        subtitle = if (confirming) R.string.create_confirm_pin_subtitle else R.string.create_enter_pin_subtitle,
        state = PinEntryState(
            digits = state.digits,
            enteredCount = state.enteredCount,
            error = state.error?.messageRes(),
            enabled = !state.busy,
            fixedKeypad = state.fixedKeypad,
        ),
        actions = actions,
        modifier = modifier.testTag(TestTags.CREATE_PIN_ENTRY),
    )
}

@StringRes
private fun CreatePinError.messageRes(): Int = when (this) {
    CreatePinError.TRIVIAL -> R.string.pin_error_trivial
    CreatePinError.MISMATCH -> R.string.pin_error_mismatch
    CreatePinError.DEVICE_LOCKED -> R.string.create_error_device_locked
    CreatePinError.OUT_OF_MEMORY -> R.string.create_error_memory
    CreatePinError.FAILED -> R.string.create_error_failed
}

/** Stateless non-recovery warning; the create button stays disabled until the box is ticked. */
@Composable
internal fun CreateWarningScreen(
    acknowledged: Boolean,
    busy: Boolean,
    onAcknowledgedChange: (Boolean) -> Unit,
    onCreate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(modifier = modifier, containerColor = KyuriColors.Background) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier.size(72.dp).background(Color.Black, CircleShape).clearAndSetSemantics {},
                contentAlignment = Alignment.Center,
            ) { Text("!", style = KyuriText.Badge, color = Color.White) }
            Text(
                text = stringResource(R.string.create_warning_title),
                style = KyuriText.ScreenTitle,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.create_warning_body),
                style = KyuriText.Body,
                textAlign = TextAlign.Center,
            )
            WarningPoints()
            AcknowledgeRow(acknowledged, enabled = !busy, onChange = onAcknowledgedChange)
            PrimaryButton(
                text = stringResource(if (busy) R.string.create_warning_creating else R.string.create_warning_button),
                onClick = onCreate,
                enabled = acknowledged && !busy,
                modifier = Modifier.testTag(TestTags.CREATE_WARNING_CREATE),
            )
        }
    }
}

@Composable
private fun WarningPoints() {
    val points = listOf(
        R.string.create_warning_point_1,
        R.string.create_warning_point_2,
        R.string.create_warning_point_3,
    )
    Column(
        modifier = Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        points.forEach { point ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("\u2022", style = KyuriText.Body, modifier = Modifier.clearAndSetSemantics {})
                Text(stringResource(point), style = KyuriText.Body)
            }
        }
    }
}

/** Checkbox row: the whole row toggles, so the 48 dp target covers the label too. */
@Composable
private fun AcknowledgeRow(checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(TestTags.CREATE_WARNING_ACKNOWLEDGE)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val shape = RoundedCornerShape(6.dp)
        Box(
            modifier = Modifier
                .size(24.dp)
                .background(if (checked) KyuriColors.ConfirmGreen else Color.White, shape)
                .border(2.dp, Color.Black, shape),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Icon(
                    painter = painterResource(R.drawable.ic_pin_confirm),
                    contentDescription = null,
                    tint = Color.Black,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Text(stringResource(R.string.create_warning_acknowledge), style = KyuriText.BodySemiBold)
    }
}
