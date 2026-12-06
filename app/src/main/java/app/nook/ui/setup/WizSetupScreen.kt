package app.nook.ui.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.nook.AppContainer
import app.nook.devices.wiz.FoundBulb
import app.nook.devices.wiz.UdpWizTransport
import app.nook.devices.wiz.WizClient
import app.nook.devices.wiz.WizSetup
import app.nook.ui.components.DetailScaffold
import app.nook.ui.components.InfoNote
import app.nook.ui.components.OutlineButton
import app.nook.ui.components.SectionLabel
import app.nook.ui.theme.NookColors
import kotlinx.coroutines.launch

/** Find WiZ bulbs on the Wi-Fi, add them with a name, or remove them again. */
@Composable
fun WizSetupScreen(container: AppContainer, onBack: () -> Unit) {
    val setup = remember(container) {
        WizSetup(
            WizClient(UdpWizTransport(container.network.udp, container.network)),
            container.registry,
            container.setupStatus,
            container.log,
        )
    }
    val added by setup.added.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<FoundBulb>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<FoundBulb?>(null) }
    var name by remember { mutableStateOf(WizSetup.DEFAULT_NAME) }

    val addedMacs = added.map { it.hardwareId }.toSet()
    val candidates = found.filter { it.mac !in addedMacs }

    DetailScaffold("WiZ bulb", "Setup", onBack, NookColors.Amber, backLabel = "Settings") {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
        ) {
            InfoNote("Your phone and the bulb need to be on the same Wi-Fi. Nook looks for WiZ bulbs on it.")

            if (added.isNotEmpty()) {
                SectionLabel("Added")
                added.forEach { cfg ->
                    Row(Modifier.fillMaxWidth().card().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(cfg.name, style = MaterialTheme.typography.titleMedium, color = NookColors.Text)
                            Text("Bulb ending …${cfg.hardwareId.takeLast(4)}", style = MaterialTheme.typography.bodyMedium, color = NookColors.Muted)
                        }
                        TextButton(onClick = { scope.launch { setup.remove(cfg.id) } }) {
                            Text("Remove", color = NookColors.Led)
                        }
                    }
                }
            }

            error?.let { InfoNote(it) }

            if (candidates.isNotEmpty()) {
                SectionLabel("Found")
                candidates.forEach { bulb ->
                    val isSelected = selected == bulb
                    Row(
                        Modifier.fillMaxWidth().card(if (isSelected) NookColors.Amber else NookColors.Hairline)
                            .clickable { selected = bulb }.padding(horizontal = 16.dp, vertical = 14.dp),
                    ) {
                        Text("Bulb ending …${bulb.mac.takeLast(4)}", style = MaterialTheme.typography.titleMedium, color = NookColors.Text, modifier = Modifier.weight(1f))
                        Text(if (isSelected) "Selected" else "Tap to add", style = MaterialTheme.typography.labelMedium, color = NookColors.Muted)
                    }
                }
            } else if (searched && !searching && error == null) {
                InfoNote(if (found.isEmpty()) "No bulbs found. Check the bulb is on and on the same Wi-Fi, then try again." else "That's every bulb found, and all are added.")
            }

            selected?.takeIf { it in candidates }?.let { bulb ->
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(32) },
                    label = { Text("Name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlineButton(
                    "Add bulb",
                    onClick = {
                        scope.launch {
                            setup.add(bulb, name)
                            selected = null
                            name = WizSetup.DEFAULT_NAME
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    color = NookColors.Amber,
                )
            }

            OutlineButton(
                if (searching) "Looking…" else "Find bulb",
                onClick = {
                    if (searching) return@OutlineButton
                    searching = true
                    error = null
                    scope.launch {
                        setup.find()
                            .onSuccess { found = it; searched = true }
                            .onFailure { error = it.message ?: "Couldn't search the network"; searched = true }
                        searching = false
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Outlined.Search,
                color = NookColors.Amber,
            )
        }
    }
}

private fun Modifier.card(border: androidx.compose.ui.graphics.Color = NookColors.Hairline): Modifier =
    this.background(NookColors.Surface, RoundedCornerShape(20.dp)).border(1.dp, border, RoundedCornerShape(20.dp))
