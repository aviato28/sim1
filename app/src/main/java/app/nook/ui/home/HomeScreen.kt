package app.nook.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Power
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nook.devices.Device
import app.nook.devices.glows
import app.nook.ui.components.DashedTile
import app.nook.ui.components.DeviceTile
import app.nook.ui.components.NookIconButton
import app.nook.ui.components.OutlineButton
import app.nook.ui.components.SceneChip
import app.nook.ui.components.SectionLabel
import app.nook.scenes.SceneKind
import app.nook.ui.components.UpdateCard
import app.nook.ui.theme.NookColors
import app.nook.ui.theme.WordmarkStyle
import kotlinx.coroutines.withTimeoutOrNull

private const val UNDO_WINDOW_MILLIS = 8_000L
private const val UNREACHABLE_STATUS = "Couldn't reach"

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenSettings: () -> Unit,
    onOpenDevice: (Device) -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val update by viewModel.updateState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            when (message) {
                is HomeMessage.Info -> {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar(message.text, duration = SnackbarDuration.Short)
                }
                is HomeMessage.SceneDone -> {
                    snackbar.currentSnackbarData?.dismiss()
                    if (message.canUndo) {
                        val result = withTimeoutOrNull(UNDO_WINDOW_MILLIS) {
                            snackbar.showSnackbar(message.text, actionLabel = "Undo", duration = SnackbarDuration.Indefinite)
                        }
                        if (result == SnackbarResult.ActionPerformed) viewModel.onUndoScene()
                    } else {
                        snackbar.showSnackbar(message.text, duration = SnackbarDuration.Long)
                    }
                }
            }
        }
    }

    Scaffold(
        containerColor = NookColors.Ground,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) { Header(onOpenSettings) }
                if (state.offWifi) {
                    item(span = { GridItemSpan(maxLineSpan) }) { OffWifiBanner() }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    UpdateCard(update, onUpdate = viewModel::onUpdateClick)
                }
                items(state.tiles, key = { it.device.id }) { tile ->
                    val look = tile.device.look()
                    DeviceTile(
                        icon = look.icon,
                        tint = look.tint,
                        name = tile.device.name,
                        status = if (tile.justSent) "Sent" else if (!tile.device.reachable) UNREACHABLE_STATUS else tile.device.status(),
                        on = tile.device.glows && tile.device.reachable,
                        reachable = tile.device.reachable,
                        badge = if (look.infrared) "IR" else null,
                        onClick = { viewModel.onTileClick(tile.device.id) },
                        onDetails = if (tile.device.hasDetails()) ({ onOpenDevice(tile.device) }) else null,
                        detailsLabel = "${tile.device.name} details",
                    )
                }
                item {
                    DashedTile(Icons.Outlined.Add, "Add device", onClick = { viewModel.onComingSoon("Adding devices is") })
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        SectionLabel("Scenes")
                        Row {
                            SceneChip(
                                icon = Icons.Outlined.Movie,
                                label = "Movie",
                                hint = when {
                                    state.runningScene == SceneKind.MOVIE -> "Starting\u2026"
                                    state.movieActive -> "On"
                                    else -> "Bulb \u00b7 LEDs \u00b7 TV"
                                },
                                active = state.movieActive,
                                busy = state.runningScene != null,
                                onClick = viewModel::onMovie,
                            )
                        }
                    }
                }
            }
            OutlineButton(
                text = "All off",
                icon = Icons.Outlined.PowerSettingsNew,
                onClick = viewModel::onAllOff,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun Header(onOpenSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Nook", style = WordmarkStyle)
            Text("Bedroom", style = MaterialTheme.typography.headlineLarge, color = NookColors.Text)
        }
        NookIconButton(Icons.Outlined.Settings, "Settings", onOpenSettings)
    }
}

/** Slim notice shown while the phone isn't on Wi-Fi. */
@Composable
private fun OffWifiBanner() {
    Row(
        Modifier.fillMaxWidth().background(NookColors.Surface, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.WifiOff, contentDescription = null, tint = NookColors.Amber, modifier = Modifier.size(18.dp))
        Text(
            "Not on home Wi-Fi \u2014 local devices unavailable",
            style = MaterialTheme.typography.bodySmall,
            color = NookColors.Muted,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}

private fun Device.hasDetails() = this is Device.Bulb || this is Device.Plug || this is Device.Tv

private class TileLook(val icon: ImageVector, val tint: Color, val infrared: Boolean = false)

private fun Device.look() = when (this) {
    is Device.Bulb -> TileLook(Icons.Outlined.Lightbulb, NookColors.Bulb)
    is Device.Plug -> TileLook(Icons.Outlined.Power, NookColors.Plug)
    is Device.Tv -> TileLook(Icons.Outlined.Tv, NookColors.Tv)
    is Device.IrFan -> TileLook(Icons.Outlined.Air, NookColors.Fan, infrared = true)
    is Device.IrLights -> TileLook(Icons.Outlined.LightMode, NookColors.Led, infrared = true)
}

private fun Device.status(): String = when (this) {
    is Device.Bulb -> if (on) "On · $brightness%" else "Off"
    is Device.Plug -> if (on) listOfNotNull("On", watts?.let { "%.0f W".format(it) }).joinToString(" · ") else "Off"
    is Device.Tv -> if (on) tvStatus() else "Off"
    is Device.IrFan -> statusNote ?: "Last sent · ${lastSent ?: "nothing yet"}"
    is Device.IrLights -> statusNote ?: "Last sent · ${lastSent ?: "nothing yet"}"
}

/** "Title · App" when a media session is known (debugging port linked), else "On · App". */
internal fun Device.Tv.tvStatus(): String =
    if (nowPlayingTitle != null) listOfNotNull(nowPlayingTitle, currentApp).joinToString(" · ") else listOfNotNull("On", currentApp).joinToString(" · ")
