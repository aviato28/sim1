package app.nook.ui.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.nook.AppContainer
import app.nook.devices.driver.Brand
import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.registry.ConfiguredDevice
import app.nook.devices.tv.DadbConnector
import app.nook.devices.tv.NsdTvDiscovery
import app.nook.devices.tv.TvAdb
import app.nook.devices.tv.PendingPairing
import app.nook.devices.tv.TvIdentityStore
import app.nook.devices.tv.TvService
import app.nook.devices.tv.TvSetup
import app.nook.ui.components.DetailScaffold
import app.nook.ui.components.InfoNote
import app.nook.ui.components.OutlineButton
import app.nook.ui.components.SectionLabel
import app.nook.ui.theme.NookColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class Step { Idle, Scanning, Connecting, Code, Finishing }

/** Pairs the TCL Google TV: find it on Wi-Fi, enter the code the TV shows, done. */
@Composable
fun TvSetupScreen(container: AppContainer, onBack: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val setup = remember(container) {
        TvSetup(TvIdentityStore(container.brandSecrets), container.registry, container.setupStatus, NsdTvDiscovery(context, container.network))
    }
    val scope = rememberCoroutineScope()
    val found = remember { mutableStateListOf<TvService>() }
    var step by remember { mutableStateOf(Step.Idle) }
    var paired by remember { mutableStateOf<ConfiguredDevice?>(null) }
    var selected by remember { mutableStateOf<TvService?>(null) }
    var pending by remember { mutableStateOf<PendingPairing?>(null) }
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(setup) { onDispose { pending?.cancel() } }

    LaunchedEffect(setup) { container.registry.observe(Brand.GOOGLE_TV).collect { paired = it.firstOrNull() } }

    LaunchedEffect(step == Step.Scanning) {
        if (step == Step.Scanning) {
            setup.discovery.scan().collect { list ->
                found.clear()
                found.addAll(list)
            }
        }
    }

    fun begin(service: TvService) {
        selected = service
        step = Step.Connecting
        error = null
        scope.launch {
            try {
                pending = setup.begin(service)
                code = ""
                step = Step.Code
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Couldn't start pairing."
                step = Step.Idle
            }
        }
    }

    fun finish() {
        val p = pending ?: return
        val service = selected ?: return
        step = Step.Finishing
        scope.launch {
            try {
                setup.finish(p, service, code)
                pending = null
                step = Step.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: FriendlyDeviceException) {
                error = e.message
                p.cancel()
                pending = null
                step = Step.Idle
            } catch (e: Exception) {
                error = "Pairing failed. Try again."
                p.cancel()
                pending = null
                step = Step.Idle
            }
        }
    }

    DetailScaffold("Google TV", "Setup", onBack, NookColors.Amber, backLabel = "Settings") {
        Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            error?.let { InfoNote(it) }
            val cfg = paired
            when {
                step == Step.Code || step == Step.Finishing -> {
                    InfoNote("Your TV is showing a 6-character code. Type it here.")
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it.filter { c -> c.isLetterOrDigit() }.take(6).uppercase() },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Code from the TV") },
                        singleLine = true,
                        enabled = step == Step.Code,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii),
                        colors = fieldColors(),
                    )
                    OutlineButton("Pair", ::finish, Modifier.fillMaxWidth(), color = NookColors.Amber)
                    OutlineButton(
                        "Cancel",
                        { pending?.cancel(); pending = null; step = Step.Idle },
                        Modifier.fillMaxWidth(),
                        color = NookColors.Muted,
                    )
                }
                step == Step.Connecting -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(22.dp), color = NookColors.Amber, strokeWidth = 2.dp)
                    Text("Contacting the TV...", color = NookColors.Muted, style = MaterialTheme.typography.bodyMedium)
                }
                step == Step.Scanning -> {
                    SectionLabel("TVs on this Wi-Fi")
                    if (found.isEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(Modifier.size(22.dp), color = NookColors.Amber, strokeWidth = 2.dp)
                            Text("Looking...", color = NookColors.Muted, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    found.forEach { service -> TvRow(service) { begin(service) } }
                    OutlineButton("Stop", { step = Step.Idle }, Modifier.fillMaxWidth(), color = NookColors.Muted)
                }
                cfg != null -> {
                    InfoNote("Paired. Nook can control ${cfg.name} while the app is open.")
                    OutlineButton("Pair again", { found.clear(); step = Step.Scanning }, Modifier.fillMaxWidth(), color = NookColors.Amber)
                    OutlineButton("Forget TV", { scope.launch { setup.forget() } }, Modifier.fillMaxWidth(), color = NookColors.Led)
                    ExtraControls(container, cfg)
                }
                else -> {
                    InfoNote("Turn the TV on and keep your phone on the same Wi-Fi. The TV will show a code to type here.")
                    OutlineButton("Find TV", { found.clear(); step = Step.Scanning }, Modifier.fillMaxWidth(), color = NookColors.Amber)
                }
            }
        }
    }
}

@Composable
private fun TvRow(service: TvService, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().background(NookColors.Surface, shape).border(1.dp, NookColors.Hairline, shape)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(service.name, style = MaterialTheme.typography.titleMedium, color = NookColors.Text, modifier = Modifier.padding(end = 8.dp))
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = NookColors.Text,
    unfocusedTextColor = NookColors.Text,
    focusedBorderColor = NookColors.Amber,
    unfocusedBorderColor = NookColors.Hairline,
    focusedLabelColor = NookColors.Amber,
    unfocusedLabelColor = NookColors.Muted,
    cursorColor = NookColors.Amber,
)

/** "Extra controls (debugging port)": exact off, app list, real Now playing and typing, over the TV's own debugging port. */
@Composable
private fun ExtraControls(container: AppContainer, cfg: ConfiguredDevice) {
    val context = LocalContext.current.applicationContext
    val adb = remember(container) { TvAdb(container.registry, DadbConnector.create(context, container.brandSecrets), container.log) }
    val scope = rememberCoroutineScope()
    val linked = TvAdb.isLinked(cfg)
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    SectionLabel("Extra controls (debugging port)")
    InfoNote(
        "Lets Nook turn the TV off exactly, list and open its apps, show what is playing and type faster. " +
            "It needs USB debugging on the TV (Developer options); it is already on if you use Afterglow. " +
            "Anyone on your Wi-Fi can ask to connect, but the TV must allow each device.",
    )
    error?.let { InfoNote(it) }
    when {
        busy -> {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(22.dp), color = NookColors.Amber, strokeWidth = 2.dp)
                Text(
                    "Look at the TV: tick \"Always allow\" and press Allow. Waiting up to 30 seconds...",
                    color = NookColors.Muted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        linked -> {
            Text("Linked. Extra controls are on.", color = NookColors.Text, style = MaterialTheme.typography.bodyMedium)
            OutlineButton("Unlink", { scope.launch { adb.unlink(); error = null } }, Modifier.fillMaxWidth(), color = NookColors.Led)
        }
        else -> {
            Text("Not linked.", color = NookColors.Muted, style = MaterialTheme.typography.bodyMedium)
            OutlineButton(
                "Link",
                {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            adb.link()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = TvAdb.friendly(e)
                        } finally {
                            busy = false
                        }
                    }
                },
                Modifier.fillMaxWidth(),
                color = NookColors.Amber,
            )
        }
    }
}
