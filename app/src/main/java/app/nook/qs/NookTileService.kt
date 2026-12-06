package app.nook.qs

import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.nook.NookApp
import app.nook.R
import app.nook.tiles.QsState
import app.nook.tiles.TileInfo
import app.nook.tiles.TileKind
import app.nook.tiles.qsState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * One Quick Settings tile per device slot. While the panel is open it shows the last known state,
 * reads that one device once, and follows the repository; a tap toggles it.
 */
abstract class NookTileService : TileService() {
    protected abstract val kind: TileKind

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listening: Job? = null
    private val container get() = (application as NookApp).container

    override fun onStartListening() {
        listening?.cancel()
        listening = scope.launch {
            render(container.tiles.info(kind))
            launch {
                container.devices.devices
                    .map { container.tiles.info(kind) }
                    .distinctUntilChanged()
                    .collect { render(it) }
            }
            render(container.tiles.refresh(kind))
        }
    }

    override fun onStopListening() {
        listening?.cancel()
        listening = null
    }

    override fun onClick() {
        if (isLocked && isSecure) unlockAndRun { toggle() } else toggle()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun toggle() {
        scope.launch {
            container.tiles.toggle(kind)
            render(container.tiles.info(kind))
        }
    }

    private fun render(info: TileInfo) {
        val tile = qsTile ?: return
        tile.label = info.label
        tile.subtitle = info.subtitle
        tile.state = when (info.qsState()) {
            QsState.ACTIVE -> Tile.STATE_ACTIVE
            QsState.INACTIVE -> Tile.STATE_INACTIVE
            QsState.UNAVAILABLE -> Tile.STATE_UNAVAILABLE
        }
        tile.icon = Icon.createWithResource(this, iconRes)
        tile.updateTile()
    }

    private val iconRes: Int
        get() = when (kind) {
            TileKind.BULB -> R.drawable.ic_tile_bulb
            TileKind.GEYSER -> R.drawable.ic_tile_geyser
            TileKind.TV -> R.drawable.ic_tile_tv
            TileKind.IR -> R.drawable.ic_tile_fan
        }
}

class GeyserTileService : NookTileService() {
    override val kind = TileKind.GEYSER
}

class TvTileService : NookTileService() {
    override val kind = TileKind.TV
}

class BulbTileService : NookTileService() {
    override val kind = TileKind.BULB
}
