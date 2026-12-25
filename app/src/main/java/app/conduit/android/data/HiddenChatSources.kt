package app.conduit.android.data

import android.content.Context
import android.content.SharedPreferences

/**
 * The sources whose chats the Chats list leaves out (Filter > Show in Chats, iOS `HiddenChatSources`):
 * Telegram, say, when it is read in its own app. Kept for each dashboard and profile, and shared with
 * the person's other devices through that profile's copy on the host.
 */
class HiddenChatSources(
    private val prefs: SharedPreferences,
    /** The host's copy for a profile. */
    private val hostCopy: (profile: String) -> BotOrderSync,
) {
    fun get(dashboardId: String?, profile: String): Set<SessionSource> =
        ids(key(dashboardId, profile)).mapNotNull(SessionSource::withId).filter { it.canBeHidden }.toSet()

    /** Hides [hidden] and no other source this app knows. One only a newer Conduit knows stays as that one set it. */
    fun set(dashboardId: String?, profile: String, hidden: Set<SessionSource>) {
        val key = key(dashboardId, profile)
        val unknown = ids(key).filter { SessionSource.withId(it) == null }
        keep(key, (hidden.map { it.id } + unknown).sorted())
        // The host may already have a change whose answer never came, so taking it back is sent too.
        if (prefs.contains(SYNCED + key)) prefs.edit().putString(SYNCED + key, CHANGED).apply()
    }

    /** Sends what changed here since the last sync, else takes the host's. */
    suspend fun sync(dashboardId: String?, profile: String) {
        val key = key(dashboardId, profile)
        val result = hostCopy(profile).sync(ids(key), prefs.getString(SYNCED + key, null))
        result.adopt?.let { keep(key, it) }
        prefs.edit().putString(SYNCED + key, result.synced.orEmpty()).apply()
    }

    /** As the host has them, so a source only a newer Conduit knows isn't sent back as a change. */
    private fun ids(key: String): List<String> =
        prefs.getString(key, null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()

    private fun keep(key: String, ids: List<String>) = prefs.edit().putString(key, ids.joinToString("\n")).apply()

    companion object {
        const val SYNC_KEY = "app.hidden_chat_sources"
        private const val SYNCED = "synced:"

        /** Stands for no list, so that the next sync sends this device's. */
        private const val CHANGED = "changed"

        fun prefs(context: Context): SharedPreferences =
            context.applicationContext.getSharedPreferences("conduit_hidden_chat_sources", Context.MODE_PRIVATE)

        fun forgetDashboard(prefs: SharedPreferences, dashboardId: String) {
            val edit = prefs.edit()
            prefs.all.keys.filter { it.removePrefix(SYNCED).startsWith("$dashboardId|") }.forEach(edit::remove)
            edit.apply()
        }

        private fun key(dashboardId: String?, profile: String) = "${dashboardId.orEmpty()}|${profile.trim().lowercase()}"
    }
}
