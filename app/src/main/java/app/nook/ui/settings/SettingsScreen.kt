package app.nook.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.CircleShape
import app.nook.ui.theme.NightSetting
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import app.nook.devices.driver.Brand
import app.nook.devices.driver.SetupStatus
import app.nook.ui.SetupRoutes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nook.BuildConfig
import app.nook.log.DebugLog
import app.nook.ui.components.NookIconButton
import app.nook.ui.components.SectionLabel
import app.nook.ui.components.TileShape
import app.nook.ui.components.UpdateCard
import app.nook.ui.theme.NookColors
import app.nook.ui.theme.WordmarkStyle
import app.nook.update.UpdateState
import java.text.DateFormat
import java.util.Date

private const val SHARE_MAX_CHARS = 300_000

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    log: DebugLog,
    onBack: () -> Unit,
    onOpenSetup: (String) -> Unit = {},
    onRunSetup: () -> Unit = {},
) {
    val context = LocalContext.current
    val update by viewModel.updateState.collectAsStateWithLifecycle()
    val lastChecked by viewModel.lastChecked.collectAsStateWithLifecycle()
    val unreachable by viewModel.simulateUnreachable.collectAsStateWithLifecycle()
    val statuses by viewModel.setupStatuses.collectAsStateWithLifecycle()
    val rate by viewModel.electricityRate.collectAsStateWithLifecycle()
    val simulated by viewModel.useSimulatedDevices.collectAsStateWithLifecycle()
    val nightSetting by viewModel.nightSetting.collectAsStateWithLifecycle()
    var editingRate by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().background(NookColors.Ground)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NookIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onBack)
            Text("Settings", style = MaterialTheme.typography.headlineMedium, color = NookColors.Text, modifier = Modifier.padding(start = 14.dp))
        }

        SectionLabel("About")
        Card {
            Text("Nook", style = WordmarkStyle.copy(fontSize = 28.sp), modifier = Modifier.padding(16.dp, 16.dp, 16.dp, 0.dp))
            Text("Everything in your nook.", style = MaterialTheme.typography.bodySmall, color = NookColors.Muted, modifier = Modifier.padding(16.dp, 2.dp, 16.dp, 8.dp))
            InfoRow("Version", viewModel.versionLabel)
            val checking = update is UpdateState.Checking
            Row(
                Modifier.fillMaxWidth().clickable(enabled = !checking, onClick = viewModel::checkForUpdates).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Check for updates", style = MaterialTheme.typography.titleMedium, color = NookColors.Text)
                    Text(statusText(update), style = MaterialTheme.typography.bodySmall, color = NookColors.Muted)
                }
                if (checking) CircularProgressIndicator(Modifier.size(20.dp), color = NookColors.Amber, strokeWidth = 2.dp)
            }
            InfoRow("Last checked", lastChecked?.let { formatTime(it) } ?: "Never")
        }
        UpdateCard(update, onUpdate = viewModel::startUpdate)

        SectionLabel("Devices & accounts")
        Card {
            fun status(brand: Brand) = statuses[brand] ?: SetupStatus.NOT_SET_UP
            ActionRow("Philips WiZ bulb", status(Brand.WIZ)) { onOpenSetup(SetupRoutes.WIZ) }
            ActionRow("TP-Link Tapo (geyser)", status(Brand.TAPO)) { onOpenSetup(SetupRoutes.TAPO) }
            ActionRow("Google TV", status(Brand.GOOGLE_TV)) { onOpenSetup(SetupRoutes.TV) }
            ActionRow("HomeMate (fan, TV backlight)", status(Brand.TUYA_IR)) { onOpenSetup(SetupRoutes.TUYA) }
            ActionRow("Run setup again", null, onRunSetup)
        }

        SectionLabel("Energy")
        Card {
            ActionRow("Electricity rate", "\u20B9${"%.2f".format(rate)} per unit") { editingRate = true }
            Text(
                "BESCOM domestic, FY 2026-27. Check your bill.",
                style = MaterialTheme.typography.bodySmall,
                color = NookColors.Muted,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            )
        }

        SectionLabel("Appearance")
        Card {
            Text("Night mode", style = MaterialTheme.typography.titleMedium, color = NookColors.Text, modifier = Modifier.padding(16.dp, 16.dp, 16.dp, 4.dp))
            Text(
                "Dimmer, warmer colours from 22:00 to 06:00.",
                style = MaterialTheme.typography.bodySmall, color = NookColors.Muted,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NightSetting.entries.forEach { option ->
                    val selected = option == nightSetting
                    Box(
                        Modifier.weight(1f).height(44.dp)
                            .background(if (selected) NookColors.Amber.copy(alpha = 0.2f) else NookColors.Raised, CircleShape)
                            .border(1.dp, if (selected) NookColors.Amber else NookColors.Hairline, CircleShape)
                            .clickable { viewModel.setNightSetting(option) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(option.label, style = MaterialTheme.typography.labelLarge, color = if (selected) NookColors.Amber else NookColors.Text)
                    }
                }
            }
        }

        SectionLabel("Debug")
        Card {
            ActionRow("Copy debug log", "${log.size} lines") { copyLog(context, log) }
            ActionRow("Share debug log", null) { shareLog(context, log) }
            if (BuildConfig.DEBUG_TOOLS) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Use simulated devices", style = MaterialTheme.typography.titleMedium, color = NookColors.Text)
                        Text("Off talks to the real devices on Wi-Fi", style = MaterialTheme.typography.bodySmall, color = NookColors.Muted)
                    }
                    Switch(
                        checked = simulated,
                        onCheckedChange = viewModel::setUseSimulatedDevices,
                        colors = SwitchDefaults.colors(checkedTrackColor = NookColors.Amber, checkedThumbColor = NookColors.Ground),
                    )
                }
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Simulate unreachable device", style = MaterialTheme.typography.titleMedium, color = NookColors.Text)
                        Text("Makes the Bedside bulb stop answering", style = MaterialTheme.typography.bodySmall, color = NookColors.Muted)
                    }
                    Switch(
                        checked = unreachable,
                        onCheckedChange = viewModel::setSimulateUnreachable,
                        colors = SwitchDefaults.colors(checkedTrackColor = NookColors.Amber, checkedThumbColor = NookColors.Ground),
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    if (editingRate) {
        RateDialog(
            current = rate,
            onDismiss = { editingRate = false },
            onSave = { viewModel.setElectricityRate(it); editingRate = false },
        )
    }
}

@Composable
private fun RateDialog(current: Double, onDismiss: () -> Unit, onSave: (Double) -> Unit) {
    var text by remember { mutableStateOf("%.2f".format(current)) }
    val parsed = text.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NookColors.Surface,
        title = { Text("Electricity rate", color = NookColors.Text) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("\u20B9 per unit (kWh)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
        },
        confirmButton = { TextButton(onClick = { parsed?.let(onSave) }, enabled = parsed != null) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}


@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(NookColors.Surface, TileShape).border(1.dp, NookColors.Hairline, TileShape)) {
        content()
    }
}

@Composable
private fun InfoRow(title: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = NookColors.Text, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = NookColors.Muted)
    }
}

@Composable
private fun ActionRow(title: String, detail: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = NookColors.Text, modifier = Modifier.weight(1f))
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = NookColors.Muted)
    }
}

private fun statusText(state: UpdateState): String = when (state) {
    UpdateState.Idle -> "Tap to check"
    UpdateState.Checking -> "Checking…"
    UpdateState.UpToDate -> "You're on the latest version"
    is UpdateState.CheckFailed -> state.message
    is UpdateState.Available -> "Update ${state.release.versionName} available"
    is UpdateState.Downloading -> "Downloading ${state.release.versionName}…"
    is UpdateState.NeedsInstallPermission -> "Waiting for install permission"
    is UpdateState.Installing -> "Installing ${state.release.versionName}…"
    is UpdateState.InstallFailed -> "Update failed: ${state.message}"
}

private fun formatTime(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))

private fun copyLog(context: Context, log: DebugLog) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Nook debug log", log.text()))
    Toast.makeText(context, "Debug log copied", Toast.LENGTH_SHORT).show()
}

private fun shareLog(context: Context, log: DebugLog) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, "Nook debug log")
        .putExtra(Intent.EXTRA_TEXT, log.text().takeLast(SHARE_MAX_CHARS))
    context.startActivity(Intent.createChooser(send, "Share debug log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
