package app.nook.ui.geyser

import androidx.compose.runtime.Composable
import app.nook.AppContainer
import app.nook.ui.components.InfoNote
import app.nook.ui.components.DetailScaffold
import app.nook.ui.theme.NookColors

/** PLACEHOLDER: the Tapo agent replaces this file wholesale. */
@Composable
fun GeyserScreen(deviceId: String, container: AppContainer, onBack: () -> Unit) {
    DetailScaffold("Geyser", "Tapo plug", onBack, NookColors.Plug) {
        InfoNote("Geyser controls arrive in a later update.")
    }
}
