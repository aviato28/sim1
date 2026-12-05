package app.nook.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.nook.ui.theme.NookColors
import app.nook.update.UpdateState
import app.nook.update.release

/** Amber-outlined card shown when an update can be acted on. Renders nothing otherwise. */
@Composable
fun UpdateCard(state: UpdateState, onUpdate: () -> Unit, modifier: Modifier = Modifier) {
    val release = state.release ?: return
    Column(
        modifier
            .fillMaxWidth()
            .border(1.5.dp, NookColors.Amber, TileShape)
            .padding(16.dp),
    ) {
        Text("Update available · ${release.versionName}", style = MaterialTheme.typography.titleMedium, color = NookColors.Amber)
        val notes = release.notes.lines().filter { it.isNotBlank() }.take(4).joinToString("\n")
        if (notes.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(notes, style = MaterialTheme.typography.bodyMedium, color = NookColors.Text)
        }
        Spacer(Modifier.height(12.dp))
        when (state) {
            is UpdateState.Downloading -> {
                val progress = if (state.total > 0) state.downloaded.toFloat() / state.total else 0f
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                    color = NookColors.Amber,
                    trackColor = NookColors.Raised,
                )
                Text("Downloading… ${(progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, color = NookColors.Muted, modifier = Modifier.padding(top = 6.dp))
            }
            is UpdateState.Installing ->
                Text("Installing… confirm in the Android prompt.", style = MaterialTheme.typography.bodySmall, color = NookColors.Muted)
            is UpdateState.NeedsInstallPermission -> {
                Text(
                    "Android needs your OK to let Nook install updates. Turn on \"Allow from this source\", then come back.",
                    style = MaterialTheme.typography.bodySmall, color = NookColors.Muted,
                )
                Spacer(Modifier.height(8.dp))
                OutlineButton("Open settings", onUpdate, Modifier.fillMaxWidth(), color = NookColors.Amber)
            }
            is UpdateState.InstallFailed -> {
                Text(state.message, style = MaterialTheme.typography.bodySmall, color = NookColors.Led)
                Spacer(Modifier.height(8.dp))
                OutlineButton("Try again", onUpdate, Modifier.fillMaxWidth(), color = NookColors.Amber)
            }
            else -> OutlineButton("Update", onUpdate, Modifier.fillMaxWidth(), color = NookColors.Amber)
        }
    }
}
