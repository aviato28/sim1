package app.nook.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val NookColorScheme = darkColorScheme(
    primary = NookColors.Amber,
    onPrimary = NookColors.Ground,
    secondary = NookColors.Bulb,
    onSecondary = NookColors.Ground,
    background = NookColors.Ground,
    onBackground = NookColors.Text,
    surface = NookColors.Surface,
    onSurface = NookColors.Text,
    surfaceVariant = NookColors.Raised,
    onSurfaceVariant = NookColors.Muted,
    surfaceContainer = NookColors.Surface,
    surfaceContainerHigh = NookColors.Raised,
    inverseSurface = NookColors.Raised,
    inverseOnSurface = NookColors.Text,
    inversePrimary = NookColors.Amber,
    outline = NookColors.Hairline,
    outlineVariant = NookColors.Hairline,
    error = NookColors.Led,
)

/** Nook is always dark; there is no light theme. */
@Composable
fun NookTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NookColorScheme,
        typography = NookTypography,
        content = content,
    )
}
