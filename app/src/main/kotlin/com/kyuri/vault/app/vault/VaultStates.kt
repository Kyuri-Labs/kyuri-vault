package com.kyuri.vault.app.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.KyuriColors
import com.kyuri.vault.app.ui.KyuriText
import com.kyuri.vault.app.ui.PrimaryButton
import com.kyuri.vault.app.ui.SecondaryButton
import com.kyuri.vault.app.ui.TestTags

/** The vault has no entries (Figma frame "Vault - Vacío"): a message and the only way to create the first entry. */
@Composable
internal fun VaultEmptyState(onCreate: () -> Unit, modifier: Modifier = Modifier) {
    CenteredState(modifier.testTag(TestTags.VAULT_EMPTY)) {
        // Decorative grey circle of the design.
        Column(Modifier.size(88.dp).background(KyuriColors.KeyGrey, CircleShape)) {}
        StateTitle(stringResource(R.string.vault_empty_title))
        StateBody(stringResource(R.string.vault_empty_body))
        PrimaryButton(
            text = stringResource(R.string.vault_empty_action),
            onClick = onCreate,
            modifier = Modifier.testTag(TestTags.VAULT_EMPTY_CREATE),
        )
    }
}

/**
 * The vault has entries but none matches. With a search text the title repeats it ("Sin resultados para «x»");
 * with only a type selected it is "Sin resultados". "Limpiar filtros" resets both. Figma has no frame for this
 * state, so it reuses the empty state's styles.
 */
@Composable
internal fun VaultNoResultsState(searchText: String, onClearFilters: () -> Unit, modifier: Modifier = Modifier) {
    CenteredState(modifier.testTag(TestTags.VAULT_NO_RESULTS)) {
        StateTitle(
            text = if (searchText.isBlank()) {
                stringResource(R.string.vault_no_results)
            } else {
                stringResource(R.string.vault_no_results_for, searchText)
            },
        )
        SecondaryButton(
            text = stringResource(R.string.vault_clear_filters),
            onClick = onClearFilters,
            modifier = Modifier.testTag(TestTags.VAULT_CLEAR_FILTERS),
        )
    }
}

/** The SDK could not read the database. Deliberately no create button: this is not an empty vault. */
@Composable
internal fun VaultReadFailedState(modifier: Modifier = Modifier) {
    CenteredState(modifier.testTag(TestTags.VAULT_READ_FAILED)) {
        StateTitle(stringResource(R.string.vault_read_failed_title))
        StateBody(stringResource(R.string.vault_read_failed_body))
    }
}

@Composable
private fun CenteredState(modifier: Modifier, content: @Composable () -> Unit) {
    // Scrolls, so a large font or a short window never clips the button.
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        content()
    }
}

@Composable
private fun StateTitle(text: String) {
    Text(
        text = text,
        style = KyuriText.ScreenTitle,
        textAlign = TextAlign.Center,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun StateBody(text: String) {
    Text(text = text, style = KyuriText.Body, color = KyuriColors.SecondaryText, textAlign = TextAlign.Center)
}
