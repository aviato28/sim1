package app.nook.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.nook.ui.theme.NookColors

@Composable
fun NookIconButton(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.size(44.dp).background(NookColors.Surface, CircleShape)
            .border(1.dp, NookColors.Hairline, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = NookColors.Text, modifier = Modifier.size(22.dp))
    }
}

/** Full-width outlined button, used for "All off" and the update card. */
@Composable
fun OutlineButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    color: androidx.compose.ui.graphics.Color = NookColors.Text,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(52.dp),
        shape = RoundedCornerShape(26.dp),
        border = BorderStroke(1.5.dp, color.copy(alpha = 0.7f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = color),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.size(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

/** Scene chip: amber and tinted while the scene is [active], dimmed and inert while a scene is [busy]. */
@Composable
fun SceneChip(
    icon: ImageVector,
    label: String,
    hint: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    busy: Boolean = false,
) {
    val accent = if (active) NookColors.Amber else NookColors.Muted
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier
            .alpha(if (busy) 0.6f else 1f)
            .background(if (active) NookColors.Amber.copy(alpha = 0.12f) else androidx.compose.ui.graphics.Color.Transparent, shape)
            .border(1.dp, if (active) NookColors.Amber.copy(alpha = 0.53f) else NookColors.Hairline, shape)
            .clickable(enabled = !busy, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
        Spacer(Modifier.size(8.dp))
        androidx.compose.material3.Text(label, style = MaterialTheme.typography.labelMedium, color = NookColors.Text)
        Spacer(Modifier.size(8.dp))
        Text(hint, style = MaterialTheme.typography.labelSmall, color = accent)
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = NookColors.Muted,
        modifier = modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
    )
}
