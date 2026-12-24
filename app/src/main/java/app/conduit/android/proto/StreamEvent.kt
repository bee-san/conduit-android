package app.conduit.android.proto

/** A parsed event from the Hermes gateway. */
sealed interface StreamEvent {
    val sessionId: String

    /**
     * An assistant segment begins. [turnId] is Hermes' `turn_id`: every
     * segment of one agent turn carries the same id, so a turn's segments
     * group into one message instead of a bubble per tool.
     */
    data class MessageStart(
        override val sessionId: String,
        val turnId: String? = null,
    ) : StreamEvent

    data class MessageDelta(
        override val sessionId: String,
        val text: String,
        val turnId: String? = null,
    ) : StreamEvent

    data class ReasoningDelta(override val sessionId: String, val text: String) : StreamEvent

    data class MessageComplete(
        override val sessionId: String,
        val messageId: String?,
        val content: String?,
        val status: String? = null,
    ) : StreamEvent

    data class ToolStart(
        override val sessionId: String,
        val name: String,
        val input: String?,
        val toolId: String?,
    ) : StreamEvent

    data class ToolComplete(
        override val sessionId: String,
        val name: String,
        val output: String?,
        val toolId: String?,
    ) : StreamEvent

    data class ApprovalRequest(override val sessionId: String, val approval: Approval) : StreamEvent

    /**
     * Hermes withdrew an approval: `request.cancel {method:"approval"}` (it
     * timed out, another surface answered it, or the turn ended). [requestId]
     * is the server request the card arrived as.
     */
    data class ApprovalWithdrawn(
        override val sessionId: String,
        val requestId: String,
        val reason: String? = null,
    ) : StreamEvent

    /**
     * Hermes asks the user a question mid-turn: a `clarify` server request
     * (or the legacy `clarify` / `clarify.request` event with the same payload).
     */
    data class ClarifyRequest(override val sessionId: String, val activity: ClarifyActivity) : StreamEvent

    /** A clarification expired: `request.cancel {method:"clarify"}` or `clarify.expire`. */
    data class ClarifyExpired(
        override val sessionId: String,
        val requestId: String,
        val reason: String? = null,
    ) : StreamEvent

    data class InputPromptRequest(override val sessionId: String, val activity: InputPromptActivity) : StreamEvent

    data class InputPromptExpired(override val sessionId: String, val requestId: String, val reason: String? = null) : StreamEvent

    /** The connect card Hermes waits on opened, moved on or settled (`connection.request` / `connection.update`). */
    data class Connection(override val sessionId: String, val activity: ConnectionActivity) : StreamEvent

    data class Busy(override val sessionId: String, val busy: Boolean) : StreamEvent

    /**
     * The gateway's own word on the chat's turn: `session.info` carries
     * `running` for the live session (`server.py:_session_info`). It is
     * authoritative — a compaction holds `running` and closes the edge with
     * `false` (`session_compression.py:248-269`), and a turn that ended while
     * this phone was away is only ever reported this way (iOS
     * `.sessionInfo` → `setRunning`, `AppState+StreamEvents.swift:778-803`).
     *
     * @param context the snapshot's window when it names one, so the ring
     *   learns the chat's fullness without waiting for a usage tick.
     * @param promptCache what the snapshot says about the prompt cache's
     *   deadline (`info.usage.cache_warm_until`, PromptCache.swift:53-60).
     */
    data class Running(
        override val sessionId: String,
        val running: Boolean,
        val context: ContextReading? = null,
        val promptCache: PromptCacheReading = PromptCacheReading.Unchanged,
    ) : StreamEvent

    /**
     * `context.update` / `session.context`: how full the chat's window is
     * (iOS `.contextUpdate`, StreamEventParser.swift:219-225).
     */
    data class ContextUpdated(
        override val sessionId: String,
        val percent: Double,
        val used: Int,
        val max: Int,
    ) : StreamEvent

    /**
     * `session.usage`: Hermes' usage tick on each model call and each idle
     * keep-alive, with the context window when it knows one and what it says
     * about the prompt cache's deadline (iOS `.usageTick`,
     * StreamEventParser.swift:227-247).
     */
    data class UsageTick(
        override val sessionId: String,
        val context: ContextReading?,
        val promptCache: PromptCacheReading,
    ) : StreamEvent

    /** Runtime model/provider/reasoning from `session.info`, `session.control.update`, or `session.usage`. */
    data class SessionRuntime(
        override val sessionId: String,
        val model: String? = null,
        val provider: String? = null,
        val reasoningEffort: String? = null,
        val fromUsage: Boolean = false,
    ) : StreamEvent

    /** The chat's goal, loop and heartbeat changed (`session.control.update` carries all three). */
    data class SessionControl(
        override val sessionId: String,
        val snapshot: SessionControlSnapshot,
    ) : StreamEvent

    data class Interrupted(override val sessionId: String) : StreamEvent

    data class Error(override val sessionId: String, val message: String) : StreamEvent

    data class TitleChanged(override val sessionId: String, val title: String) : StreamEvent

    data class SessionsChanged(override val sessionId: String) : StreamEvent

    /** The agent reacted to a message (`message.reaction`); the reaction is already persisted. */
    data class MessageReaction(
        override val sessionId: String,
        val rowId: Long,
        val reactions: List<app.conduit.android.proto.MessageReaction>,
        val role: String,
    ) : StreamEvent

    /** Hermes in-chat notice (`notification.show`; empty session = open chat's dashboard). */
    data class Notice(override val sessionId: String, val notice: HermesNotice) : StreamEvent

    /** Clears a keyed notice (`notification.clear`) in one chat or every chat. */
    data class NoticeClear(override val sessionId: String, val key: String, val everyChat: Boolean) : StreamEvent
}
