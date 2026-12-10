package com.kyuri.vault.app

import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import com.kyuri.vault.KyuriVault
import com.kyuri.vault.app.navigation.AppNavigation
import com.kyuri.vault.app.ui.KyuriTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** The only activity. Thin on purpose: window flags, edge-to-edge, activity tracking and the root. */
@AndroidEntryPoint
@OptIn(ExperimentalComposeUiApi::class)
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var vault: KyuriVault

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Must be set before any content is drawn so screenshots and recents never show vault data.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        // The app is light-only (see KyuriTheme), so the system bars always use dark icons.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        setContent {
            KyuriTheme {
                // Exposes test tags as resource ids to UiAutomator; true in the qa build type only (design D14).
                val tagsAsResourceId = LocalResources.current.getBoolean(R.bool.kyuri_test_tags_as_resource_id)
                Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = tagsAsResourceId }) {
                    AppNavigation()
                }
            }
        }
    }

    // Touches and key events reset the auto-lock timer. Text typed on the keypad does not always pass
    // through here, so the keypad composable (tasks 3.3 and 5.x) forwards its own key presses too.
    override fun onUserInteraction() {
        super.onUserInteraction()
        vault.session.onUserInteraction()
    }
}
