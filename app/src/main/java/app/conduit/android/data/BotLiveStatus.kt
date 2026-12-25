package app.conduit.android.data

import app.conduit.android.proto.GroupRoom
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Coarse tool category reported by Hermes live-step events (iOS `HermesToolCategory`). */
enum class HermesToolCategory {
    TOOL, TERMINAL, CODE, FILES, WEB, BROWSER, AGENTS, MEMORY, IMAGES, AUDIO,
    PLANNING, SCHEDULE, MESSAGES, SKILLS, CONNECTOR, PHONE, HOME,
}

/** What one of a bot's running chats is doing now (iOS `BotLiveStep`, `GET /live-steps`). */
data class BotLiveStep(
    val phase: Phase,
    val tool: HermesToolCategory? = null,
    val since: Double = 0.0,
) {
    enum class Phase { THINKING, TOOL, APPROVAL, INPUT }
}

/**
 * What a portrait's status pill adds beyond the bot's workstreams (iOS `SessionLiveStatusIndex`,
 * `AppState.botLiveChats`, `AppState.talkingRooms(of:)`): the running and waiting chats of its
 * profile, from the gateway's live registry (`session.active_list`), and the rooms it is
 * talking in now (`groups.state`'s `working`).
 */
object BotLiveStatus {

    /** One row of `session.active_list`. */
    data class Row(
        val runtimeId: String,
        val storedId: String,
        val status: String,
        val profileScoped: Boolean,
        val title: String = "",
    ) {
        val ids: Set<String> get() = setOf(runtimeId, storedId).filter { it.isNotEmpty() }.toSet()
    }

    /** The registry's rows; a row without an id is dropped. [profileScoped] reads as iOS: every row names a `source`. */
    fun rows(result: JsonElement?): List<Row> {
        val list = (result as? JsonObject)?.get("sessions") as? JsonArray ?: return emptyList()
        return list.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            fun text(key: String) = (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty()
            val id = text("id").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Row(id, text("session_key"), text("status").ifEmpty { "idle" }, o.containsKey("source"), text("title").trim())
        }
    }

    /**
     * How many chats run and how many wait on the user, leaving out [leavingOut] (a bot's
     * workstreams, which its own list counts). Null when the rows can't be told to be one
     * profile's (the legacy dashboard lists every profile's chats under each).
     */
    fun chats(rows: List<Row>, leavingOut: Set<String> = emptySet()): BotLiveChats? {
        if (!rows.all { it.profileScoped }) return null
        var working = 0
        var waiting = 0
        for (row in rows) {
            if (row.ids.any { it in leavingOut }) continue
            when (row.status) {
                "working" -> working++
                "waiting" -> waiting++
            }
        }
        return BotLiveChats(waiting = waiting, working = working)
    }

    /** The rooms [profile] is a member of that are talking now, talked in last first, by name. */
    fun talkingRoomNames(profile: String, rooms: List<GroupRoom>, talking: Set<String>): List<String> {
        if (talking.isEmpty()) return emptyList()
        return rooms.filter { it.roomId in talking && !it.isDisbanded }
            .sortedByDescending { it.updatedAt }
            .filter { room -> room.members.any { it.profile?.equals(profile, ignoreCase = true) == true } }
            .map { it.name }
    }

    const val ROOMS_READ = 8
    const val ROOM_MISSES_KEPT = 3

    /** One `groups.state` read per room: which are working now, with the misses kept for a couple of failed reads. */
    data class Talking(val ids: Set<String>, val misses: Map<String, Int>)

    suspend fun readTalking(
        api: GroupsApi,
        rooms: List<GroupRoom>,
        previous: Talking = Talking(emptySet(), emptyMap()),
    ): Talking {
        val talking = HashSet<String>()
        val misses = HashMap<String, Int>()
        for (room in rooms.filter { !it.isDisbanded }.sortedByDescending { it.updatedAt }.take(ROOMS_READ)) {
            try {
                val (_, driver) = api.state(room.roomId)
                if (driver?.working == true) talking += room.roomId
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Kept through a couple of misses, not for good.
                val missed = (previous.misses[room.roomId] ?: 0) + 1
                misses[room.roomId] = missed
                if (room.roomId in previous.ids && missed < ROOM_MISSES_KEPT) talking += room.roomId
            }
        }
        return Talking(talking, misses)
    }
}
