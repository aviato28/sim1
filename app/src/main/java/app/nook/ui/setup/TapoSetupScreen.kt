package app.nook.ui.setup

import androidx.compose.runtime.Composable
import app.nook.AppContainer
import app.nook.ui.components.DetailScaffold
import app.nook.ui.components.InfoNote
import app.nook.ui.theme.NookColors

/** PLACEHOLDER: the brand agent replaces this file wholesale. */
@Composable
fun TapoSetupScreen(container: AppContainer, onBack: () -> Unit) {
    DetailScaffold("Tapo geyser plug", "Setup", onBack, NookColors.Amber, backLabel = "Settings") {
        InfoNote("Setup arrives in a later update.")
    }
}
