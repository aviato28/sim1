package app.nook.ui.settings

import androidx.lifecycle.ViewModel
import app.nook.BuildConfig
import app.nook.devices.fake.FakeDeviceRepository
import app.nook.log.DebugLog
import app.nook.update.UpdateManager
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import androidx.lifecycle.viewModelScope

class SettingsViewModel(
    private val updates: UpdateManager,
    private val fakeDevices: FakeDeviceRepository,
    private val log: DebugLog,
) : ViewModel() {
    val updateState = updates.state
    val lastChecked: StateFlow<Long?> = updates.lastChecked
    val versionLabel = "Nook ${BuildConfig.VERSION_NAME}"

    val simulateUnreachable: StateFlow<Boolean> = fakeDevices.unreachable
        .map { FakeDeviceRepository.BULB in it }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun checkForUpdates() = updates.checkNow()
    fun startUpdate() = updates.startUpdate()

    fun setSimulateUnreachable(enabled: Boolean) {
        log.log("debug", "Simulate unreachable bedside bulb: $enabled")
        fakeDevices.setUnreachable(FakeDeviceRepository.BULB, enabled)
    }
}
