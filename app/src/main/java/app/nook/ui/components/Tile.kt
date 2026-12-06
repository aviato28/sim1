package app.nook.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.nook.ui.theme.NookColors

val TileShape = RoundedCornerShape(24.dp)

/** A device tile. When [on] it glows in [tint]: tinted background, border and soft shadow. */
@Composable
fun DeviceTile(
    icon: ImageVector,
    tint: Color,
    name: String,
    status: String,
    on: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
    /** When set, a chevron button opens the device's detail screen (the tile itself stays a toggle). */
    onDetails: (() -> Unit)? = null,
    detailsLabel: String = "Details",
    /** False greys the whole tile (the device couldn't be reached); tapping still tries again. */
    reachable: Boolean = true,
) {
    val background = if (on) tint.copy(alpha = 0.16f).compositeOver(NookColors.Surface) else NookColors.Surface
    val border = if (on) BorderStroke(1.dp, tint.copy(alpha = 0.55f)) else BorderStroke(1.dp, NookColors.Hairline)
    val glow = if (on) Modifier.shadow(18.dp, TileShape, ambientColor = tint, spotColor = tint) else Modifier
    Column(
        modifier = modifier
            .heightIn(min = 128.dp)
            .then(if (reachable) Modifier else Modifier.alpha(0.5f))
            .then(glow)
            .background(background, TileShape)
            .border(border, TileShape)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).background(if (on) tint.copy(alpha = 0.22f) else NookColors.Raised, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = if (on) tint else NookColors.Muted, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.weight(1f))
            if (onDetails != null) {
                Box(
                    Modifier.size(44.dp).offset(x = 8.dp, y = (-4).dp).clickable(onClick = onDetails),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.ChevronRight, contentDescription = detailsLabel, tint = NookColors.Muted, modifier = Modifier.size(22.dp))
                }
            }
            if (badge != null) {
                Text(
                    badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = NookColors.Muted,
                    modifier = Modifier
                        .border(1.dp, NookColors.Hairline, RoundedCornerShape(8.dp))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }
        Column {
            Text(name, style = MaterialTheme.typography.titleMedium, color = NookColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(status, style = MaterialTheme.typography.bodySmall, color = if (on) tint else NookColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Dashed outline tile used for "Add device". */
@Composable
fun DashedTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .heightIn(min = 128.dp)
            .drawBehind {
                drawRoundRect(
                    color = NookColors.Hairline,
                    cornerRadius = CornerRadius(24.dp.toPx()),
                    style = Stroke(
                        width = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 8.dp.toPx())),
                    ),
                )
            }
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = NookColors.Muted, modifier = Modifier.size(28.dp))
        Spacer(Modifier.size(8.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = NookColors.Muted)
    }
}
