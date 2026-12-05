package app.nook.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import app.nook.NookApp
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

sealed interface InstallEvent {
    data object Success : InstallEvent
    data object Cancelled : InstallEvent
    data class Failure(val message: String) : InstallEvent
}

/** Process-wide channel from the install receiver to [UpdateManager]. */
object InstallEvents {
    private val _events = MutableSharedFlow<InstallEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<InstallEvent> = _events.asSharedFlow()

    fun emit(event: InstallEvent) {
        _events.tryEmit(event)
    }
}

/** Receives PackageInstaller session results. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val log = (context.applicationContext as? NookApp)?.container?.log
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        log?.log("update", "Install status $status $message")
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    InstallEvents.emit(InstallEvent.Failure("Android didn't show the install prompt"))
                }
            }
            PackageInstaller.STATUS_SUCCESS -> InstallEvents.emit(InstallEvent.Success)
            PackageInstaller.STATUS_FAILURE_ABORTED -> InstallEvents.emit(InstallEvent.Cancelled)
            else -> InstallEvents.emit(
                InstallEvent.Failure(message.ifBlank { "Install failed (code $status)" }),
            )
        }
    }
}
