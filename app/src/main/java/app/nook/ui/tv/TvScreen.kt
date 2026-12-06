package app.nook.ui.tv

import androidx.compose.runtime.Composable
import app.nook.AppContainer
import app.nook.ui.components.InfoNote
import app.nook.ui.components.DetailScaffold
import app.nook.ui.theme.NookColors

/** PLACEHOLDER: the Google TV agent replaces this file wholesale. */
@Composable
fun TvScreen(deviceId: String, container: AppContainer, onBack: () -> Unit) {
    DetailScaffold("TV", "TCL Google TV", onBack, NookColors.Tv) {
        InfoNote("TV remote arrives in a later update.")
    }
}
