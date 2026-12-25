package app.conduit.android.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Where [ChatCategoriesStore] keeps its values, by key. */
interface ChatCategoriesStorage {
    fun read(key: String): String?

    /** Keeps [value] under [key]; null forgets it. */
    fun write(key: String, value: String?)
}

/** The dashboard whose chats are listed, by its saved entry's id, and the profile whose host copy it syncs with. */
data class ChatCategoriesScope(val dashboardId: String, val profile: String)

/**
 * The open dashboard's [ChatCategories]: kept on this phone and shared with the
 * person's other devices through the notifier plugin's `conduit-prefs`
 * (iOS `AppState+ChatCategories` and its `chats.categories` slot).
 *
 * The host keeps one copy in each profile, so the copy last agreed on is
 * remembered for each. A sync lays what changed here since then over the
 * host's copy and sends that, so two devices that each filed a chat keep both.
 * With no copy agreed on yet, everything filed here counts as changed: chats
 * filed before a host had the plugin aren't lost to its first sync.
 */
class ChatCategoriesStore(
    private val storage: ChatCategoriesStorage,
    scope: CoroutineScope,
    private val activeScope: () -> ChatCategoriesScope?,
    /** One request to `conduit-prefs` in a scope's profile; throws when it can't be made there. */
    private val request: suspend (scope: ChatCategoriesScope, method: String, body: JsonObject?) -> JsonObject,
    private val installationId: () -> String,
    private val deviceName: String,
) {
    private val lock = Any()

    /** The open dashboard's id, whose categories are shown. */
    @Volatile
    var dashboardId: String? = activeScope()?.dashboardId
        private set
    private val _categories = MutableStateFlow(copy(dashboardId))
    private val _folded = MutableStateFlow(
        storage.read(FOLDED)?.split('\n')?.filter { it.isNotEmpty() }?.toSet().orEmpty(),
    )

    /** The open dashboard's categories. */
    val categories: StateFlow<ChatCategories> = _categories.asStateFlow()

    /** The folded headings, by [BotCategories.key], on this phone only. */
    val folded: StateFlow<Set<String>> = _folded.asStateFlow()

    /** Asks for a sync after a delay in ms. Asks made while one runs are one more after it. */
    private val syncs = Channel<Long>(Channel.CONFLATED)

    init {
        scope.launch {
            for (wait in syncs) {
                delay(wait)
                try {
                    sync()
                } catch (_: Exception) {
                    // Offline, or a host without the route: kept here, and
                    // merged by the next sync. A request that timed out throws
                    // a cancellation too; only this scope's end stops the loop.
                    ensureActive()
                }
            }
        }
    }

    // --- the open dashboard ---

    /** Another dashboard may be open now: shows its categories. */
    fun onDashboardChanged() = synchronized(lock) {
        val open = activeScope()?.dashboardId
        if (open != dashboardId) {
            dashboardId = open
            _categories.value = copy(open)
        }
    }

    /** Takes what other devices changed: on connecting, on another profile, on a pull to refresh. */
    fun refresh() {
        onDashboardChanged()
        syncs.trySend(0)
    }

    // --- changes ---

    /** Files a chat under [name] (null: takes it out of its category). */
    fun file(ids: Set<String>, pinId: String, profile: String, name: String?) =
        change { it.filing(ids, pinId, profile, name) }

    /** A deleted chat leaves its heading, on the dashboard it was deleted from. */
    fun forgetChat(ids: Set<String>, profile: String, dashboardId: String?) {
        val id = ids.firstOrNull() ?: return
        change(dashboardId) { it.filing(ids, id, profile, null) }
    }

    /** Renames a category on every chat it holds; it keeps its place and its fold. */
    fun rename(old: String, new: String) {
        val name = BotCategories.clean(new)?.takeIf { it != old } ?: return
        setFolded(BotCategoryOps.refolding(_folded.value, old, name))
        change { it.refiling(old, name) }
    }

    /** Deletes a category: its chats go back to the list by date. */
    fun delete(name: String) {
        // One made later under the same name starts open.
        setFolded(_folded.value - BotCategories.key(name))
        change { it.refiling(name, null) }
    }

    /** Moves a heading one place ([step] -1 or 1) among the [shown] ones. */
    fun move(name: String, step: Int, shown: List<String>) = change { it.moving(name, step, shown) }

    /** A deleted profile's chats are gone. */
    fun forgetProfile(profile: String) = change { it.forgetting(profile) }

    fun toggleFold(name: String) = setFolded(BotCategoryOps.toggled(_folded.value, BotCategories.key(name)))

    /** A dashboard removed from this phone takes its categories along; its host keeps its copy. */
    fun forgetDashboard(dashboardId: String) = synchronized(lock) {
        storage.write(copyKey(dashboardId), null)
        storage.write(agreedKey(dashboardId), null)
        if (this.dashboardId == dashboardId) _categories.value = ChatCategories()
    }

    private fun change(dashboardId: String? = this.dashboardId, edit: (ChatCategories) -> ChatCategories) {
        synchronized(lock) {
            dashboardId ?: return
            val before = copy(dashboardId)
            val after = edit(before)
            if (after == before) return
            keep(dashboardId, after)
        }
        syncs.trySend(SYNC_DELAY_MS)
    }

    private fun setFolded(keys: Set<String>) {
        if (keys == _folded.value) return
        _folded.value = keys
        storage.write(FOLDED, keys.sorted().joinToString("\n").ifEmpty { null })
    }

    // --- sync ---

    /** Brings this phone's copy and the active profile's host copy together. */
    internal suspend fun sync() {
        val scope = activeScope() ?: return
        var host = hostCopy(request(scope, "GET", null)) ?: return
        // A chat filed while the request was out goes with the next round.
        repeat(MAX_ROUNDS) {
            val merged = synchronized(lock) {
                ChatCategories.merging(local = copy(scope.dashboardId), base = agreed(scope), host = host).also {
                    // Kept before it is sent: if the send fails, what differs
                    // from the host's copy still counts as changed here.
                    agree(scope, host)
                    keep(scope.dashboardId, it)
                }
            }
            if (merged == host) return
            val body = buildJsonObject {
                put("installation_id", installationId())
                put("device", deviceName)
                // JSON null clears the key on the host.
                put("changes", buildJsonObject { put(ChatCategories.SYNC_KEY, merged.toJson() ?: JsonNull) })
            }
            val answer = hostCopy(request(scope, "PUT", body)) ?: return
            // Agreed on as sent, so that a change made meanwhile differs from it.
            synchronized(lock) { agree(scope, merged) }
            host = answer
        }
    }

    /** The host's copy from `{"values": {"chats.categories": {"value": {…}}}}`, or null when the answer isn't the plugin's. */
    private fun hostCopy(answer: JsonObject): ChatCategories? {
        val values = answer["values"] as? JsonObject ?: return null
        return ChatCategories.parse((values[ChatCategories.SYNC_KEY] as? JsonObject)?.get("value"))
    }

    // --- storage ---

    private fun copy(dashboardId: String?): ChatCategories =
        ChatCategories.parse(dashboardId?.let { readObject(copyKey(it)) })

    private fun keep(dashboardId: String, categories: ChatCategories) {
        storage.write(copyKey(dashboardId), categories.toJson()?.toString())
        if (this.dashboardId == dashboardId) _categories.value = categories
    }

    /** The copy last agreed on with the host in this scope's profile; empty before the first sync. */
    private fun agreed(scope: ChatCategoriesScope): ChatCategories =
        ChatCategories.parse(readObject(agreedKey(scope.dashboardId))?.get(scope.profile.trim().lowercase()))

    private fun agree(scope: ChatCategoriesScope, categories: ChatCategories) {
        val key = agreedKey(scope.dashboardId)
        val copy = categories.toJson() ?: JsonObject(emptyMap())
        storage.write(key, JsonObject(readObject(key).orEmpty() + (scope.profile.trim().lowercase() to copy)).toString())
    }

    private fun readObject(key: String): JsonObject? =
        storage.read(key)?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }

    companion object {
        const val PATH = "/api/plugins/conduit_push/conduit-prefs"

        /** A moment after a change, so a few made in a row go together. */
        const val SYNC_DELAY_MS = 1_000L
        private const val MAX_ROUNDS = 3
        private const val FOLDED = "folded"

        private fun copyKey(dashboardId: String) = "copy.$dashboardId"
        private fun agreedKey(dashboardId: String) = "agreed.$dashboardId"
    }
}

/** [ChatCategoriesStorage] in this phone's preferences. */
class DeviceChatCategoriesStorage(context: Context) : ChatCategoriesStorage {
    private val prefs = context.applicationContext.getSharedPreferences("conduit_chat_categories", Context.MODE_PRIVATE)

    override fun read(key: String): String? = prefs.getString(key, null)

    override fun write(key: String, value: String?) {
        prefs.edit().putString(key, value).apply()
    }
}
