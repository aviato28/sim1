package app.nook.ui.geyser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.nook.AppContainer
import app.nook.devices.Device
import app.nook.devices.driver.DeviceCommand
import app.nook.devices.tapo.TapoMath
import app.nook.store.SettingsStore
import app.nook.ui.components.BigPowerButton
import app.nook.ui.components.ChipRow
import app.nook.ui.components.DetailScaffold
import app.nook.ui.components.InfoNote
import app.nook.ui.components.StatusPill
import app.nook.ui.theme.NookColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val ACCENT get() = NookColors.Plug
private const val LIVE_REFRESH_MS = 5_000L

@Composable
fun GeyserScreen(deviceId: String, container: AppContainer, onBack: () -> Unit) {
    val devices by container.devices.devices.collectAsStateWithLifecycle()
    val rate by container.settings.electricityRate.collectAsStateWithLifecycle(SettingsStore.DEFAULT_ELECTRICITY_RATE)
    val plug = devices.filterIsInstance<Device.Plug>().firstOrNull { it.id == deviceId }
    val scope = rememberCoroutineScope()

    var minutes by rememberSaveable { mutableIntStateOf(TapoMath.SAFETY_CAP_MINUTES) }
    var pendingOn by remember { mutableStateOf<Boolean?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val on = pendingOn ?: plug?.on ?: false
    val endsAt = plug?.countdownEndsAt

    // Start from the plug's running timer, if it has one.
    LaunchedEffect(plug != null) {
        val ends = plug?.countdownEndsAt ?: return@LaunchedEffect
        minutes = nearestChip(((ends - System.currentTimeMillis()) / 60_000.0).coerceAtLeast(1.0))
    }
    // Keep "Off in N min" honest between refreshes.
    LaunchedEffect(endsAt) {
        while (isActive) {
            now = System.currentTimeMillis()
            delay(15_000)
        }
    }
    LaunchedEffect(deviceId) { container.devices.refresh(deviceId) }

    // Live watts: only while this screen is in front and the plug is on.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(plug?.on) {
        if (plug?.on != true) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                delay(LIVE_REFRESH_MS)
                container.devices.refresh(deviceId)
            }
        }
    }

    fun fail(e: Throwable?) {
        error = e?.message?.takeIf { it.isNotBlank() && !it.startsWith("Plug ") } ?: "Couldn't reach ${plug?.name ?: "the geyser"}"
    }

    fun togglePower() {
        val target = !on
        pendingOn = target
        error = null
        scope.launch {
            if (target) container.devices.execute(deviceId, DeviceCommand.SetCountdown(minutes))
            val result = container.devices.setPower(deviceId, target)
            pendingOn = null
            result.exceptionOrNull()?.let(::fail)
        }
    }

    fun pickMinutes(m: Int) {
        minutes = m
        error = null
        scope.launch {
            container.devices.execute(deviceId, DeviceCommand.SetCountdown(m)).exceptionOrNull()?.let(::fail)
        }
    }

    GeyserContent(
        name = plug?.name ?: "Geyser",
        found = plug != null,
        on = on,
        watts = plug?.watts,
        remainingMin = endsAt?.let { remainingMinutes(it, now) },
        error = error,
        todayKwh = plug?.todayKwh,
        monthKwh = plug?.monthKwh,
        rate = rate,
        minutes = minutes,
        onPower = ::togglePower,
        onPick = ::pickMinutes,
        onBack = onBack,
    )
}

/** Stateless layout of the Geyser screen (also used by the screenshot test). */
@Composable
fun GeyserContent(
    name: String,
    found: Boolean,
    on: Boolean,
    watts: Double?,
    remainingMin: Int?,
    error: String?,
    todayKwh: Double?,
    monthKwh: Double?,
    rate: Double,
    minutes: Int,
    onPower: () -> Unit,
    onPick: (Int) -> Unit,
    onBack: () -> Unit,
) {
    DetailScaffold(name, "Tapo plug", onBack, ACCENT) {
        if (!found) {
            InfoNote("This plug isn't set up. Add it in Settings, under Devices & accounts.")
            return@DetailScaffold
        }
        GeyserHero(on = on, watts = watts, remainingMin = remainingMin, error = error, modifier = Modifier.weight(1f))
        EnergyRow(todayKwh, monthKwh, rate)
        Spacer(Modifier.height(20.dp))
        BigPowerButton(on = on, accent = ACCENT, onClick = onPower, label = if (on) "On" else "Off")
        Text("Turn off after", style = MaterialTheme.typography.titleMedium, color = NookColors.Text, modifier = Modifier.padding(top = 20.dp))
        ChipRow(TapoMath.DURATIONS, minutes, onPick, modifier = Modifier.padding(top = 10.dp), label = { "$it min" })
        InfoNote(
            "The plug itself switches off after 60 min at most, even if you turn it on with its button or the Tapo app, and even if your phone is off.",
            modifier = Modifier.padding(top = 16.dp),
        )
    }
}

@Composable
private fun GeyserHero(on: Boolean, watts: Double?, remainingMin: Int?, error: String?, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(
            if (!on) "Off" else watts?.let { "%.0f W".format(java.util.Locale.US, it) } ?: "On",
            style = MaterialTheme.typography.headlineLarge.copy(fontSize = 56.sp, lineHeight = 62.sp),
            color = if (on) ACCENT else NookColors.Muted,
        )
        Spacer(Modifier.height(12.dp))
        when {
            on && remainingMin != null -> StatusPill(countdownText(remainingMin))
            on -> Text("No timer running", style = MaterialTheme.typography.bodyMedium, color = NookColors.Muted)
            else -> Text("Turn on to start the timer", style = MaterialTheme.typography.bodyMedium, color = NookColors.Muted)
        }
        if (error != null) {
            Text(error, style = MaterialTheme.typography.bodyMedium, color = NookColors.Led, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
        }
    }
}

@Composable
private fun EnergyRow(todayKwh: Double?, monthKwh: Double?, rate: Double) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        EnergyCard("Today", todayKwh, rate, TapoMath::rupees2, Modifier.weight(1f))
        EnergyCard("This month", monthKwh, rate, TapoMath::rupees0, Modifier.weight(1f))
    }
}

@Composable
private fun EnergyCard(label: String, kwh: Double?, rate: Double, money: (Double) -> String, modifier: Modifier = Modifier) {
    Column(modifier.background(NookColors.Surface, RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 14.dp)) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = NookColors.Muted)
        Text(
            kwh?.let(TapoMath::kwhText) ?: "—",
            style = MaterialTheme.typography.titleLarge,
            color = NookColors.Text,
            modifier = Modifier.padding(top = 4.dp),
        )
        Text(
            TapoMath.cost(kwh, rate)?.let(money) ?: "—",
            style = MaterialTheme.typography.titleMedium,
            color = ACCENT,
        )
    }
}

internal fun nearestChip(minutesLeft: Double): Int =
    TapoMath.DURATIONS.firstOrNull { it >= minutesLeft } ?: TapoMath.SAFETY_CAP_MINUTES

internal fun remainingMinutes(endsAt: Long, now: Long): Int =
    kotlin.math.ceil((endsAt - now) / 60_000.0).toInt().coerceAtLeast(0)

internal fun countdownText(minutes: Int): String = if (minutes <= 0) "Switching off…" else "Off in $minutes min"
