package app.nook.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.nook.MainActivity
import app.nook.NookApp
import app.nook.R
import app.nook.tiles.TileInfo
import app.nook.tiles.TileKind
import app.nook.tiles.TileState
import app.nook.ui.theme.NightSchedule
import app.nook.ui.theme.NightState
import app.nook.ui.theme.NookColors
import kotlinx.coroutines.flow.first
import java.time.LocalTime

/**
 * Home-screen widget: a warm dark card with the four device tiles (2x2, or one row when resized
 * to 4x1). It shows the repository's last known state and only changes on a tap, when the app
 * process sees a change, or when Android redraws it (no periodic updates).
 */
class NookWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(ROW_SIZE, GRID_SIZE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val container = (context.applicationContext as NookApp).container
        val tiles = container.tiles.infos()
        // Follow night mode when drawn (same rule as the app: setting + local time).
        NightState.night = NightSchedule.isNight(container.settings.nightSetting.first(), LocalTime.now())
        provideContent { GlanceTheme { WidgetContent(tiles) } }
    }

    companion object {
        /** Roughly a 4x1 strip. */
        val ROW_SIZE = DpSize(250.dp, 56.dp)

        /** Roughly 2x2. */
        val GRID_SIZE = DpSize(150.dp, 170.dp)
    }
}

internal val KindKey = ActionParameters.Key<String>("kind")

private val CardColor get() = NookColors.Ground
private val CardShape = 28.dp

@Composable
private fun WidgetContent(tiles: List<TileInfo>) {
    val openApp = openAppAction()
    val grid = LocalSize.current.height >= GRID_MIN_HEIGHT
    Column(
        GlanceModifier.fillMaxSize().background(CardColor).cornerRadius(CardShape).clickable(openApp).padding(if (grid) 10.dp else 6.dp),
    ) {
        if (grid) {
            Row(GlanceModifier.fillMaxWidth().height(26.dp).clickable(openApp), verticalAlignment = Alignment.CenterVertically) {
                Text("Nook", style = TextStyle(color = ColorProvider(NookColors.Amber), fontSize = 15.sp, fontWeight = FontWeight.Bold))
                Spacer(GlanceModifier.defaultWeight())
                Text("Bedroom", style = TextStyle(color = ColorProvider(NookColors.Muted), fontSize = 11.sp))
            }
            Spacer(GlanceModifier.height(6.dp))
            Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                Tile(tiles.getOrNull(0), GlanceModifier.defaultWeight().fillMaxHeight())
                Spacer(GlanceModifier.width(6.dp))
                Tile(tiles.getOrNull(1), GlanceModifier.defaultWeight().fillMaxHeight())
            }
            Spacer(GlanceModifier.height(6.dp))
            Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                Tile(tiles.getOrNull(2), GlanceModifier.defaultWeight().fillMaxHeight())
                Spacer(GlanceModifier.width(6.dp))
                Tile(tiles.getOrNull(3), GlanceModifier.defaultWeight().fillMaxHeight())
            }
        } else {
            Row(GlanceModifier.fillMaxSize()) {
                tiles.forEachIndexed { i, info ->
                    if (i > 0) Spacer(GlanceModifier.width(6.dp))
                    Tile(info, GlanceModifier.defaultWeight().fillMaxHeight())
                }
            }
        }
    }
}

@Composable
private fun openAppAction(): Action =
    actionStartActivity(Intent(LocalContext.current, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

@Composable
private fun Tile(info: TileInfo?, modifier: GlanceModifier) {
    if (info == null) return
    val accent = accentOf(info.kind)
    val glowing = info.state == TileState.ON
    val dimmed = info.state == TileState.UNREACHABLE || info.state == TileState.NOT_SET_UP || info.state == TileState.LATER
    val fill = if (glowing) accent.copy(alpha = 0.16f).compositeOver(NookColors.Surface) else NookColors.Surface
    val border = if (glowing) accent.copy(alpha = 0.55f).compositeOver(NookColors.Surface) else NookColors.Hairline
    val iconColor = if (glowing) accent else NookColors.Muted
    val titleColor = if (dimmed) NookColors.Muted else NookColors.Text
    val subtitleColor = if (glowing) accent else NookColors.Muted
    val action: Action? = when {
        info.togglable -> actionRunCallback<ToggleTileAction>(actionParametersOf(KindKey to info.kind.name))
        info.state == TileState.NOT_SET_UP -> openAppAction()
        else -> null // "Later": does nothing
    }
    // Two stacked boxes give the tile a 1dp border (Glance has no stroke modifier).
    Box(modifier.background(border).cornerRadius(20.dp).padding(1.dp)) {
        val inner = GlanceModifier.fillMaxSize().background(fill).cornerRadius(19.dp)
        Column(if (action != null) inner.clickable(action).padding(9.dp) else inner.padding(9.dp)) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Image(
                    provider = ImageProvider(iconOf(info.kind)),
                    contentDescription = null,
                    modifier = GlanceModifier.size(20.dp),
                    colorFilter = ColorFilter.tint(ColorProvider(if (dimmed) NookColors.Muted.copy(alpha = 0.7f) else iconColor)),
                )
            }
            Spacer(GlanceModifier.defaultWeight())
            Text(
                info.label,
                maxLines = 1,
                style = TextStyle(color = ColorProvider(titleColor), fontSize = 13.sp, fontWeight = FontWeight.Medium),
            )
            Text(
                info.subtitle,
                maxLines = 1,
                style = TextStyle(color = ColorProvider(subtitleColor), fontSize = 11.sp),
            )
        }
    }
}

private const val GRID_MIN_HEIGHT_DP = 120
private val GRID_MIN_HEIGHT = GRID_MIN_HEIGHT_DP.dp

private fun accentOf(kind: TileKind): Color = when (kind) {
    TileKind.BULB -> NookColors.Bulb
    TileKind.GEYSER -> NookColors.Plug
    TileKind.TV -> NookColors.Tv
    TileKind.IR -> NookColors.Fan
}

internal fun iconOf(kind: TileKind): Int = when (kind) {
    TileKind.BULB -> R.drawable.ic_tile_bulb
    TileKind.GEYSER -> R.drawable.ic_tile_geyser
    TileKind.TV -> R.drawable.ic_tile_tv
    TileKind.IR -> R.drawable.ic_tile_fan
}
