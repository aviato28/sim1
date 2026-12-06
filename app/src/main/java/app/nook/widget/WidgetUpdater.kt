package app.nook.widget

import android.content.Context
import androidx.glance.appwidget.updateAll
import app.nook.devices.DeviceRepository
import app.nook.log.DebugLog
import app.nook.tiles.tilesFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Redraws the home-screen widget when what it shows changes while the app process is alive.
 * Only reacts to what the widget displays (so the Geyser screen's 5 s watt refresh doesn't
 * redraw it), and never runs on a timer.
 */
@OptIn(FlowPreview::class)
class WidgetUpdater(
    private val context: Context,
    devices: DeviceRepository,
    scope: CoroutineScope,
    private val log: DebugLog,
) {
    init {
        scope.launch {
            devices.devices
                .map { tilesFor(it, System.currentTimeMillis()) }
                .distinctUntilChanged()
                .drop(1)
                .debounce(DEBOUNCE_MS)
                .collect { update() }
        }
    }

    private suspend fun update() {
        try {
            NookWidget().updateAll(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.log("widget", "update failed: ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val DEBOUNCE_MS = 400L
    }
}
