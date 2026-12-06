package app.nook.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.nook.ui.theme.NookColors

/** The accent colour of the device being shown; the kit's controls default to it. */
val LocalAccent = compositionLocalOf { NookColors.Amber }

/**
 * Shared frame of every device detail screen: "‹ Bedroom" back link, title and caption at the
 * top, and [content] pinned to the bottom (thumb zone). Give a hero element `Modifier.weight(1f)`
 * to let it take the free space in the middle.
 */
@Composable
fun DetailScaffold(
    title: String,
    caption: String,
    onBack: () -> Unit,
    accent: Color,
    modifier: Modifier = Modifier,
    backLabel: String = "Bedroom",
    content: @Composable ColumnScope.() -> Unit,
) {
    CompositionLocalProvider(LocalAccent provides accent) {
        Column(
            modifier.fillMaxSize().background(NookColors.Ground)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(start = 20.dp, end = 20.dp, top = 8.dp),
        ) {
            Row(
                Modifier.height(44.dp).clickable(onClick = onBack),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = null, tint = NookColors.Amber, modifier = Modifier.size(24.dp))
                Text(backLabel, style = MaterialTheme.typography.titleMedium, color = NookColors.Amber)
            }
            Text(title, style = MaterialTheme.typography.headlineLarge, color = NookColors.Text, modifier = Modifier.padding(top = 4.dp))
            Text(caption, style = MaterialTheme.typography.bodyMedium, color = NookColors.Muted)
            Column(Modifier.weight(1f).fillMaxWidth().padding(bottom = 28.dp), verticalArrangement = Arrangement.Bottom) {
                content()
            }
        }
    }
}

/** The big round power button (128 dp): filled with the accent when on. [label] is the status line below it. */
@Composable
fun BigPowerButton(
    on: Boolean,
    accent: Color,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(128.dp)
                .then(if (on) Modifier.shadow(24.dp, CircleShape, ambientColor = accent, spotColor = accent) else Modifier)
                .background(if (on) accent else NookColors.Surface, CircleShape)
                .border(1.dp, if (on) accent else NookColors.Hairline, CircleShape)
                .semantics { contentDescription = "Power, ${if (on) "on" else "off"}" }
                .clickable(role = Role.Switch, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.PowerSettingsNew, contentDescription = null, tint = if (on) NookColors.Ground else NookColors.Muted, modifier = Modifier.size(52.dp))
        }
        Text(label, style = MaterialTheme.typography.titleLarge, color = NookColors.Text, modifier = Modifier.padding(top = 16.dp))
    }
}

/**
 * Labelled slider with the current value on the right. [value] and [onChange] use [valueRange];
 * [onChangeFinished] fires once when the finger lifts (send the command there).
 */
@Composable
fun NookSlider(
    label: String,
    value: Float,
    onChange: (Float) -> Unit,
    valueText: String,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    accent: Color = LocalAccent.current,
    onChangeFinished: (() -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Text(label, style = MaterialTheme.typography.titleMedium, color = NookColors.Text)
            Text(valueText, style = MaterialTheme.typography.titleSmall, color = accent)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            onValueChangeFinished = onChangeFinished,
            valueRange = valueRange,
            modifier = Modifier.fillMaxWidth().height(44.dp),
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = NookColors.Raised,
            ),
        )
    }
}

/** Equal-width tall chips in one row (e.g. "15 min · 30 min · 45 min · 60 min"). */
@Composable
fun <T> ChipRow(
    options: List<T>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = LocalAccent.current,
    label: (T) -> String = { it.toString() },
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            val isSelected = option == selected
            Box(
                Modifier.weight(1f).heightIn(min = 56.dp)
                    .background(if (isSelected) accent.copy(alpha = 0.22f).compositeOver(NookColors.Surface) else NookColors.Surface, RoundedCornerShape(16.dp))
                    .border(1.dp, if (isSelected) accent else NookColors.Hairline, RoundedCornerShape(16.dp))
                    .clickable(role = Role.RadioButton) { onSelect(option) },
                contentAlignment = Alignment.Center,
            ) {
                Text(label(option), style = MaterialTheme.typography.titleMedium, color = NookColors.Text)
            }
        }
    }
}

/** A row of 40 dp colour dots; the selected one gets a ring. */
@Composable
fun SwatchRow(
    colors: List<Color>,
    selected: Color?,
    onSelect: (Color) -> Unit,
    modifier: Modifier = Modifier,
    names: List<String> = emptyList(),
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        colors.forEachIndexed { i, color ->
            val isSelected = color == selected
            Box(
                Modifier.size(44.dp)
                    .border(if (isSelected) 2.dp else 0.dp, if (isSelected) NookColors.Text else Color.Transparent, CircleShape)
                    .padding(4.dp)
                    .background(color, CircleShape)
                    .border(1.dp, NookColors.Hairline, CircleShape)
                    .semantics { contentDescription = names.getOrNull(i) ?: "Colour ${i + 1}" }
                    .clickable(role = Role.RadioButton) { onSelect(color) },
            )
        }
    }
}

/** Muted explanatory card with an info icon. */
@Composable
fun InfoNote(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().background(NookColors.Surface, RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Outlined.Info, contentDescription = null, tint = NookColors.Muted, modifier = Modifier.padding(top = 2.dp).size(18.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = NookColors.Muted)
    }
}

/** Small rounded status chip, e.g. "Auto-off in 24 min". */
@Composable
fun StatusPill(text: String, accent: Color = LocalAccent.current, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = accent,
        modifier = modifier
            .background(accent.copy(alpha = 0.16f), RoundedCornerShape(50))
            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}
