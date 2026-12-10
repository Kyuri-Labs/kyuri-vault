package com.kyuri.vault.app.splash

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import com.kyuri.vault.app.R
import com.kyuri.vault.app.ui.TestTags

/** Neutral splash for `Initializing`: a progress indicator announced as "Cargando" ("Loading"). */
@Composable
internal fun SplashScreen(modifier: Modifier = Modifier) {
    val loading = stringResource(R.string.splash_loading)
    Box(
        modifier = modifier.fillMaxSize().safeDrawingPadding().testTag(TestTags.SPLASH),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(modifier = Modifier.semantics { contentDescription = loading })
    }
}
