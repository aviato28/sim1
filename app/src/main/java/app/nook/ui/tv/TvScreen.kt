package app.nook.ui.tv

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nook.AppContainer
import app.nook.devices.Device
import app.nook.devices.driver.DeviceCommand
import app.nook.devices.driver.TvKey
import app.nook.devices.tv.DadbConnector
import app.nook.devices.tv.TvAdb
import app.nook.devices.tv.TvApp
import app.nook.devices.tv.TvAppList
import app.nook.devices.tv.TvApps
import app.nook.devices.driver.Brand
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import app.nook.ui.components.DetailScaffold
import app.nook.ui.components.InfoNote
import app.nook.ui.components.NookSlider
import app.nook.ui.components.StatusPill
import app.nook.ui.theme.NookColors
import kotlinx.coroutines.launch

private val Accent get() = NookColors.Tv

/** TV remote: power, Now playing, app shortcuts, D-pad, volume, keyboard. */
@Composable
fun TvScreen(deviceId: String, container: AppContainer, onBack: () -> Unit) {
    val devices by container.devices.devices.collectAsStateWithLifecycle()
    val tv = devices.filterIsInstance<Device.Tv>().firstOrNull { it.id == deviceId }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current.applicationContext
    var message by remember { mutableStateOf<String?>(null) }

    // Extra controls over the debugging port, only when linked in the TV setup; otherwise the plain remote is used.
    val adb = remember(container) { TvAdb(container.registry, DadbConnector.create(context, container.brandSecrets), container.log) }
    var config by remember { mutableStateOf<app.nook.devices.registry.ConfiguredDevice?>(null) }
    LaunchedEffect(container) { container.registry.observe(Brand.GOOGLE_TV).collect { config = it.firstOrNull() } }
    val linked = config?.let(TvAdb::isLinked) == true
    var apps by remember { mutableStateOf<List<TvApp>?>(null) }
    LaunchedEffect(linked, tv?.on) {
        apps = if (linked && tv?.on == true) runCatching { adb.apps() }.getOrNull() ?: apps else apps
    }
    val stored = TvAppList.decodeShortcuts(config?.extra?.get(TvAppList.EXTRA_SHORTCUTS))
    val shortcuts: List<TvApp>? = when {
        !linked -> null
        stored.isNotEmpty() -> stored
        else -> apps?.let(TvAppList::defaultShortcuts)?.takeIf { it.isNotEmpty() }
    }

    fun saveShortcuts(list: List<TvApp>) {
        scope.launch {
            val cfg = container.registry.all().firstOrNull { it.id == deviceId } ?: return@launch
            container.registry.upsert(cfg.copy(extra = cfg.extra + (TvAppList.EXTRA_SHORTCUTS to TvAppList.encodeShortcuts(list))))
        }
    }

    // Open the connection while the screen is in use (the driver closes it after a minute idle).
    LaunchedEffect(deviceId) { container.devices.refresh(deviceId) }

    fun run(command: DeviceCommand) {
        scope.launch {
            container.devices.execute(deviceId, command)
                .onSuccess { message = null }
                .onFailure { message = it.message ?: "Couldn't reach the TV" }
        }
    }

    fun learnPenumbra(packageName: String) {
        scope.launch {
            val cfg = container.registry.all().firstOrNull { it.id == deviceId } ?: return@launch
            container.registry.upsert(cfg.copy(extra = cfg.extra + (TvApps.EXTRA_PENUMBRA_PACKAGE to packageName)))
            message = null
        }
    }

    TvContent(
        tv = tv,
        message = message,
        onCommand = ::run,
        onLearnPenumbra = ::learnPenumbra,
        onBack = onBack,
        apps = apps,
        shortcuts = shortcuts,
        onSaveShortcuts = ::saveShortcuts,
    )
}

@Composable
internal fun TvContent(
    tv: Device.Tv?,
    message: String?,
    onCommand: (DeviceCommand) -> Unit,
    onLearnPenumbra: (String) -> Unit,
    onBack: () -> Unit,
    /** The TV's launchable apps (null until the debugging port is linked and has answered). */
    apps: List<TvApp>? = null,
    /** The user's chosen shortcuts, or null to show the built-in three. */
    shortcuts: List<TvApp>? = null,
    onSaveShortcuts: (List<TvApp>) -> Unit = {},
) {
    val haptic = LocalHapticFeedback.current
    var typing by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }

    fun tick(command: DeviceCommand) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onCommand(command)
    }

    fun key(key: TvKey) = tick(DeviceCommand.TvKey(key))

    DetailScaffold("TV", "TCL Google TV", onBack, Accent) {
        Box(Modifier.weight(1f, fill = true).fillMaxWidth().padding(top = 4.dp)) {
            StatusPill(statusText(tv))
        }
        if (tv == null) {
            InfoNote("No TV paired yet. Open Settings, then Google TV, to pair it.")
            return@DetailScaffold
        }
        Column(
            Modifier.verticalScrollIfNeeded(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (message != null) InfoNote(message)
            if (typing) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Type on the TV") },
                    placeholder = { Text("Type with your phone keyboard") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        if (text.isNotEmpty()) {
                            tick(DeviceCommand.TvText(text))
                            text = ""
                        }
                    }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = NookColors.Text,
                        unfocusedTextColor = NookColors.Text,
                        focusedBorderColor = Accent,
                        unfocusedBorderColor = NookColors.Hairline,
                        focusedLabelColor = Accent,
                        unfocusedLabelColor = NookColors.Muted,
                        cursorColor = Accent,
                    ),
                )
            }
            if (shortcuts != null) {
                ChosenShortcuts(tv, shortcuts, apps, onLaunch = { tick(DeviceCommand.TvLaunchApp(it)) }, onSave = onSaveShortcuts)
            } else {
                AppShortcuts(tv, onLaunch = { tick(DeviceCommand.TvLaunchApp(it)) }, onLearnPenumbra = onLearnPenumbra)
            }
            DPad(::key)
            VolumeRow(tv, onVolume = { tick(DeviceCommand.TvVolume(it)) }, onKey = ::key)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RemoteButton(Icons.Outlined.PowerSettingsNew, "Power", "Power", { tick(DeviceCommand.SetPower(!tv.on)) }, Modifier.weight(1f), selected = tv.on)
                RemoteButton(Icons.Outlined.Home, "Home", "Home", { key(TvKey.HOME) }, Modifier.weight(1f))
                RemoteButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", "Back", { key(TvKey.BACK) }, Modifier.weight(1f))
                RemoteButton(Icons.Outlined.PlayArrow, "Play/pause", "Play", { key(TvKey.PLAY_PAUSE) }, Modifier.weight(1f))
                RemoteButton(Icons.Outlined.Keyboard, "Keyboard", "Type", { typing = !typing }, Modifier.weight(1f), selected = typing)
            }
        }
    }
}

@Composable
private fun Modifier.verticalScrollIfNeeded(): Modifier = this.verticalScroll(rememberScrollState())

private fun statusText(tv: Device.Tv?): String = when {
    tv == null -> "Not paired"
    !tv.on -> "Off"
    tv.nowPlayingTitle != null -> listOfNotNull(tv.nowPlayingTitle, tv.currentApp).joinToString(" · ") + if (tv.playing == false) " (paused)" else ""
    tv.currentApp != null -> "On · ${tv.currentApp}"
    else -> "On"
}

/** Shortcuts the user picked from the TV's own app list (needs the debugging port), plus "Edit shortcuts". */
@Composable
private fun ChosenShortcuts(tv: Device.Tv, shortcuts: List<TvApp>, apps: List<TvApp>?, onLaunch: (String) -> Unit, onSave: (List<TvApp>) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            shortcuts.take(MAX_SHORTCUTS).forEach { app ->
                AppChip(
                    app.label.take(2).replaceFirstChar(Char::uppercaseChar),
                    app.label,
                    tv.on && tv.currentAppPackage == app.packageName,
                    { onLaunch(app.packageName) },
                    Modifier.weight(1f),
                )
            }
        }
        Text(
            "Edit shortcuts",
            style = MaterialTheme.typography.labelMedium,
            color = if (apps != null) Accent else NookColors.Muted,
            modifier = Modifier.fillMaxWidth()
                .semantics { contentDescription = "Edit shortcuts" }
                .clickable(enabled = apps != null, role = Role.Button) { editing = true }
                .padding(vertical = 6.dp),
        )
    }
    if (editing && apps != null) ShortcutPicker(apps, shortcuts, onDismiss = { editing = false }, onSave = { editing = false; onSave(it) })
}

private const val MAX_SHORTCUTS = 4

@Composable
private fun ShortcutPicker(apps: List<TvApp>, current: List<TvApp>, onDismiss: () -> Unit, onSave: (List<TvApp>) -> Unit) {
    var chosen by remember { mutableStateOf(current.map { it.packageName }) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NookColors.Raised,
        title = { Text("Shortcuts (up to $MAX_SHORTCUTS)", color = NookColors.Text) },
        text = {
            LazyColumn {
                items(apps, key = { it.packageName }) { app ->
                    val on = app.packageName in chosen
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(role = Role.Checkbox) {
                                chosen = if (on) chosen - app.packageName else if (chosen.size < MAX_SHORTCUTS) chosen + app.packageName else chosen
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = on, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = Accent))
                        Text(app.label, color = NookColors.Text, modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton({ onSave(chosen.mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }) }) { Text("Save", color = Accent) }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel", color = NookColors.Muted) } },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppShortcuts(tv: Device.Tv, onLaunch: (String) -> Unit, onLearnPenumbra: (String) -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) {
            AppChip("P+", TvApps.PENUMBRA_NAME, tv.on && tv.currentApp == TvApps.PENUMBRA_NAME, { onLaunch(TvApps.PENUMBRA) }, onLongClick = { menuOpen = true })
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, containerColor = NookColors.Raised) {
                DropdownMenuItem(
                    text = { Text("Use the app that's open now", color = if (tv.currentAppPackage != null) NookColors.Text else NookColors.Muted) },
                    enabled = tv.currentAppPackage != null,
                    onClick = {
                        menuOpen = false
                        tv.currentAppPackage?.let(onLearnPenumbra)
                    },
                )
            }
        }
        AppChip("YT", "YouTube", tv.on && tv.currentApp == "YouTube", { onLaunch(TvApps.YOUTUBE) }, Modifier.weight(1f))
        AppChip("S", "Spotify", tv.on && tv.currentApp == "Spotify", { onLaunch(TvApps.SPOTIFY) }, Modifier.weight(1f))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppChip(badge: String, name: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.fillMaxWidth().heightIn(min = 64.dp)
            .background(if (selected) Accent.copy(alpha = 0.12f).compositeOver(NookColors.Surface) else NookColors.Surface, shape)
            .border(1.dp, if (selected) Accent else NookColors.Hairline, shape)
            .semantics { contentDescription = "Open $name" }
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(badge, style = MaterialTheme.typography.titleMedium, color = Accent)
        Text(name, style = MaterialTheme.typography.labelSmall, color = NookColors.Text)
    }
}

@Composable
private fun DPad(onKey: (TvKey) -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PadButton(Icons.Outlined.KeyboardArrowUp, "Up") { onKey(TvKey.UP) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            PadButton(Icons.Outlined.KeyboardArrowLeft, "Left") { onKey(TvKey.LEFT) }
            Box(
                Modifier.size(80.dp).background(NookColors.Raised, CircleShape).border(1.dp, NookColors.Hairline, CircleShape)
                    .semantics { contentDescription = "OK" }
                    .combinedClickableNoLong { onKey(TvKey.OK) },
                contentAlignment = Alignment.Center,
            ) { Text("OK", style = MaterialTheme.typography.titleMedium, color = NookColors.Text) }
            PadButton(Icons.Outlined.KeyboardArrowRight, "Right") { onKey(TvKey.RIGHT) }
        }
        PadButton(Icons.Outlined.KeyboardArrowDown, "Down") { onKey(TvKey.DOWN) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableNoLong(onClick: () -> Unit): Modifier =
    this.combinedClickable(role = Role.Button, onClick = onClick)

@Composable
private fun PadButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier.size(72.dp).background(Color.Transparent, CircleShape)
            .semantics { contentDescription = description }
            .combinedClickableNoLong(onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = NookColors.Text, modifier = Modifier.size(36.dp)) }
}

@Composable
private fun VolumeRow(tv: Device.Tv, onVolume: (Int) -> Unit, onKey: (TvKey) -> Unit) {
    val max = (tv.maxVolume ?: 100).coerceAtLeast(1)
    var dragging by remember { mutableFloatStateOf(-1f) }
    val shown = if (dragging >= 0f) dragging else (tv.volume ?: 0).toFloat()
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RemoteButton(Icons.Outlined.Remove, "Volume down", null, { onKey(TvKey.VOLUME_DOWN) }, Modifier.size(52.dp))
            NookSlider(
                label = "Volume",
                value = shown,
                onChange = { dragging = it },
                valueText = if (tv.muted == true) "Muted" else (tv.volume?.toString() ?: "-"),
                modifier = Modifier.weight(1f),
                valueRange = 0f..max.toFloat(),
                accent = Accent,
                onChangeFinished = {
                    onVolume(dragging.toInt())
                    dragging = -1f
                },
            )
            RemoteButton(Icons.Outlined.Add, "Volume up", null, { onKey(TvKey.VOLUME_UP) }, Modifier.size(52.dp))
            RemoteButton(Icons.AutoMirrored.Outlined.VolumeOff, "Mute", null, { onKey(TvKey.MUTE) }, Modifier.size(52.dp), selected = tv.muted == true)
        }
    }
}

@Composable
private fun RemoteButton(
    icon: ImageVector,
    description: String,
    label: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.heightIn(min = 52.dp)
            .background(if (selected) Accent.copy(alpha = 0.12f).compositeOver(NookColors.Surface) else NookColors.Surface, shape)
            .border(1.dp, if (selected) Accent else NookColors.Hairline, shape)
            .semantics { contentDescription = description }
            .combinedClickableNoLong(onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) Accent else NookColors.Text, modifier = Modifier.size(24.dp))
        if (label != null) Text(label, style = MaterialTheme.typography.labelSmall, color = NookColors.Muted)
    }
}
