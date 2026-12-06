package app.nook.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.time.LocalTime

/** The user's choice in Settings. */
enum class NightSetting(val label: String, val key: String) {
    AUTO("Auto", "auto"),
    ALWAYS("Always", "always"),
    NEVER("Never", "never");

    companion object {
        fun fromKey(key: String?): NightSetting = entries.firstOrNull { it.key == key } ?: AUTO
    }
}

/** When night mode is on: from 22:00 up to (not including) 06:00, local time. */
object NightSchedule {
    const val START_HOUR = 22
    const val END_HOUR = 6

    fun isNightTime(time: LocalTime): Boolean = time.hour >= START_HOUR || time.hour < END_HOUR

    fun isNight(setting: NightSetting, time: LocalTime): Boolean = when (setting) {
        NightSetting.ALWAYS -> true
        NightSetting.NEVER -> false
        NightSetting.AUTO -> isNightTime(time)
    }
}

private const val TICK_MS = 60_000L

/**
 * Whether night mode is on right now. While the app is in the foreground it re-checks the clock
 * once a minute (so the switch happens live at 22:00 and 06:00); when the app is stopped the
 * ticker is cancelled, so nothing runs in the background.
 */
@Composable
fun rememberIsNight(
    setting: Flow<NightSetting>,
    now: () -> LocalTime = { LocalTime.now() },
): Boolean {
    var current by remember { mutableStateOf(NightSetting.AUTO) }
    var night by remember { mutableStateOf(NightSchedule.isNight(NightSetting.AUTO, now())) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(setting, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            coroutineScope {
                launch { setting.collect { current = it; night = NightSchedule.isNight(it, now()) } }
                launch {
                    while (true) {
                        night = NightSchedule.isNight(current, now())
                        delay(TICK_MS)
                    }
                }
            }
        }
    }
    return night
}
