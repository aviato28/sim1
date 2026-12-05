package app.nook.store

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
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

    private companion object {
        val LAST_UPDATE_CHECK = longPreferencesKey("last_update_check")
    }
}
