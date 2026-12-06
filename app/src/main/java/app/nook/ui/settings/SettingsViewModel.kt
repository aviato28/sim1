package app.nook.ui.settings

import androidx.lifecycle.ViewModel
import app.nook.BuildConfig
import app.nook.devices.fake.FakeDeviceRepository
import app.nook.log.DebugLog
import app.nook.update.UpdateManager
import app.nook.devices.driver.Brand
import app.nook.devices.driver.SetupStatus
import app.nook.store.SettingsStore
import app.nook.ui.theme.NightSetting
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import androidx.lifecycle.viewModelScope

class SettingsViewModel(
    private val updates: UpdateManager,
    private val fakeDevices: FakeDeviceRepository,
    private val log: DebugLog,
    private val settings: SettingsStore? = null,
    setupStatus: SetupStatus = SetupStatus(),
) : ViewModel() {
    val updateState = updates.state
    val lastChecked: StateFlow<Long?> = updates.lastChecked
    val versionLabel = "Nook ${BuildConfig.VERSION_NAME}"

    val simulateUnreachable: StateFlow<Boolean> = fakeDevices.unreachable
        .map { FakeDeviceRepository.BULB in it }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Status line per brand for "Devices & accounts". */
    val setupStatuses: StateFlow<Map<Brand, String>> =
        combine(Brand.entries.map { b -> setupStatus.of(b).map { b to it } }) { it.toMap() }
            .stateIn(viewModelScope, SharingStarted.Eagerly, Brand.entries.associateWith { SetupStatus.NOT_SET_UP })

    val electricityRate: StateFlow<Double> =
        (settings?.electricityRate ?: flowOf(SettingsStore.DEFAULT_ELECTRICITY_RATE))
            .stateIn(viewModelScope, SharingStarted.Eagerly, SettingsStore.DEFAULT_ELECTRICITY_RATE)

    val useSimulatedDevices: StateFlow<Boolean> =
        (settings?.useSimulatedDevices ?: flowOf(BuildConfig.DEBUG_TOOLS))
            .stateIn(viewModelScope, SharingStarted.Eagerly, BuildConfig.DEBUG_TOOLS)

    val nightSetting: StateFlow<NightSetting> =
        (settings?.nightSetting ?: flowOf(NightSetting.AUTO))
            .stateIn(viewModelScope, SharingStarted.Eagerly, NightSetting.AUTO)

    fun setNightSetting(setting: NightSetting) {
        log.log("settings", "Night mode: ${setting.key}")
        settings?.let { viewModelScope.launch { it.setNightSetting(setting) } }
    }

    fun setElectricityRate(rate: Double) {
        log.log("settings", "Electricity rate: $rate")
        settings?.let { viewModelScope.launch { it.setElectricityRate(rate) } }
    }

    fun setUseSimulatedDevices(enabled: Boolean) {
        log.log("debug", "Use simulated devices: $enabled")
        settings?.let { viewModelScope.launch { it.setUseSimulatedDevices(enabled) } }
    }

    fun checkForUpdates() = updates.checkNow()
    fun startUpdate() = updates.startUpdate()

    fun setSimulateUnreachable(enabled: Boolean) {
        log.log("debug", "Simulate unreachable bedside bulb: $enabled")
        fakeDevices.setUnreachable(FakeDeviceRepository.BULB, enabled)
    }
}
