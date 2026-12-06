package app.nook.store

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.nook.ui.theme.NightSetting
import androidx.datastore.preferences.preferencesDataStore
import app.nook.BuildConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore("settings")

/** Non-secret app settings, backed by Preferences DataStore. */
class SettingsStore(private val dataStore: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.settingsDataStore)

    /** Epoch millis of the last successful update check, or null if never. */
    val lastUpdateCheck: Flow<Long?> = dataStore.data.map { it[LAST_UPDATE_CHECK] }

    suspend fun lastUpdateCheckNow(): Long? = lastUpdateCheck.first()

    suspend fun setLastUpdateCheck(epochMillis: Long) {
        dataStore.edit { it[LAST_UPDATE_CHECK] = epochMillis }
    }

    /** Electricity price in rupees per unit (kWh). */
    val electricityRate: Flow<Double> = dataStore.data.map { it[RATE] ?: DEFAULT_ELECTRICITY_RATE }

    suspend fun setElectricityRate(rupeesPerUnit: Double) {
        dataStore.edit { it[RATE] = rupeesPerUnit }
    }

    /** Debug builds only: use [app.nook.devices.fake.FakeDeviceRepository] instead of the real drivers. */
    val useSimulatedDevices: Flow<Boolean> = dataStore.data.map { it[SIMULATED] ?: BuildConfig.DEBUG_TOOLS }

    suspend fun setUseSimulatedDevices(enabled: Boolean) {
        dataStore.edit { it[SIMULATED] = enabled }
    }

    /** Night mode choice: Auto (22:00-06:00, default), Always or Never. */
    val nightSetting: Flow<NightSetting> = dataStore.data.map { NightSetting.fromKey(it[NIGHT]) }

    suspend fun setNightSetting(setting: NightSetting) {
        dataStore.edit { it[NIGHT] = setting.key }
    }

    /** True once the first-run setup wizard has been finished (or skipped through). */
    val setupWizardDone: Flow<Boolean> = dataStore.data.map { it[WIZARD_DONE] ?: false }

    suspend fun setSetupWizardDone(done: Boolean) {
        dataStore.edit { it[WIZARD_DONE] = done }
    }

    companion object {
        /** BESCOM domestic, FY 2026-27 (unverified against the KERC order). */
        const val DEFAULT_ELECTRICITY_RATE = 5.80

        private val LAST_UPDATE_CHECK = longPreferencesKey("last_update_check")
        private val RATE = doublePreferencesKey("electricity_rate")
        private val NIGHT = stringPreferencesKey("night_mode")
        private val WIZARD_DONE = booleanPreferencesKey("setup_wizard_done")
        private val SIMULATED = booleanPreferencesKey("use_simulated_devices")
    }
}
