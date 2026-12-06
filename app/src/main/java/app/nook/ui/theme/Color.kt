package app.nook.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** One complete set of Nook colours. There are two: [Day] ("warm dark") and [Night]. */
class NookPalette(
    val ground: Color,
    val surface: Color,
    val raised: Color,
    val hairline: Color,
    val text: Color,
    val muted: Color,
    val amber: Color,
    val bulb: Color,
    val tv: Color,
    val fan: Color,
    val plug: Color,
    val led: Color,
) {
    companion object {
        val Day = NookPalette(
            ground = Color(0xFF15110D), surface = Color(0xFF211B16), raised = Color(0xFF2B241E),
            hairline = Color(0xFF3A3129), text = Color(0xFFF4EDE4), muted = Color(0xFFB3A595),
            amber = Color(0xFFF5B54A), bulb = Color(0xFFFFC46B), tv = Color(0xFF7FB2FF),
            fan = Color(0xFF6FD6C6), plug = Color(0xFF9AD97A), led = Color(0xFFFF8A7A),
        )

        /** Dimmed and red-shifted: no blue or green light, lower contrast (from Night.dc.html). */
        val Night = NookPalette(
            ground = Color(0xFF0E0B09), surface = Color(0xFF17120F), raised = Color(0xFF211A15),
            hairline = Color(0xFF2A231D), text = Color(0xFFCFC4B6), muted = Color(0xFF9A8D7E),
            amber = Color(0xFFC98F3A), bulb = Color(0xFFC98A4B), tv = Color(0xFFB5764F),
            fan = Color(0xFFBFA26A), plug = Color(0xFFA8A058), led = Color(0xFFB8665A),
        )
    }
}

/**
 * Which palette is live. Compose state, so everything that reads [NookColors] recomposes when it
 * flips (including detail screens and dialogs). [NookTheme] sets it; the widget sets it before
 * it draws.
 */
object NightState {
    var night by mutableStateOf(false)
}

/** Colour accessors that follow [NightState]. Always read them at use-time, never cache in a static. */
object NookColors {
    private val p: NookPalette get() = if (NightState.night) NookPalette.Night else NookPalette.Day

    val Ground get() = p.ground
    val Surface get() = p.surface
    val Raised get() = p.raised
    val Hairline get() = p.hairline
    val Text get() = p.text
    val Muted get() = p.muted
    val Amber get() = p.amber

    val Bulb get() = p.bulb
    val Tv get() = p.tv
    val Fan get() = p.fan
    val Plug get() = p.plug
    val Led get() = p.led
}
