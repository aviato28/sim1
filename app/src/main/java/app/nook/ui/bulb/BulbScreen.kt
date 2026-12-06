package app.nook.ui.bulb

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.nook.AppContainer
import app.nook.devices.BulbLight
import app.nook.devices.Device
import app.nook.devices.driver.DeviceCommand
import app.nook.devices.wiz.WizProtocol
import app.nook.devices.wiz.WizScenes
import app.nook.ui.components.BigPowerButton
import app.nook.ui.components.ChipRow
import app.nook.ui.components.DetailScaffold
import app.nook.ui.components.InfoNote
import app.nook.ui.components.NookSlider
import app.nook.ui.components.SectionLabel
import app.nook.ui.components.StatusPill
import app.nook.ui.components.SwatchRow
import app.nook.ui.theme.NookColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** WiZ bulb detail screen: wires the shared device repository to [BulbContent]. */
@Composable
fun BulbScreen(deviceId: String, container: AppContainer, onBack: () -> Unit) {
    val devices by container.devices.devices.collectAsState()
    val bulb = devices.firstOrNull { it.id == deviceId } as? Device.Bulb
    val offWifi by container.offHomeWifi.collectAsState(initial = false)
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(deviceId) { container.devices.refresh(deviceId) }

    BulbContent(
        bulb = bulb,
        offWifi = offWifi,
        message = message,
        onBack = onBack,
        onCommand = { command ->
            scope.launch {
                container.devices.execute(deviceId, command)
                    .onSuccess { message = null }
                    .onFailure { message = it.message ?: "Couldn't reach the bulb" }
            }
        },
    )
}

/** Stateless-ish bulb UI (slider drafts only), so it can be previewed and tested without a container. */
@Composable
fun BulbContent(
    bulb: Device.Bulb?,
    offWifi: Boolean,
    message: String?,
    onBack: () -> Unit,
    onCommand: (DeviceCommand) -> Unit,
) {
    val accent = if (bulb != null && bulb.on) lightColor(bulb.light) else NookColors.Bulb
    DetailScaffold(bulb?.name ?: "Bulb", "Philips WiZ", onBack, accent) {
        if (bulb == null) {
            InfoNote("Bulb not found. Add it in Settings, under Devices & accounts.")
            return@DetailScaffold
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Glow(bulb, accent)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                BigPowerButton(
                    on = bulb.on,
                    accent = accent,
                    onClick = { onCommand(DeviceCommand.SetPower(!bulb.on)) },
                    label = if (bulb.on) "On · ${bulb.brightness}%" else "Off",
                )
                val note = when {
                    offWifi -> "Not on home Wi-Fi"
                    message != null -> message
                    else -> null
                }
                if (note != null) StatusPill(note, accent = if (offWifi) NookColors.Muted else NookColors.Led, modifier = Modifier.padding(top = 12.dp))
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            DebouncedSlider(
                label = "Brightness",
                current = bulb.brightness.toFloat(),
                range = 1f..100f,
                valueText = { "${it.roundToInt()}%" },
                accent = accent,
                onSend = { onCommand(DeviceCommand.SetBrightness(it.roundToInt())) },
            )
            DebouncedSlider(
                label = "White · warm to cool",
                current = ((bulb.light as? BulbLight.Temperature)?.kelvin ?: 2700).toFloat()
                    .coerceIn(WizProtocol.MIN_KELVIN.toFloat(), WizProtocol.MAX_KELVIN.toFloat()),
                range = WizProtocol.MIN_KELVIN.toFloat()..WizProtocol.MAX_KELVIN.toFloat(),
                valueText = { "${(it / 100f).roundToInt() * 100} K" },
                accent = accent,
                onSend = { onCommand(DeviceCommand.SetColorTemp(it.roundToInt())) },
            )

            SectionLabel("Colour")
            val rgb = (bulb.light as? BulbLight.Rgb)?.rgb
            SwatchRow(
                colors = SWATCHES.map { it.display },
                selected = SWATCHES.firstOrNull { it.packed == rgb }?.display,
                onSelect = { picked ->
                    SWATCHES.firstOrNull { it.display == picked }?.let { onCommand(DeviceCommand.SetColor(it.r, it.g, it.b)) }
                },
                names = SWATCHES.map { it.name },
            )

            SectionLabel("Presets")
            val current = WizScenes.presets.firstOrNull { it.id.toString() == bulb.sceneId }
            WizScenes.presets.chunked(3).forEach { row ->
                ChipRow(
                    options = row,
                    selected = current.takeIf { it in row },
                    onSelect = { onCommand(DeviceCommand.SetScene(it.id.toString())) },
                    accent = accent,
                    label = { it.name },
                )
            }
        }
    }
}

/** Soft glow behind the power button in the bulb's own colour. */
@Composable
private fun Glow(bulb: Device.Bulb, accent: Color) {
    val strength = if (bulb.on) 0.25f + bulb.brightness / 160f else 0f
    Box(
        Modifier.size(300.dp).alpha(strength.coerceIn(0f, 0.85f))
            .background(Brush.radialGradient(listOf(accent.copy(alpha = 0.55f), Color.Transparent)), CircleShape),
    )
}

/**
 * Slider that follows the bulb's value until touched, sends the draft ~150 ms after the last
 * change while dragging, and always sends the final value on release.
 */
@Composable
private fun DebouncedSlider(
    label: String,
    current: Float,
    range: ClosedFloatingPointRange<Float>,
    valueText: (Float) -> String,
    accent: Color,
    onSend: (Float) -> Unit,
) {
    var draft by remember { mutableFloatStateOf(current) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(current) { if (!dragging) draft = current }
    LaunchedEffect(draft, dragging) {
        if (dragging) {
            delay(DEBOUNCE_MS)
            onSend(draft)
        }
    }
    NookSlider(
        label = label,
        value = draft,
        onChange = { draft = it; dragging = true },
        valueText = valueText(draft),
        valueRange = range,
        accent = accent,
        onChangeFinished = {
            dragging = false
            onSend(draft)
        },
    )
}

private const val DEBOUNCE_MS = 150L

private class Swatch(val name: String, val display: Color, val r: Int, val g: Int, val b: Int) {
    val packed: Int get() = (r shl 16) or (g shl 8) or b
}

private val SWATCHES = listOf(
    Swatch("Red", Color(0xFFFF6B6B), 255, 0, 0),
    Swatch("Orange", Color(0xFFFF9A4D), 255, 110, 0),
    Swatch("Green", Color(0xFF7FD98A), 0, 220, 60),
    Swatch("Teal", Color(0xFF5CD6C6), 0, 200, 180),
    Swatch("Blue", Color(0xFF6FA3FF), 30, 80, 255),
    Swatch("Violet", Color(0xFFB79CFF), 150, 80, 255),
)

/** Approximate on-screen colour of the bulb's light. */
internal fun lightColor(light: BulbLight): Color = when (light) {
    is BulbLight.Rgb -> Color(0xFF000000.toInt() or light.rgb)
    is BulbLight.Temperature -> kelvinColor(light.kelvin)
}

internal fun kelvinColor(kelvin: Int): Color {
    val warm = Color(0xFFFFC46B)
    val mid = Color(0xFFFFF1DC)
    val cool = Color(0xFFDCEBFF)
    val k = kelvin.coerceIn(2200, 6500)
    return if (k <= 4000) androidx.compose.ui.graphics.lerp(warm, mid, (k - 2200) / 1800f)
    else androidx.compose.ui.graphics.lerp(mid, cool, (k - 4000) / 2500f)
}
