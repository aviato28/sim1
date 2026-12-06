package app.nook.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

private fun nookColorScheme(p: NookPalette) = darkColorScheme(
    primary = p.amber,
    onPrimary = p.ground,
    secondary = p.bulb,
    onSecondary = p.ground,
    background = p.ground,
    onBackground = p.text,
    surface = p.surface,
    onSurface = p.text,
    surfaceVariant = p.raised,
    onSurfaceVariant = p.muted,
    surfaceContainer = p.surface,
    surfaceContainerHigh = p.raised,
    inverseSurface = p.raised,
    inverseOnSurface = p.text,
    inversePrimary = p.amber,
    outline = p.hairline,
    outlineVariant = p.hairline,
    error = p.led,
)

/** Nook is always dark; [night] swaps in the dimmed, no-blue variant. */
@Composable
fun NookTheme(night: Boolean = false, content: @Composable () -> Unit) {
    // Written before anything below reads NookColors, so the first frame is already right.
    if (NightState.night != night) NightState.night = night
    val palette = if (night) NookPalette.Night else NookPalette.Day
    MaterialTheme(
        colorScheme = remember(night) { nookColorScheme(palette) },
        typography = NookTypography,
        content = content,
    )
}
