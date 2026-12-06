package app.nook.devices.tuya

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** An IR blaster (hub) linked to the Tuya account. */
data class TuyaHub(val id: String, val name: String)

/** A remote stored on a hub (standard brand remote, or a learned/DIY one). */
data class TuyaRemote(val hubId: String, val remoteId: String, val name: String, val categoryId: String = "", val brand: String = "")

/**
 * One key of a remote. [key] is the standard key name ("power", "1", ...) and may be blank for
 * learned keys; [name] is the label the user sees in the app. [code] is the learned IR code, if any.
 */
data class IrKey(val key: String, val name: String, val keyId: String = "", val standard: Boolean = true, val code: String? = null) {
    /** What is saved in the mapping and used to find the key again. */
    val token: String get() = key.ifBlank { name }
    val label: String get() = name.ifBlank { key }
    fun matches(t: String) = token == t || name == t || key == t
}

/** What the driver and setup screen need from Tuya; faked in tests. */
interface TuyaIrApi {
    suspend fun hubs(): List<TuyaHub>
    suspend fun remotes(hubId: String): List<TuyaRemote>
    suspend fun keys(hubId: String, remoteId: String): List<IrKey>
    suspend fun sendKey(hubId: String, remoteId: String, key: IrKey)
}

/**
 * Tuya OpenAPI implementation. The IR endpoints exist as v2.0 and the older v1.0; v2.0 is tried
 * first and v1.0 is used when Tuya answers "uri path invalid" (1108).
 */
class TuyaCloudIrApi(private val cloud: TuyaCloud, private val uid: String = "") : TuyaIrApi {

    override suspend fun hubs(): List<TuyaHub> {
        val devices = if (uid.isNotBlank()) {
            cloud.call("GET", "/v1.0/users/$uid/devices").asObjects()
        } else {
            associatedDevices()
        }
        val hubs = devices.filter { it.str("category") in HUB_CATEGORIES }
        // Unknown category codes: let the user pick from everything rather than show nothing.
        return (hubs.ifEmpty { devices }).mapNotNull { d ->
            val id = d.str("id") ?: return@mapNotNull null
            TuyaHub(id, d.str("name") ?: d.str("product_name") ?: id.tail4())
        }
    }

    private suspend fun associatedDevices(): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        var last: String? = null
        repeat(10) {
            val q = buildMap { put("size", "50"); last?.let { put("last_row_key", it) } }
            val r = cloud.call("GET", "/v1.0/iot-01/associated-users/devices", q)
            val obj = r as? JsonObject
            out += (obj?.get("devices") as? JsonArray).orEmpty().map { it.jsonObject }
            val hasMore = obj?.get("has_more")?.jsonPrimitive?.booleanOrNull ?: false
            last = obj?.str("last_row_key")
            if (!hasMore || last.isNullOrBlank()) return out
        }
        return out
    }

    override suspend fun remotes(hubId: String): List<TuyaRemote> {
        val result = v2v1("GET", "/v2.0/infrareds/$hubId/remotes", "/v1.0/infrareds/$hubId/remotes")
        val list = when (result) {
            is JsonArray -> result.map { it.jsonObject }
            is JsonObject -> (result["remote_list"] ?: result["remotes"])?.jsonArray?.map { it.jsonObject }.orEmpty()
            else -> emptyList()
        }
        return list.mapNotNull { r ->
            val rid = r.str("remote_id") ?: return@mapNotNull null
            TuyaRemote(
                hubId, rid,
                r.str("remote_name") ?: r.str("name") ?: r.str("brand_name") ?: rid.tail4(),
                r.str("category_id").orEmpty(), r.str("brand_name").orEmpty(),
            )
        }
    }

    override suspend fun keys(hubId: String, remoteId: String): List<IrKey> {
        val keyList = runCatching {
            val r = v2v1("GET", "/v2.0/infrareds/$hubId/remotes/$remoteId/keys", "/v1.0/infrareds/$hubId/remotes/$remoteId/keys")
            (r as? JsonObject)?.get("key_list")?.jsonArray?.map { it.jsonObject }.orEmpty()
        }.getOrElse { if (it is TuyaApiException) emptyList() else throw it }
        val needLearned = keyList.isEmpty() || keyList.any { it["standard_key"]?.jsonPrimitive?.booleanOrNull != true }
        val learned = if (needLearned) learnedCodes(hubId, remoteId) else emptyList()
        val keys = keyList.map { k ->
            val name = k.str("key_name").orEmpty()
            val std = k["standard_key"]?.jsonPrimitive?.booleanOrNull ?: true
            val code = if (std) null else learned.firstOrNull { it.name == name }?.code
            IrKey(k.str("key").orEmpty(), name, k.str("key_id").orEmpty(), standard = std && code == null, code = code)
        }
        // Learned keys the key list didn't mention (or no key list at all).
        val extra = learned.filter { l -> keys.none { it.name == l.name } }
        return keys + extra
    }

    private suspend fun learnedCodes(hubId: String, remoteId: String): List<IrKey> {
        val r = try {
            v2v1("GET", "/v2.0/infrareds/$hubId/remotes/$remoteId/learning-codes", "/v1.0/infrareds/$hubId/remotes/$remoteId/learning-codes")
        } catch (e: TuyaApiException) {
            return emptyList()
        }
        val list = when (r) {
            is JsonArray -> r.map { it.jsonObject }
            is JsonObject -> (r["codes"] ?: r["learning_codes"] ?: r["list"])?.jsonArray?.map { it.jsonObject }.orEmpty()
            else -> emptyList()
        }
        return list.mapNotNull { c ->
            val code = c.str("code") ?: return@mapNotNull null
            val name = c.str("key_name") ?: c.str("name") ?: c.str("key") ?: return@mapNotNull null
            IrKey(c.str("key").orEmpty(), name, c.str("id").orEmpty(), standard = false, code = code)
        }
    }

    override suspend fun sendKey(hubId: String, remoteId: String, key: IrKey) {
        val code = key.code
        val result = if (code != null) {
            v2v1(
                "POST", "/v2.0/infrareds/$hubId/remotes/$remoteId/learning-codes", "/v1.0/infrareds/$hubId/remotes/$remoteId/learning-codes",
                buildJsonObject { put("code", code) },
            )
        } else {
            val body = buildJsonObject { put("key", key.key.ifBlank { key.name }) }
            v2v1("POST", "/v2.0/infrareds/$hubId/remotes/$remoteId/command", "/v1.0/infrareds/$hubId/remotes/$remoteId/command", body)
        }
        if ((result as? JsonPrimitive)?.booleanOrNull == false) throw TuyaApiException(-1, "the blaster didn't accept the key")
    }

    private suspend fun v2v1(method: String, v2: String, v1: String, body: JsonElement? = null): JsonElement =
        try {
            cloud.call(method, v2, body = body)
        } catch (e: TuyaApiException) {
            if (e.code != CODE_URI_INVALID) throw e
            cloud.call(method, v1, body = body)
        }

    private fun JsonElement.asObjects(): List<JsonObject> = when (this) {
        is JsonArray -> map { it.jsonObject }
        is JsonObject -> (this["devices"] as? JsonArray)?.map { it.jsonObject }.orEmpty()
        else -> emptyList()
    }

    private fun JsonObject.str(key: String): String? = this[key]?.takeIf { it is JsonPrimitive }?.jsonPrimitive?.contentOrNull

    companion object {
        const val CODE_URI_INVALID = 1108

        /** Tuya category codes of IR hubs ("wnykq" universal IR hub; "hwktwkq" variants). */
        val HUB_CATEGORIES = setOf("wnykq", "hwktwkq", "wnykq2")
    }
}
