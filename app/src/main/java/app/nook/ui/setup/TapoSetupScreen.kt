package app.nook.ui.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nook.AppContainer
import app.nook.devices.driver.Brand
import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.registry.ConfiguredDevice
import app.nook.devices.tapo.FoundPlug
import app.nook.devices.tapo.TapoAuthException
import app.nook.devices.tapo.TapoCredentials
import app.nook.devices.tapo.TapoMath
import app.nook.devices.tapo.TapoService
import app.nook.ui.components.DetailScaffold
import app.nook.ui.components.InfoNote
import app.nook.ui.components.OutlineButton
import app.nook.ui.components.SectionLabel
import app.nook.ui.theme.NookColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun TapoSetupScreen(container: AppContainer, onBack: () -> Unit) {
    val service = remember {
        TapoService.create(container.registry, container.brandSecrets, container.setupStatus, container.log, container.http, container.network)
    }
    val scope = rememberCoroutineScope()
    val added by container.registry.observe(Brand.TAPO).collectAsStateWithLifecycle(emptyList())

    var signedIn by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<List<FoundPlug>?>(null) }
    var naming by remember { mutableStateOf<Naming?>(null) }

    LaunchedEffect(Unit) { signedIn = service.credentials() != null }

    fun scan(creds: TapoCredentials, save: Boolean) {
        busy = true
        error = null
        scope.launch {
            try {
                val plugs = service.discover(creds)
                if (save) service.saveCredentials(creds.username, creds.password)
                signedIn = true
                password = ""
                // Known plugs: just refresh their address.
                plugs.forEach { p ->
                    container.registry.findByHardwareId(p.mac, Brand.TAPO)?.let { service.add(p, it.name) }
                }
                found = plugs
                service.updateStatus()
            } catch (e: CancellationException) {
                throw e
            } catch (e: TapoAuthException) {
                error = e.message
            } catch (e: FriendlyDeviceException) {
                error = e.message
            } catch (e: Exception) {
                container.log.log("tapo", "setup failed: ${e::class.simpleName}: ${e.message}")
                error = "Something went wrong (${e::class.simpleName}). Try again; if it keeps happening, send the debug log from Settings."
            } finally {
                busy = false
            }
        }
    }

    DetailScaffold("Tapo geyser plug", "Setup", onBack, NookColors.Amber, backLabel = "Settings") {
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            InfoNote("Sign in with the TP-Link account from the Tapo app. It stays on this phone, encrypted, and is only used to talk to your plug on your Wi-Fi.")

            if (!signedIn) {
                SetupField("TP-Link email", email, { email = it }, KeyboardType.Email, enabled = !busy)
                SetupField("Password", password, { password = it }, KeyboardType.Password, enabled = !busy, secret = true)
                SetupButton(if (busy) "Looking…" else "Sign in & find plugs", enabled = !busy && email.isNotBlank() && password.isNotEmpty()) {
                    scan(TapoCredentials(email.trim(), password), save = true)
                }
            } else {
                OutlineButton(
                    if (busy) "Looking…" else "Find plugs again",
                    onClick = {
                        if (!busy) scope.launch { service.credentials()?.let { scan(it, save = false) } }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    color = NookColors.Amber,
                )
            }

            if (busy) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = NookColors.Amber, strokeWidth = 2.dp)
                    Text("Looking for plugs on your Wi-Fi…", style = MaterialTheme.typography.bodyMedium, color = NookColors.Muted)
                }
            }
            error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = NookColors.Led) }

            if (added.isNotEmpty()) {
                SectionLabel("Your plugs")
                added.forEach { d ->
                    PlugRow(d.name, "Tap to rename") { naming = Naming(null, d, d.name) }
                }
            }

            val newOnes = found.orEmpty().filter { p -> added.none { TapoMath.normalizeMac(it.hardwareId) == TapoMath.normalizeMac(p.mac) } }
            if (found != null) {
                SectionLabel("Found on your Wi-Fi")
                if (newOnes.isEmpty()) {
                    Text(
                        if (added.isEmpty()) "No plugs found. Make sure the plug is on. If your phone and the plug are on different Wi-Fi networks (for example a separate 2.4 GHz or guest network), they must be on the same home network."
                        else "No new plugs found.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = NookColors.Muted,
                    )
                }
                newOnes.forEach { p ->
                    PlugRow(p.nickname.ifBlank { p.model }, "${p.model} · tap to add") {
                        naming = Naming(p, null, if (added.isEmpty()) TapoService.DEFAULT_NAME else p.nickname.ifBlank { p.model })
                    }
                }
            }

            if (signedIn) {
                OutlineButton(
                    "Sign out",
                    onClick = {
                        scope.launch {
                            service.signOut()
                            signedIn = false
                            found = null
                            error = null
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    color = NookColors.Led,
                )
            }
        }
    }

    naming?.let { n ->
        var text by remember(n) { mutableStateOf(n.name) }
        AlertDialog(
            onDismissRequest = { naming = null },
            containerColor = NookColors.Surface,
            title = { Text(if (n.existing != null) "Rename plug" else "Add plug", color = NookColors.Text) },
            text = { SetupField("Name", text, { text = it }, KeyboardType.Text, enabled = true) },
            confirmButton = {
                TextButton(onClick = {
                    naming = null
                    scope.launch {
                        when {
                            n.found != null -> service.add(n.found, text)
                            n.existing != null -> {
                                container.registry.upsert(n.existing.copy(name = text.trim().ifEmpty { n.existing.name }))
                            }
                        }
                    }
                }) { Text(if (n.existing != null) "Save" else "Add", color = NookColors.Amber) }
            },
            dismissButton = {
                TextButton(onClick = { naming = null }) { Text("Cancel", color = NookColors.Muted) }
            },
        )
    }
}

private class Naming(val found: FoundPlug?, val existing: ConfiguredDevice?, val name: String)

@Composable
private fun SetupField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    keyboard: KeyboardType,
    enabled: Boolean,
    secret: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = NookColors.Text,
            unfocusedTextColor = NookColors.Text,
            disabledTextColor = NookColors.Muted,
            focusedBorderColor = NookColors.Amber,
            unfocusedBorderColor = NookColors.Hairline,
            focusedLabelColor = NookColors.Amber,
            unfocusedLabelColor = NookColors.Muted,
            cursorColor = NookColors.Amber,
        ),
    )
}

@Composable
private fun SetupButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(26.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = NookColors.Amber,
            contentColor = NookColors.Ground,
            disabledContainerColor = NookColors.Raised,
            disabledContentColor = NookColors.Muted,
        ),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
private fun PlugRow(title: String, caption: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(NookColors.Surface, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = NookColors.Text)
        Text(caption, style = MaterialTheme.typography.bodySmall, color = NookColors.Muted)
    }
}
