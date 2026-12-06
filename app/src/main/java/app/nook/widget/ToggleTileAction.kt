package app.nook.widget

import android.content.Context
import android.widget.Toast
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.updateAll
import app.nook.NookApp
import app.nook.tiles.TileKind
import app.nook.tiles.ToggleOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Tap on a widget tile: toggles the device through the app's repository, then redraws the widget. */
class ToggleTileAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val kind = parameters[KindKey]?.let { name -> TileKind.entries.firstOrNull { it.name == name } } ?: return
        val container = (context.applicationContext as NookApp).container
        // The app does all device work on the main thread; the widget follows the same rule.
        val outcome = withContext(Dispatchers.Main) { container.tiles.toggle(kind) }
        NookWidget().updateAll(context)
        if (outcome is ToggleOutcome.Failed) {
            withContext(Dispatchers.Main) { Toast.makeText(context, outcome.message, Toast.LENGTH_SHORT).show() }
        }
    }
}
