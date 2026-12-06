package app.nook.ui.bulb

import androidx.compose.runtime.Composable
import app.nook.AppContainer
import app.nook.ui.components.InfoNote
import app.nook.ui.components.DetailScaffold
import app.nook.ui.theme.NookColors

/** PLACEHOLDER: the WiZ agent replaces this file wholesale. */
@Composable
fun BulbScreen(deviceId: String, container: AppContainer, onBack: () -> Unit) {
    DetailScaffold("Bedside bulb", "Philips WiZ", onBack, NookColors.Bulb) {
        InfoNote("Bulb controls arrive in a later update.")
    }
}
