package app.conduit.android.proto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement

private const val PAUSED = "paused"

/**
 * A chat's standing goal, loop and heartbeat, as Hermes keeps them (`session.control.read`,
 * `session.control.update`; iOS `SessionControlSnapshot`). One that ended is null.
 */
@Serializable
data class SessionControlSnapshot(
    val goal: Goal? = null,
    val loop: Loop? = null,
    val heartbeat: Heartbeat? = null,
) {
    @Serializable
    data class Goal(
        val title: String,
        val status: String = "active",
        @SerialName("turns_used") val turnsUsed: Int = 0,
        @SerialName("max_turns") val maxTurns: Int = 0,
        /** The extra criteria (`/goal add`), in the order Hermes counts them. */
        val subgoals: List<String> = emptyList(),
    ) {
        val isPaused: Boolean get() = status == PAUSED
        val isDone: Boolean get() = status == "done"
    }

    @Serializable
    data class Loop(
        val prompt: String,
        val status: String = "active",
        /** 0 for a loop that sets its own pace: [currentDelay] is what it waits now. */
        @SerialName("interval_seconds") val intervalSeconds: Double = 0.0,
        @SerialName("current_delay") val currentDelay: Double = 0.0,
        @SerialName("ticks_fired") val runs: Int = 0,
        /** `--times`; 0 without. [maxTicks] is Hermes' own cap on every loop. */
        val times: Int = 0,
        @SerialName("max_ticks") val maxTicks: Int = 0,
        val until: String = "",
        @SerialName("deferred_by_goal") val deferredByGoal: Boolean = false,
    ) {
        val isPaused: Boolean get() = status == PAUSED
    }

    @Serializable
    data class Heartbeat(
        val prompt: String,
        val status: String = "active",
        @SerialName("interval_seconds") val intervalSeconds: Double = 0.0,
    ) {
        val isPaused: Boolean get() = status == PAUSED
    }

    val isEmpty: Boolean get() = goal == null && loop == null && heartbeat == null

    companion object {
        private val wire = Json { ignoreUnknownKeys = true }
        private val running = setOf("active", PAUSED)

        /** The `control` object of a read, an update or an action's answer; null when there is none to read. */
        fun from(payload: JsonElement?): SessionControlSnapshot? {
            val control = (payload as? JsonObject)?.get("control") as? JsonObject ?: return null
            val read = try {
                wire.decodeFromJsonElement<SessionControlSnapshot>(control)
            } catch (_: IllegalArgumentException) {
                return null
            }
            return SessionControlSnapshot(
                goal = read.goal?.takeIf { it.status != "cleared" },
                loop = read.loop?.takeIf { it.status in running },
                heartbeat = read.heartbeat?.takeIf { it.status in running },
            )
        }
    }
}

/** What the dock can ask of Hermes (`session.control`'s `action`). */
enum class SessionControlAction(val wire: String) {
    GoalPause("goal.pause"),
    GoalResume("goal.resume"),
    GoalClear("goal.clear"),
    SubgoalRemove("subgoal.remove"),
    SubgoalClear("subgoal.clear"),
    LoopPause("loop.pause"),
    LoopResume("loop.resume"),
    LoopStop("loop.stop"),
    HeartbeatPause("heartbeat.pause"),
    HeartbeatResume("heartbeat.resume"),
    HeartbeatClear("heartbeat.clear"),
}

/**
 * Hermes' answer to an action: the controls as they are now, and its own words about it.
 * [prompt] is a turn it leaves to the client to send: a resumed goal goes on only once that is in.
 */
data class SessionControlAnswer(val snapshot: SessionControlSnapshot?, val note: String?, val prompt: String? = null) {
    companion object {
        fun from(result: JsonElement): SessionControlAnswer {
            val dispatch = (result as? JsonObject)?.get("dispatch") as? JsonObject
            fun words(key: String) = (dispatch?.get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
            return SessionControlAnswer(
                snapshot = SessionControlSnapshot.from(result),
                note = words("output") ?: words("notice"),
                prompt = words("message").takeIf { words("type") == "send" },
            )
        }
    }
}
