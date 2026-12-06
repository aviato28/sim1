package app.nook.ui.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.nook.AppContainer
import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.tuya.FanMapping
import app.nook.devices.tuya.IrKey
import app.nook.devices.tuya.LightsMapping
import app.nook.devices.tuya.TuyaApiException
import app.nook.devices.tuya.TuyaCredentials
import app.nook.devices.tuya.TuyaIrApi
import app.nook.devices.tuya.TuyaKeySuggest
import app.nook.devices.tuya.TuyaRegion
import app.nook.devices.tuya.TuyaRemote
import app.nook.devices.tuya.TuyaService
import app.nook.devices.tuya.TvMapping
import app.nook.ui.components.DetailScaffold
import app.nook.ui.components.InfoNote
import app.nook.ui.components.OutlineButton
import app.nook.ui.components.SectionLabel
import app.nook.ui.theme.NookColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.IOException

/** Plain-words setup guide shown at the top of the screen. */
val TUYA_GUIDE_STEPS = listOf(
    "The HomeMate app can't link to a Tuya project, so Nook uses the Smart Life app instead. Add the blaster to Smart Life (remove it from HomeMate first if it won't pair).",
    "In Smart Life, make these remotes by learning the buttons (DIY): \"Fan\" with Power, Speed 1, Speed 2, Speed 3; \"TV backlight\" with On and Off; \"TV\" with Power. Nook picks them up by these names.",
    "Create a free account at iot.tuya.com and sign in.",
    "Cloud \u2192 Development \u2192 Create Cloud Project. Industry: Smart Home. Development method: Smart Home. Data center: India (pick the same one below).",
    "In the project's Overview tab, copy the Access ID (Client ID) and Access Secret (Client Secret).",
    "Open the project's Service API tab and subscribe to \"IoT Core\" and \"IR Control Hub Open Service\" (both have a free trial; Tuya asks you to renew the trial every few months).",
    "Devices tab \u2192 Link App Account \u2192 Add App Account, then scan the QR code with the Smart Life app (Me \u2192 scan icon, top right). Scan it promptly, the code expires.",
    "Enter the Access ID and Secret below and tap Connect.",
)

private class Role(slots: Int) {
    var remote by mutableStateOf<TuyaRemote?>(null)
    var keys by mutableStateOf<List<IrKey>>(emptyList())
    var loading by mutableStateOf(false)
    val picks = mutableStateListOf<String?>().apply { repeat(slots) { add(null) } }
}

@Composable
fun TuyaSetupScreen(container: AppContainer, onBack: () -> Unit) {
    val service = remember {
        TuyaService.create(container.registry, container.brandSecrets, container.setupStatus, container.log, container.http)
    }
    val scope = rememberCoroutineScope()

    var accessId by remember { mutableStateOf("") }
    var accessSecret by remember { mutableStateOf("") }
    var uid by remember { mutableStateOf("") }
    var region by remember { mutableStateOf(TuyaRegion.INDIA) }
    var connected by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var remotes by remember { mutableStateOf<List<TuyaRemote>>(emptyList()) }
    var hubCount by remember { mutableStateOf(0) }
    var api by remember { mutableStateOf<TuyaIrApi?>(null) }

    val fan = remember { Role(2) }
    val lights = remember { Role(2) }
    val tv = remember { Role(1) }

    fun fail(e: Exception) {
        error = when (e) {
            is FriendlyDeviceException, is TuyaApiException -> e.message
            is IOException -> "Couldn't reach the Tuya cloud. Check your internet connection."
            else -> {
                container.log.log("tuya", "setup failed: ${e::class.simpleName}")
                "Something went wrong (${e::class.simpleName}). Try again; if it keeps happening, send the debug log from Settings."
            }
        }
    }

    suspend fun loadKeys(role: Role, remote: TuyaRemote, preset: List<String?>?, suggest: (List<IrKey>) -> List<String?>) {
        val a = api ?: return
        role.remote = remote
        role.loading = true
        try {
            val keys = a.keys(remote.hubId, remote.remoteId)
            role.keys = keys
            val picks = preset ?: suggest(keys)
            role.picks.clear()
            role.picks.addAll(picks)
        } finally {
            role.loading = false
        }
    }

    fun select(role: Role, remote: TuyaRemote, preset: List<String?>?, suggest: (List<IrKey>) -> List<String?>) {
        scope.launch {
            error = null
            try {
                loadKeys(role, remote, preset, suggest)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    val suggestFan = { keys: List<IrKey> ->
        listOf(TuyaKeySuggest.power(keys)?.token) + TuyaKeySuggest.speeds(keys).map { it.token }.ifEmpty { listOf(null) }
    }
    val suggestLights = { keys: List<IrKey> -> listOf(TuyaKeySuggest.on(keys)?.token, TuyaKeySuggest.off(keys)?.token) }
    val suggestTv = { keys: List<IrKey> -> listOf(TuyaKeySuggest.power(keys)?.token) }

    /** Lists every blaster's remotes and re-selects what was saved. */
    suspend fun loadRemotes(a: TuyaIrApi) {
        val hubs = a.hubs()
        hubCount = hubs.size
        remotes = hubs.flatMap { h -> a.remotes(h.id).map { it.copy(name = it.name.ifBlank { h.name }) } }
        api = a
        fun saved(role: Role, hub: String?, remote: String?, preset: List<String?>?, suggest: (List<IrKey>) -> List<String?>) {
            val r = remotes.firstOrNull { it.hubId == hub && it.remoteId == remote } ?: return
            select(role, r, preset, suggest)
        }
        service.fanMapping()?.let { m -> saved(fan, m.hubId, m.remoteId, listOf(m.power) + m.speeds, suggestFan) }
        service.lightsMapping()?.let { m -> saved(lights, m.hubId, m.remoteId, listOf(m.on, m.off), suggestLights) }
        service.tvMapping()?.let { m -> saved(tv, m.hubId, m.remoteId, listOf(m.power), suggestTv) }
        // Nothing saved yet: pick remotes named "Fan", "TV backlight", "TV" automatically.
        if (service.fanMapping() == null) TuyaKeySuggest.remoteFor("fan", remotes)?.let { select(fan, it, null, suggestFan) }
        if (service.lightsMapping() == null) TuyaKeySuggest.remoteFor("backlight", remotes)?.let { select(lights, it, null, suggestLights) }
        if (service.tvMapping() == null) TuyaKeySuggest.remoteFor("tv", remotes)?.let { select(tv, it, null, suggestTv) }
    }

    fun connect(creds: TuyaCredentials, save: Boolean) {
        busy = true
        error = null
        scope.launch {
            try {
                val a = service.apiFor(creds)
                loadRemotes(a)
                if (save) service.saveCredentials(creds)
                connected = true
                accessSecret = ""
                service.updateStatus()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) {
        val saved = service.credentials()
        if (saved != null) {
            accessId = saved.accessId
            uid = saved.uid
            region = saved.region
            connect(saved, save = false)
        }
    }

    fun test(role: Role, token: String?) {
        val a = api ?: return
        val remote = role.remote ?: return
        val key = role.keys.firstOrNull { token != null && it.matches(token) } ?: return
        scope.launch {
            message = null
            error = null
            try {
                a.sendKey(remote.hubId, remote.remoteId, key)
                message = "Sent \"${key.label}\""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    fun saved(text: String) {
        message = text
        error = null
    }

    DetailScaffold("HomeMate", "Fan, TV backlight, TV power", onBack, NookColors.Amber, backLabel = "Settings") {
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            InfoNote(
                "Nook sends the IR buttons through the Tuya cloud, so it works away from home too. " +
                    "The keys stay on this phone, encrypted.",
            )
            GuideCard()

            if (!connected) {
                SetupField("Access ID", accessId, { accessId = it }, KeyboardType.Ascii, enabled = !busy)
                SetupField("Access Secret", accessSecret, { accessSecret = it }, KeyboardType.Password, enabled = !busy, secret = true)
                SetupField("App account UID (optional)", uid, { uid = it }, KeyboardType.Ascii, enabled = !busy)
                Text("Data center", style = MaterialTheme.typography.labelLarge, color = NookColors.Muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TuyaRegion.entries.forEach { r ->
                        Chip(r.label, selected = r == region) { if (!busy) region = r }
                    }
                }
                SetupButton(if (busy) "Connecting…" else "Connect", enabled = !busy && accessId.isNotBlank() && accessSecret.isNotBlank()) {
                    connect(TuyaCredentials(accessId.trim(), accessSecret.trim(), region, uid.trim()), save = true)
                }
            } else {
                Text(
                    "Connected · $hubCount blaster${if (hubCount == 1) "" else "s"}, ${remotes.size} remote${if (remotes.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.titleMedium, color = NookColors.Text,
                )
                OutlineButton(
                    if (busy) "Loading…" else "Reload remotes",
                    onClick = { scope.launch { service.credentials()?.let { connect(it, save = false) } } },
                    modifier = Modifier.fillMaxWidth(),
                    color = NookColors.Amber,
                )
            }

            if (busy) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = NookColors.Amber, strokeWidth = 2.dp)
                    Text("Asking Tuya…", style = MaterialTheme.typography.bodyMedium, color = NookColors.Muted)
                }
            }
            error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = NookColors.Led) }
            message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = NookColors.Amber) }

            if (connected) {
                if (remotes.isEmpty()) {
                    Text(
                        "No remotes found. Check the account is linked in the Tuya project (Devices tab) and the blaster has remotes in the app.",
                        style = MaterialTheme.typography.bodyMedium, color = NookColors.Muted,
                    )
                }

                SectionLabel("Fan")
                RolePicker(fan, remotes) { select(fan, it, null, suggestFan) }
                if (fan.remote != null) {
                    KeySlot("Power (toggle)", fan.keys, fan.picks.getOrNull(0), { fan.picks[0] = it }, { test(fan, fan.picks.getOrNull(0)) })
                    for (i in 1 until fan.picks.size) {
                        KeySlot("Speed $i", fan.keys, fan.picks[i], { fan.picks[i] = it }, { test(fan, fan.picks[i]) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { fan.picks.add(null) }, enabled = fan.picks.size < 10) { Text("Add speed", color = NookColors.Amber) }
                        TextButton(onClick = { fan.picks.removeAt(fan.picks.lastIndex) }, enabled = fan.picks.size > 2) { Text("Remove last", color = NookColors.Muted) }
                    }
                    val ready = fan.picks.all { it != null }
                    SetupButton("Save fan", enabled = ready) {
                        val r = fan.remote ?: return@SetupButton
                        scope.launch {
                            service.saveFan(FanMapping(r.hubId, r.remoteId, fan.picks[0]!!, fan.picks.drop(1).map { it!! }))
                            saved("Fan saved")
                        }
                    }
                }

                SectionLabel("TV backlight")
                RolePicker(lights, remotes) { select(lights, it, null, suggestLights) }
                if (lights.remote != null) {
                    KeySlot("On", lights.keys, lights.picks.getOrNull(0), { lights.picks[0] = it }, { test(lights, lights.picks.getOrNull(0)) })
                    KeySlot("Off", lights.keys, lights.picks.getOrNull(1), { lights.picks[1] = it }, { test(lights, lights.picks.getOrNull(1)) })
                    SetupButton("Save TV backlight", enabled = lights.picks.all { it != null }) {
                        val r = lights.remote ?: return@SetupButton
                        scope.launch {
                            service.saveLights(LightsMapping(r.hubId, r.remoteId, lights.picks[0]!!, lights.picks[1]!!))
                            saved("TV backlight saved")
                        }
                    }
                }

                SectionLabel("TV power")
                RolePicker(tv, remotes) { select(tv, it, null, suggestTv) }
                if (tv.remote != null) {
                    KeySlot("Power (toggle)", tv.keys, tv.picks.getOrNull(0), { tv.picks[0] = it }, { test(tv, tv.picks.getOrNull(0)) })
                    SetupButton("Save TV power", enabled = tv.picks.all { it != null }) {
                        val r = tv.remote ?: return@SetupButton
                        scope.launch {
                            service.saveTv(TvMapping(r.hubId, r.remoteId, tv.picks[0]!!))
                            saved("TV power saved")
                        }
                    }
                }

                OutlineButton(
                    "Disconnect",
                    onClick = {
                        scope.launch {
                            service.disconnect()
                            connected = false
                            api = null
                            remotes = emptyList()
                            listOf(fan, lights, tv).forEach { r -> r.remote = null; r.keys = emptyList(); r.picks.indices.forEach { r.picks[it] = null } }
                            accessId = ""
                            uid = ""
                            error = null
                            message = null
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    color = NookColors.Led,
                )
            }
        }
    }
}

@Composable
private fun GuideCard() {
    Column(
        Modifier.fillMaxWidth().background(NookColors.Surface, RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("How to set this up", style = MaterialTheme.typography.titleMedium, color = NookColors.Text)
        TUYA_GUIDE_STEPS.forEachIndexed { i, step ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${i + 1}.", style = MaterialTheme.typography.bodyMedium, color = NookColors.Amber)
                Text(step, style = MaterialTheme.typography.bodyMedium, color = NookColors.Muted)
            }
        }
    }
}

@Composable
private fun RolePicker(role: Role, remotes: List<TuyaRemote>, onPick: (TuyaRemote) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        PickerBox(
            label = "Remote",
            value = role.remote?.name ?: "Choose a remote",
            loading = role.loading,
            onClick = { open = true },
        )
        DropdownMenu(open, { open = false }, containerColor = NookColors.Surface) {
            remotes.forEach { r ->
                DropdownMenuItem(
                    text = { Text(r.name.ifBlank { "Remote" }, color = NookColors.Text) },
                    onClick = { open = false; onPick(r) },
                )
            }
        }
    }
}

@Composable
private fun KeySlot(label: String, keys: List<IrKey>, selected: String?, onSelect: (String?) -> Unit, onTest: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) {
            val shown = keys.firstOrNull { selected != null && it.matches(selected) }?.label ?: selected ?: "Choose a button"
            PickerBox(label, shown, false) { open = true }
            DropdownMenu(open, { open = false }, containerColor = NookColors.Surface) {
                keys.forEach { k ->
                    DropdownMenuItem(
                        text = { Text(k.label, color = NookColors.Text) },
                        onClick = { open = false; onSelect(k.token) },
                    )
                }
            }
        }
        TextButton(onClick = onTest, enabled = selected != null) { Text("Test", color = NookColors.Amber) }
    }
}

@Composable
private fun PickerBox(label: String, value: String, loading: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(NookColors.Surface, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = NookColors.Muted)
        Text(if (loading) "Loading…" else value, style = MaterialTheme.typography.titleMedium, color = NookColors.Text)
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) NookColors.Ground else NookColors.Text,
        modifier = Modifier
            .background(if (selected) NookColors.Amber else NookColors.Surface, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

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
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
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
