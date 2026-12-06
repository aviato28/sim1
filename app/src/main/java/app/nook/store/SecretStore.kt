package app.nook.store

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.secretsDataStore: DataStore<Preferences> by preferencesDataStore("secrets")

/**
 * Stores sensitive values (tokens, passwords) encrypted with an AES-GCM key held in the
 * Android Keystore. Values are never written to disk in plain text and are excluded from backup.
 */
class SecretStore(
    private val dataStore: DataStore<Preferences>,
    private val cipher: AesGcmCipher,
) {
    constructor(context: Context) : this(
        context.applicationContext.secretsDataStore,
        AesGcmCipher(KeystoreKeyProvider()),
    )

    suspend fun put(name: String, value: String) {
        val encrypted = cipher.encrypt(value)
        dataStore.edit { it[stringPreferencesKey(name)] = encrypted }
    }

    /** Returns null if absent or if the stored value can no longer be decrypted. */
    suspend fun get(name: String): String? {
        val encrypted = dataStore.data.first()[stringPreferencesKey(name)] ?: return null
        return runCatching { cipher.decrypt(encrypted) }.getOrNull()
    }

    suspend fun remove(name: String) {
        dataStore.edit { it.remove(stringPreferencesKey(name)) }
    }

    /** Removes every secret whose name starts with [prefix]. */
    suspend fun removeWithPrefix(prefix: String) {
        dataStore.edit { prefs ->
            prefs.asMap().keys.filter { it.name.startsWith(prefix) }.forEach { prefs.remove(it) }
        }
    }
}
