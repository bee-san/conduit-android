package app.conduit.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * The bots' order shared with the host (iOS `AppState.botOrderSlot` over
 * `SyncedPreferencesEngine`): the notifier plugin keeps a flat key/value map
 * at `conduit-prefs`, key `bots.order`, a list of profile names. A device
 * sends only what changed here since its last sync, then takes the host's
 * value, so the later change wins.
 *
 * Scoped to this one key: Android has no general "Sync across devices" yet.
 * Pure Kotlin: the caller supplies the plugin request.
 */
class BotOrderSync(
    private val request: suspend (method: String, path: String, body: JsonObject?) -> JsonObject,
    private val installationId: () -> String,
    private val deviceName: String,
    /** The synced-preference key of any list of names: `bots.order`, `bots.categories` for the headings' order, … */
    private val key: String = KEY,
) {
    /**
     * @param local this device's order (empty: the default, Hermes' order)
     * @param lastSynced [canonical] of the order this device held after its last sync, null when it never synced
     *   (an empty string: it synced and held none)
     */
    suspend fun sync(local: List<String>, lastSynced: String?): Result {
        val hostBefore = if (lastSynced == null) hostOrder(request("GET", PATH, null), key) else null
        val upload = shouldUpload(local, lastSynced, hostBefore)
        val body = buildJsonObject {
            put("installation_id", installationId())
            put("device", deviceName)
            put(
                "changes",
                buildJsonObject {
                    // JSON null clears the key on the host.
                    if (upload) put(key, if (local.isEmpty()) JsonNull else JsonArray(local.map(::JsonPrimitive)))
                },
            )
        }
        val host = hostOrder(request("PUT", PATH, body), key)
        // A device that just sent keeps its own; otherwise the host's value is taken.
        val adopt = if (upload || host == null) null
        else host.takeIf { canonical(it) != canonical(local) }
        return Result(adopt = adopt, synced = canonical(adopt ?: local), uploaded = upload)
    }

    /** [adopt] is the order to take (empty clears it here), or null to keep this device's. */
    data class Result(val adopt: List<String>?, val synced: String?, val uploaded: Boolean)

    companion object {
        const val KEY = "bots.order"
        const val PATH = "/api/plugins/conduit_push/conduit-prefs"

        /** The order as a comparable string; null for no order (iOS `canonical`). */
        fun canonical(names: List<String>?): String? =
            names?.takeIf { it.isNotEmpty() }
                ?.joinToString(prefix = "[", postfix = "]", separator = ",") { JsonPrimitive(it).toString() }

        /**
         * The host's order from `{"values": {"bots.order": {"value": [...]}}}`:
         * the names, an empty list when the key holds nothing, null when the
         * answer isn't the plugin's.
         */
        fun hostOrder(response: JsonObject, key: String = KEY): List<String>? {
            val values = response["values"] as? JsonObject ?: return null
            val value = (values[key] as? JsonObject)?.get("value")
            return (value as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        }

        /**
         * First sync: the host's value wins, so this device sends only when the
         * host has none. Later: send when this device changed since the last sync.
         */
        fun shouldUpload(local: List<String>, lastSynced: String?, hostBefore: List<String>?): Boolean =
            if (lastSynced == null) local.isNotEmpty() && hostBefore.isNullOrEmpty()
            else canonical(local).orEmpty() != lastSynced
    }
}

/** Where the last synced order is remembered, on this device. */
interface BotOrderSyncLedger {
    fun load(): String?
    fun save(value: String?)
}
