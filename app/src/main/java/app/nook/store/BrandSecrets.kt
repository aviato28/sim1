package app.nook.store

import app.nook.devices.driver.Brand

/** Typed view of [SecretStore] with brand-prefixed keys (e.g. "tapo.password"). */
class BrandSecrets(private val store: SecretStore) {
    suspend fun get(brand: Brand, key: String): String? = store.get(name(brand, key))

    suspend fun put(brand: Brand, key: String, value: String) = store.put(name(brand, key), value)

    suspend fun clear(brand: Brand, key: String) = store.remove(name(brand, key))

    /** Forgets every secret of [brand] (e.g. "sign out"). */
    suspend fun clearAll(brand: Brand) = store.removeWithPrefix(prefix(brand))

    private fun prefix(brand: Brand) = "${brand.name.lowercase()}."
    private fun name(brand: Brand, key: String) = prefix(brand) + key
}
