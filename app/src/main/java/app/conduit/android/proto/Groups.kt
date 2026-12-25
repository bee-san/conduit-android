package app.conduit.android.proto

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Hosted Group Chat wire models (iOS `Conduit/Services/GroupChatModels.swift`:
 * `GroupWire`, `GroupCapabilities`, `GroupMember`, `GroupEvent`, `GroupRoom`,
 * `GroupDriverStatus`, `GroupDecoders`). Decoding is defensive: an unknown
 * event kind stays a raw string, a malformed row is skipped, nothing throws.
 */
object GroupWire {
    /** Methods the foundation slice needs; a gateway without them has no Group Chat. */
    val requiredMethods: Set<String> = setOf(
        "groups.list", "groups.create", "groups.state", "groups.send", "groups.log", "groups.disband",
    )
}

object GroupRoomLimits {
    const val MIN_MEMBERS = 2
    const val MAX_MEMBERS = 6
}

/** The `groups.capabilities` result, reduced to what the client uses. */
data class GroupCapabilities(
    val protocolVersion: Int,
    val driverReady: Boolean,
    val authorityGatewayId: String,
    val features: List<String>,
    val methods: Set<String>,
    val maxLogLimit: Int,
) {
    fun supports(method: String): Boolean = method in methods
    val foundationSupported: Boolean get() = methods.containsAll(GroupWire.requiredMethods)
}

/** One room member; `previousNames` keep renamed members' old tags styled as mentions. */
data class GroupMember(
    val memberId: String?,
    val profile: String?,
    val handle: String?,
    val displayName: String?,
    /**
     * The routing target's `kind` (`local` or `peer`); a peer's turns run on
     * another Hermes. The gateway omits it for local members, so only an
     * explicit `peer` is a peer.
     */
    val targetKind: String? = null,
    val previousNames: List<String> = emptyList(),
) {
    val isPeer: Boolean get() = targetKind == "peer"

    /** Member id, else profile, else handle; display names are never identity. */
    val identityKey: String
        get() = listOf(memberId, profile, handle)
            .map { it?.trim().orEmpty() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()

    /** What a row calls it. */
    val label: String
        get() = listOf(displayName, handle, profile, memberId)
            .map { it?.trim().orEmpty() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
}

/** One room-log actor: `kind` is user, member, gateway or system. */
data class GroupActor(
    val kind: String,
    val id: String,
    val profile: String?,
    val displayName: String?,
) {
    /** The member with this id, else the only one with it as profile: a peer's id can be the profile of one of our bots. */
    fun memberIn(members: List<GroupMember>): GroupMember? {
        val key = id.trim().ifEmpty { return null }
        return members.firstOrNull { it.memberId.equals(key, ignoreCase = true) }
            ?: members.filter { it.profile.equals(key, ignoreCase = true) }.singleOrNull()
    }

    /** A member's label, matched on id or profile only (iOS `displayLabel`). */
    fun displayLabel(members: List<GroupMember>): String {
        if (kind == "member") {
            val name = memberIn(members)?.let { listOf(it.displayName, it.handle, it.profile, it.memberId) }
                ?.firstOrNull { !it.isNullOrEmpty() }
            if (name != null) return name
        }
        if (kind == "member" && !profile.isNullOrEmpty()) return profile
        return displayName.orEmpty()
    }
}

/** One room-log event; `kind` is kept raw so a newer gateway's kinds render generically. */
data class GroupEvent(
    val roomId: String,
    val seq: Int,
    val eventId: String,
    val kind: String,
    val actor: GroupActor,
    val payload: JsonObject,
    val createdAt: Double,
) {
    val id: String get() = eventId.ifEmpty { "seq-$seq" }
    val isUserMessage: Boolean get() = kind == "message.user"
    val isMemberMessage: Boolean get() = kind == "message.member"
    val isChatMessage: Boolean get() = isUserMessage || isMemberMessage

    /** A scheduled job's post (a `cron:` or `cron-notice:` actor): automated, not the user's words. */
    val isScheduledPost: Boolean
        get() = isUserMessage && actor.kind == "user" &&
            (actor.id.startsWith("cron:") || actor.id.startsWith("cron-notice:"))

    val messageText: String?
        get() = if (isChatMessage) (payload["text"] as? JsonPrimitive)?.contentOrNull else null

    val threadId: String? get() = (payload["thread_id"] as? JsonPrimitive)?.contentOrNull
}

/** A hosted room as `groups.list` / `groups.state` return it. */
data class GroupRoom(
    val roomId: String,
    val name: String,
    val members: List<GroupMember>,
    val authorityGatewayId: String,
    val authorityEpoch: Int,
    val revision: Int,
    val createdAt: Double,
    val updatedAt: Double,
    /** Non-null once tombstoned; a disbanded room never reopens. */
    val disbandedAt: Double?,
    val latestSeq: Int?,
) {
    val id: String get() = roomId
    val isDisbanded: Boolean get() = disbandedAt != null
    val isLinked: Boolean get() = members.any { it.isPeer }
}

enum class GroupRouting(val wire: String) {
    Everyone("everyone"), Lead("lead"), Auto("auto");

    companion object {
        fun fromWire(value: String?): GroupRouting? = entries.firstOrNull { it.wire == value }
    }
}

/** A room's purpose, shared notes and who answers (`groups.state` `context`). */
data class GroupRoomContext(
    val purpose: String = "",
    val notes: String = "",
    val routing: GroupRouting = GroupRouting.Everyone,
    val leadMemberId: String = "",
    /**
     * A routing mode this client predates, as the host named it; empty for the
     * modes above. [routing] reads Everyone meanwhile (iOS `newerRouting`).
     */
    val newerRouting: String = "",
) {
    companion object {
        const val MAX_PURPOSE_CHARACTERS = 500
        const val MAX_NOTES_BYTES = 4 * 1024
    }
}

/** One member's turn in `member_activity`. */
data class GroupMemberActivity(val memberId: String, val status: String, val threadId: String?) {
    val isWorking: Boolean get() = status == "running" || status == "stopping"
    val isQueued: Boolean get() = status == "queued"
}

/**
 * A member's tool call the room's driver is holding until `groups.approve`
 * answers it. Rooms answer `once` or `deny` only.
 */
data class GroupPendingApproval(
    val memberId: String,
    val taskId: String,
    val executionGeneration: Int,
    val requestId: String,
    val command: String,
    val description: String,
    val choices: List<String>,
) {
    val id: String get() = "$memberId|$taskId|$executionGeneration|$requestId"
    fun allows(choice: String): Boolean = choice in choices
}

/** The room's live driver view (`groups.state` `driver_status`). */
data class GroupDriverStatus(
    val running: Boolean,
    val working: Boolean,
    val blocked: Boolean,
    val pendingApprovals: List<GroupPendingApproval>,
    val memberActivity: List<GroupMemberActivity>?,
    val roomContext: GroupRoomContext?,
    /** Who-answers modes the host offers (`routing_modes`); null on a host that routes everything to everyone. */
    val routingModes: List<String>? = null,
    /** How many times one discussion paused at its cap may be continued (`max_continues`); null without Continue. */
    val maxContinues: Int? = null,
    /** The room's round limit (`max_rounds`), where the host says. */
    val maxRounds: Int? = null,
)

/** One `groups.log` page. */
data class GroupLogPage(
    val events: List<GroupEvent>,
    val cursor: Int,
    val latestSeq: Int,
    val hasMore: Boolean,
    val authorityGatewayId: String,
    val authorityEpoch: Int,
)

/** What `groups.send` answered. */
data class GroupSendResult(val event: GroupEvent, val accepted: Boolean, val driverStarted: Boolean)

object GroupDecoders {
    private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull
    private fun JsonElement?.num(): Double? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

    /** An integer the gateway sent as a whole number; a fraction or text is not one. */
    fun wholeNumber(value: JsonElement?): Int? = value.exactInt()

    private fun JsonElement?.exactInt(): Int? {
        val d = num() ?: return null
        return if (d == Math.floor(d) && Math.abs(d) < Int.MAX_VALUE) d.toInt() else null
    }

    private fun JsonElement?.strings(): List<String> =
        (this as? JsonArray)?.mapNotNull { it.str() }.orEmpty()

    fun capabilities(result: JsonElement?): GroupCapabilities? {
        val o = result.obj() ?: return null
        val methods = o["methods"].strings().toSet()
        if (methods.isEmpty()) return null
        return GroupCapabilities(
            protocolVersion = o["protocol_version"].exactInt() ?: 0,
            driverReady = o["driver"].bool() ?: false,
            authorityGatewayId = o["authority_gateway_id"].str().orEmpty(),
            features = o["features"].strings(),
            methods = methods,
            maxLogLimit = o["max_log_limit"].exactInt() ?: 500,
        )
    }

    fun member(value: JsonElement?): GroupMember? {
        val o = value.obj() ?: return null
        return GroupMember(
            memberId = o["member_id"].str(),
            profile = o["profile"].str(),
            handle = o["handle"].str(),
            displayName = o["display_name"].str(),
            targetKind = o["target"].obj()?.get("kind").str(),
            previousNames = o["previous_names"].strings().filter { it.isNotEmpty() },
        )
    }

    fun actor(value: JsonElement?): GroupActor {
        val o = value.obj() ?: JsonObject(emptyMap())
        return GroupActor(
            kind = o["kind"].str() ?: "unknown",
            id = o["id"].str().orEmpty(),
            profile = o["profile"].str(),
            displayName = o["display_name"].str(),
        )
    }

    fun event(value: JsonElement?): GroupEvent? {
        val o = value.obj() ?: return null
        val roomId = o["room_id"].str() ?: return null
        val seq = o["seq"].exactInt()?.takeIf { it >= 1 } ?: return null
        return GroupEvent(
            roomId = roomId,
            seq = seq,
            eventId = o["event_id"].str().orEmpty(),
            kind = o["kind"].str() ?: "unknown",
            actor = actor(o["actor"]),
            payload = o["payload"].obj() ?: JsonObject(emptyMap()),
            createdAt = o["created_at"].num() ?: 0.0,
        )
    }

    fun room(value: JsonElement?): GroupRoom? {
        val o = value.obj() ?: return null
        val roomId = o["room_id"].str()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return GroupRoom(
            roomId = roomId,
            name = o["name"].str() ?: roomId,
            members = (o["members"] as? JsonArray)?.mapNotNull { member(it) }.orEmpty(),
            authorityGatewayId = o["authority_gateway_id"].str().orEmpty(),
            authorityEpoch = o["authority_epoch"].exactInt() ?: 1,
            revision = o["revision"].exactInt() ?: 0,
            createdAt = o["created_at"].num() ?: 0.0,
            updatedAt = o["updated_at"].num() ?: 0.0,
            disbandedAt = o["disbanded_at"].num(),
            latestSeq = o["latest_seq"].exactInt(),
        )
    }

    fun context(value: JsonElement?): GroupRoomContext? {
        val o = value.obj() ?: return null
        val raw = o["routing"].str()?.trim().orEmpty()
        val known = GroupRouting.fromWire(raw)
        val routing = known ?: GroupRouting.Everyone
        return GroupRoomContext(
            purpose = o["purpose"].str().orEmpty(),
            notes = o["notes"].str().orEmpty(),
            routing = routing,
            leadMemberId = if (routing == GroupRouting.Lead) o["lead_member_id"].str().orEmpty() else "",
            newerRouting = if (raw.isEmpty() || known != null) "" else raw,
        )
    }

    /** One `kind: "approval"` row of `pending_actions`; a row missing any part of its identity is skipped. */
    fun pendingApproval(action: JsonObject): GroupPendingApproval? {
        if (action["kind"].str() != "approval") return null
        val memberId = action["member_id"].str()?.takeIf { it.isNotEmpty() } ?: return null
        val taskId = action["task_id"].str()?.takeIf { it.isNotEmpty() } ?: return null
        val generation = action["execution_generation"].exactInt() ?: return null
        val approval = action["approval"].obj() ?: JsonObject(emptyMap())
        val requestId = (action["request_id"].str() ?: approval["request_id"].str())
            ?.takeIf { it.isNotEmpty() } ?: return null
        val offered = approval["choices"].strings().filter { it == "once" || it == "deny" }
        return GroupPendingApproval(
            memberId = memberId,
            taskId = taskId,
            executionGeneration = generation,
            requestId = requestId,
            command = approval["command"].str().orEmpty(),
            description = approval["description"].str().orEmpty(),
            choices = offered.ifEmpty { listOf("once", "deny") },
        )
    }

    fun driverStatus(value: JsonElement?, context: JsonElement? = null): GroupDriverStatus? {
        val o = value.obj() ?: return null
        val pending = (o["pending_actions"] as? JsonArray)?.mapNotNull { it.obj() }.orEmpty()
        val activity = (o["member_activity"] as? JsonArray)?.mapNotNull { row ->
            val task = row.obj() ?: return@mapNotNull null
            val memberId = task["member_id"].str()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            GroupMemberActivity(memberId, task["status"].str().orEmpty(), task["thread_id"].str())
        }
        return GroupDriverStatus(
            running = o["running"].bool() ?: false,
            working = o["working"].bool() ?: false,
            blocked = o["blocked"].bool() ?: false,
            pendingApprovals = pending.mapNotNull { pendingApproval(it) },
            memberActivity = activity,
            roomContext = context(context),
            routingModes = (o["routing_modes"] as? JsonArray)?.mapNotNull { it.str() },
            maxContinues = o["max_continues"].exactInt(),
            maxRounds = o["max_rounds"].exactInt()?.takeIf { it > 0 },
        )
    }

    fun logPage(result: JsonElement?): GroupLogPage? {
        val o = result.obj() ?: return null
        val latest = o["latest_seq"].exactInt() ?: return null
        val events = (o["events"] as? JsonArray)?.mapNotNull { event(it) }.orEmpty()
        val authority = o["authority"].obj() ?: JsonObject(emptyMap())
        return GroupLogPage(
            events = events,
            cursor = o["cursor"].exactInt() ?: events.lastOrNull()?.seq ?: 0,
            latestSeq = latest,
            hasMore = o["has_more"].bool() ?: false,
            authorityGatewayId = authority["gateway_id"].str().orEmpty(),
            authorityEpoch = authority["epoch"].exactInt() ?: 0,
        )
    }
}
