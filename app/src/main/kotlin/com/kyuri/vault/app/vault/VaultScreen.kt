package com.kyuri.vault.app.vault

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.TestTags

@Composable
internal fun VaultRoute(viewModel: VaultViewModel = hiltViewModel()) {
    VaultScreen(onLock = viewModel::onLock)
}

/** Empty state with a lock button at the bottom. Stateless: it only receives lambdas. */
@Composable
internal fun VaultScreen(onLock: () -> Unit, modifier: Modifier = Modifier) {
    Scaffold(modifier = modifier.testTag(TestTags.VAULT_SCREEN)) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
        ) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.vault_empty_title),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Button(
                onClick = onLock,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(TestTags.VAULT_LOCK),
            ) {
                Text(text = stringResource(R.string.vault_lock_button))
            }
        }
    }
}
