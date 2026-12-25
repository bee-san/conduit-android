package app.conduit.android.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The Inbox order the reader arranged, list by list. A list nobody arranged stays automatic:
 * unread first, then name, and folders A to Z. Feeds are named by [FeedRow.key] (profile and
 * feed id) and folders, which have no id, by their name in lower case.
 */
@Serializable
data class FeedOrder(
    val pinned: List<String> = emptyList(),
    val folders: List<String> = emptyList(),
    /** Each folder's feeds; [LOOSE] holds those in no folder. */
    val inside: Map<String, List<String>> = emptyMap(),
) {
    val isAutomatic: Boolean get() = pinned.isEmpty() && folders.isEmpty() && inside.isEmpty()

    fun pinnedMoved(shown: List<String>): FeedOrder = copy(pinned = merge(pinned, shown))

    fun foldersMoved(shown: List<String>): FeedOrder = copy(folders = merge(folders, shown))

    fun insideMoved(folder: String, shown: List<String>): FeedOrder =
        copy(inside = inside + (folder to merge(inside[folder].orEmpty(), shown)))

    companion object {
        /** The [inside] key for feeds in no folder; a folder's name is never empty. */
        const val LOOSE = ""

        /** [items], already in automatic order, with the arranged ones first in the [saved] order. */
        fun <T> arrange(items: List<T>, saved: List<String>, key: (T) -> String): List<T> {
            if (saved.isEmpty()) return items
            val place = saved.withIndex().associate { it.value to it.index }
            return items.sortedBy { place[key(it)] ?: saved.size }
        }

        /**
         * The list to keep after [shown] was put in order. What was saved and isn't on screen (a
         * pinned or muted feed, or one whose profile couldn't be read) stays after the entry it
         * followed, so it comes back to its place.
         */
        fun merge(saved: List<String>, shown: List<String>): List<String> {
            val result = shown.toMutableList()
            var next = 0
            for (key in saved) {
                val at = result.indexOf(key)
                if (at >= 0) next = at + 1 else result.add(next++, key)
            }
            return result
        }
    }
}

/**
 * The arranged Inbox orders, one per dashboard, kept on this phone as [FeedIcons] keeps marks:
 * the notifier has no field for an order.
 */
object FeedOrders {
    private const val PREFS_NAME = "conduit_device"
    private const val KEY_PREFIX = "conduit.feedOrder."
    private val json = Json { ignoreUnknownKeys = true }

    private val _saved = MutableStateFlow<Map<String, FeedOrder>>(emptyMap())

    /** Dashboard id to its order, for the dashboards arranged here. */
    val saved: StateFlow<Map<String, FeedOrder>> = _saved.asStateFlow()

    /** Read the saved orders once, when the app starts. One that can't be read is automatic. */
    fun init(context: Context) {
        _saved.value = prefs(context).all.mapNotNull { (key, value) ->
            if (!key.startsWith(KEY_PREFIX) || value !is String) return@mapNotNull null
            runCatching { json.decodeFromString<FeedOrder>(value) }.getOrNull()?.let { key.removePrefix(KEY_PREFIX) to it }
        }.toMap()
    }

    fun save(context: Context, dashboardId: String, order: FeedOrder) {
        _saved.value = if (order.isAutomatic) _saved.value - dashboardId else _saved.value + (dashboardId to order)
        prefs(context).edit {
            if (order.isAutomatic) remove(KEY_PREFIX + dashboardId) else putString(KEY_PREFIX + dashboardId, json.encodeToString(order))
        }
    }

    /** A removed dashboard takes its order with it. */
    fun forgetDashboard(context: Context, dashboardId: String) = save(context, dashboardId, FeedOrder())

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
