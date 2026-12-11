package com.kyuri.vault.app.register

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Whether the system "Show passwords" setting (`Settings.System.TEXT_SHOW_PASSWORD`) is on, read when the screen is
 * composed. It is read here, in the UI layer, because it is a device preference and not vault state. A setting that
 * cannot be read counts as off: the secret fields then hide every typed character.
 */
@Composable
internal fun rememberShowPasswordsSetting(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) {
        runCatching { Settings.System.getInt(resolver, Settings.System.TEXT_SHOW_PASSWORD, 0) == 1 }
            .getOrDefault(false)
    }
}
