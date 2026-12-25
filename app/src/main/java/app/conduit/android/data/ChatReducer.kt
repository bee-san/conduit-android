package app.conduit.android.data

import app.conduit.android.data.tr
import app.conduit.android.proto.Approval
import app.conduit.android.proto.ApprovalStatus
import app.conduit.android.proto.ChatMessage
import app.conduit.android.proto.ClarifyActivity
import app.conduit.android.proto.ClarifyQuestion
import app.conduit.android.proto.ClarifyStatus
import app.conduit.android.proto.ConnectionActivity
import app.conduit.android.proto.HermesNotice
import app.conduit.android.proto.InputPromptActivity
import app.conduit.android.proto.InputPromptStatus
import app.conduit.android.proto.MessageReaction
import app.conduit.android.proto.Parse
import app.conduit.android.proto.ReactionResult
import app.conduit.android.proto.ReactionTarget
import app.conduit.android.proto.Role
import app.conduit.android.proto.StreamEvent
import app.conduit.android.proto.ToolStep

/**
 * Identity of one chat. `session.list` rows and `session.resume` / `session.create`
 * return the STORED id; once open, the chat has a LIVE id (`session_id` returned
 * by `session.resume` / `session.create`). `prompt.submit`, `session.interrupt`
 * and `approval.respond` use the LIVE id; events may carry either id.
 */
data class ChatIds(val live: String?, val stored: String)

/**
 * State of one open chat.
 *
 * @param streaming true while an assistant message is being built (a turn is
 *   in progress); message.start / first delta / tool event sets it, and
 *   message.complete / interrupted / error / busy(false) / running(false) clear it.
 *   Events arriving while NOT streaming (e.g. user opens a chat mid-reply or app
 *   reconnects mid-reply) start a new assistant message instead of dropping text
 *   or merging into a previous finished reply.
 */
data class ChatState(
    val messages: List<ChatMessage> = emptyList(),
    /**
     * A turn is in progress: the composer offers Stop. `message.complete`,
     * `interrupted`, `error`, `busy(false)`, and `session.info` `running(false)`
     * end it; a resume's `running` is the truth across a reconnect.
     */
    val busy: Boolean = false,
    val approval: Approval? = null,
    val error: String? = null,
    val streaming: Boolean = false,
    /**
     * The agent turn the live assistant message belongs to (`message.start`'s
     * `turn_id`). Hermes sends one id for every segment of a turn, so a tool
     * step does not start a bubble of its own. Cleared on turn-settling events
     * (`interrupted`, `error`, `busy(false)`, `running(false)`) and user sends.
     */
    val turnId: String? = null,
    /** Where the current segment's streamed words begin in the turn's message. */
    val segmentBase: Int = 0,
) {
    /**
     * Questions Hermes asked in this chat, in the order it asked them and
     * where in the transcript they sit: a card is its own transcript row (iOS'
     * `.clarify` message, `AppState+Clarify.swift:808-814`), never a panel
     * pinned under the newest reply.
     */
    val clarifies: List<ClarifyActivity>
        get() = messages.mapNotNull { it.clarify }

    /** Live-only private-input prompt cards in this chat, in transcript order. */
    val inputPrompts: List<InputPromptActivity>
        get() = messages.mapNotNull { it.inputPrompt }

    /** Live-only connect cards in this chat, in transcript order. */
    val connections: List<ConnectionActivity>
        get() = messages.mapNotNull { it.connection }

    companion object {
        val EMPTY = ChatState()
    }
}

/**
 * Pure chat-state reducer. A chat accepts an event if `event.sessionId` equals
 * EITHER its live or stored id; events for other sessions are ignored.
 */
object ChatReducer {

    /** Approval choices understood by the gateway: exactly once/session/always/deny. */
    val APPROVAL_CHOICES = listOf("once", "session", "always", "deny")

    fun reduce(s: ChatState, ids: ChatIds, e: StreamEvent): ChatState {
        val accepted = when (e) {
            is StreamEvent.Notice -> e.sessionId.isEmpty() || matches(ids, e.sessionId)
            is StreamEvent.NoticeClear -> e.everyChat || e.sessionId.isEmpty() || matches(ids, e.sessionId)
            else -> matches(ids, e.sessionId)
        }
        if (!accepted) return s
        return when (e) {
            is StreamEvent.MessageStart -> startStreaming(s, e.turnId)
            is StreamEvent.MessageDelta -> messageDelta(s, e.text, e.turnId)
            is StreamEvent.ReasoningDelta -> reasoningDelta(s, e.text)
            is StreamEvent.MessageComplete -> messageComplete(s, e)
            is StreamEvent.ToolStart -> toolStart(s, e)
            is StreamEvent.ToolComplete -> toolComplete(s, e)
            is StreamEvent.ApprovalRequest ->
                // A re-delivery of the card whose answer is already on the wire
                // must not re-arm it; a different approval still shows.
                if (s.approval?.status == ApprovalStatus.Submitting &&
                    s.approval.asksSameAs(e.approval)
                ) {
                    s
                } else {
                    s.copy(approval = e.approval)
                }
            is StreamEvent.ApprovalWithdrawn -> withdrawApproval(s, e.requestId, e.reason)
            is StreamEvent.Busy -> if (e.busy) s.copy(busy = true) else settleTurn(s)
            is StreamEvent.Running ->
                // The gateway's word on the turn outranks a local latch: a
                // resumed chat it no longer runs is idle, and a chat it holds
                // (a compaction) is busy until it says otherwise.
                if (e.running) s.copy(busy = true) else settleTurn(s)
            is StreamEvent.Interrupted -> settleTurn(s, clearApproval = true)
            is StreamEvent.Error -> settleTurn(s, error = e.message, clearApproval = true)
            is StreamEvent.TitleChanged -> s
            is StreamEvent.SessionsChanged -> s
            is StreamEvent.MessageReaction -> agentReaction(s, e)
            is StreamEvent.ClarifyRequest -> upsertClarify(s, e.activity)
            is StreamEvent.ClarifyExpired -> expireClarify(s, e.requestId, e.reason)
            is StreamEvent.InputPromptRequest -> upsertInputPrompt(s, e.activity)
            is StreamEvent.InputPromptExpired -> expireInputPrompt(s, e.requestId, e.reason)
            is StreamEvent.Connection -> applyConnection(s, e.activity)
            is StreamEvent.Notice -> {
                val chatId = ids.stored.ifBlank { ids.live.orEmpty() }
                if (chatId.isEmpty()) s else upsertNotice(s, chatId, e.notice).first
            }
            is StreamEvent.NoticeClear ->
                removeMessages(s, noticeClearChatIds(ids, e).mapTo(HashSet()) { HermesNotice.rowId(e.key, it) })
            // The context window, the prompt cache and the dock live outside the
            // transcript; ChatViewModel keeps them (plan 2, task 2.7).
            is StreamEvent.ContextUpdated, is StreamEvent.UsageTick, is StreamEvent.SessionRuntime,
            is StreamEvent.SessionControl -> s
        }
    }

    /** Upserts a Hermes notice, preserving a keyed row's timestamp and keeping an active streaming assistant tail last. */
    fun upsertNotice(
        s: ChatState,
        chatId: String,
        notice: HermesNotice,
        nowSeconds: Double = System.currentTimeMillis() / 1000.0,
    ): Pair<ChatState, ChatMessage> {
        val id = notice.rowId(chatId)
        val i = s.messages.indexOfFirst { it.id == id }
        if (i >= 0) {
            val updated = s.messages[i].copy(text = notice.text, detail = notice.detail, displayKind = notice.displayKind)
            return replaceMessage(s, i, updated) to updated
        }
        val row = ChatMessage(id, Role.System, notice.text, timestamp = nowSeconds, displayKind = notice.displayKind, detail = notice.detail)
        val nextMessages = if (s.streaming && s.messages.lastOrNull()?.role == Role.Assistant) {
            s.messages.dropLast(1) + row + s.messages.last()
        } else {
            s.messages + row
        }
        return s.copy(messages = nextMessages) to row
    }

    /** Removes transcript rows matching [ids], returning [s] unchanged if none matched. */
    fun removeMessages(s: ChatState, ids: Set<String>): ChatState =
        s.messages.filterNot { it.id in ids }.let { if (it.size == s.messages.size) s else s.copy(messages = it) }

    /** Chat ids whose keyed notice should be cleared by [e] given the open chat [ids]. */
    fun noticeClearChatIds(ids: ChatIds, e: StreamEvent.NoticeClear): Set<String> = buildSet {
        if (e.everyChat || e.sessionId.isEmpty() || matches(ids, e.sessionId)) {
            ids.stored.ifBlank { null }?.let(::add)
            ids.live?.ifBlank { null }?.let(::add)
        }
        e.sessionId.ifBlank { null }?.let(::add)
    }

    /**
     * Append the user's message, mark busy, clear any previous error.
     * @param pending a message held locally until the connection is back: it
     *   shows "Sends when connected" and does not mark the chat busy.
     */
    fun userSent(
        s: ChatState,
        text: String,
        pending: Boolean = false,
        localId: String? = null,
        attachments: List<Attachment> = emptyList(),
    ): ChatState {
        val id = localId ?: if (pending) "pending-" + (s.messages.size + 1) else "user-" + (s.messages.size + 1)
        val msg = ChatMessage(
            id = id,
            role = Role.User,
            text = text,
            timestamp = System.currentTimeMillis() / 1000.0,
            pending = pending,
            attachments = attachments,
        )
        // The user's words start the next turn: the segments that follow must
        // not fold into the reply above them.
        return s.copy(
            messages = s.messages + msg,
            busy = s.busy || !pending,
            error = null,
            turnId = null,
            segmentBase = 0,
        )
    }

    /** Append a local note the command or the app printed (iOS' `slash-` system rows). */
    fun systemNote(s: ChatState, text: String, id: String): ChatState {
        val msg = ChatMessage(
            id = id,
            role = Role.System,
            text = text,
            timestamp = System.currentTimeMillis() / 1000.0,
        )
        return s.copy(messages = s.messages + msg)
    }

    // --- turn timer ---

    /**
     * When the running turn began, in epoch millis (iOS `ChatView.turnStart`):
     * the last user message that starts a turn. A steer joins the running
     * turn and a held send hasn't started one. Null when none has a time, so
     * the working line counts from when it's drawn.
     */
    fun turnStartMillis(messages: List<ChatMessage>): Long? {
        val start = messages.lastOrNull {
            it.role == Role.User && it.displayKind != "steer" && !it.pending
        } ?: return null
        val ts = start.timestamp?.takeIf { it > 0 } ?: return null
        return (if (ts > 1e12) ts else ts * 1000).toLong()
    }

    // --- reactions ---

    /** Whether `message` can carry a tapback (iOS `canReact`): a reply with words, addressable. */
    fun canReact(s: ChatState, message: ChatMessage): Boolean =
        message.role == Role.Assistant &&
            message.text.any { !it.isWhitespace() } &&
            reactionTarget(s, message) != null

    /** Which row a reaction on [message] addresses, or null while it can't be addressed yet. */
    fun reactionTarget(s: ChatState, message: ChatMessage): ReactionTarget? {
        if (message.role != Role.Assistant) return null
        message.rowId?.let { return ReactionTarget.Row(it) }
        val newestAssistant = s.messages.lastOrNull { it.role == Role.Assistant }
        if (s.busy || newestAssistant?.id != message.id) return null
        return ReactionTarget.Newest("assistant")
    }

    /** `reactions` with the user's entry replaced by [userReaction] (or removed when null). */
    fun reactionsWithUser(
        reactions: List<MessageReaction>,
        userReaction: MessageReaction?,
    ): List<MessageReaction> {
        val index = reactions.indexOfFirst { it.isFromUser }
        val result = reactions.filterNot { it.isFromUser }.toMutableList()
        if (userReaction != null) {
            val at = if (index < 0) result.size else minOf(index, result.size)
            result.add(at, userReaction)
        }
        return result
    }

    /** Paint the user's pick at once (before `message.react` answers). */
    fun withUserReaction(s: ChatState, messageId: String, emoji: String?): ChatState {
        val idx = s.messages.indexOfFirst { it.id == messageId }
        if (idx < 0) return s
        val previous = s.messages[idx].reactions
        val picked = MessageReaction.applying(emoji, MessageReaction.USER_AUTHOR, previous)
            .firstOrNull { it.isFromUser }
        return replaceMessage(s, idx, s.messages[idx].copy(reactions = reactionsWithUser(previous, picked)))
    }

    /** Adopt the server's list for the row (and learn its durable id). */
    fun withReactionResult(s: ChatState, messageId: String, result: ReactionResult): ChatState {
        val idx = s.messages.indexOfFirst { it.id == messageId }
        if (idx < 0) return s
        return replaceMessage(s, idx, s.messages[idx].copy(rowId = result.rowId, reactions = result.reactions))
    }

    /** The agent's `message.reaction`: paint the full list on the row it names. */
    private fun agentReaction(s: ChatState, e: StreamEvent.MessageReaction): ChatState {
        val byRow = s.messages.indexOfFirst { it.rowId != null && it.rowId == e.rowId }
        if (byRow >= 0) {
            return replaceMessage(s, byRow, s.messages[byRow].copy(reactions = e.reactions))
        }
        val role = when (e.role) {
            "assistant" -> Role.Assistant
            "user" -> Role.User
            else -> return s
        }
        val idx = s.messages.indexOfLast { it.role == role && it.rowId == null }
        if (idx < 0) return s
        return replaceMessage(s, idx, s.messages[idx].copy(rowId = e.rowId, reactions = e.reactions))
    }

    private fun replaceMessage(s: ChatState, idx: Int, message: ChatMessage): ChatState {
        val list = s.messages.toMutableList()
        list[idx] = message
        return s.copy(messages = list)
    }

    // --- approval (approval fix) ---

    /**
     * A tap: the card stops taking taps while its answer is on the wire, so a
     * second tap can never send the same answer twice (iOS `.submitting`,
     * `AppState+Clarify.swift:1679`).
     */
    fun beginApprovalAnswer(s: ChatState): ChatState {
        val approval = s.approval ?: return s
        if (approval.status != ApprovalStatus.Pending) return s
        return s.copy(approval = approval.copy(status = ApprovalStatus.Submitting, notice = null))
    }

    /**
     * `request.cancel {method:"approval"}`: Hermes withdrew the request (timeout,
     * another surface answered it, or the turn ended). The card stays and says
     * why, as iOS' expired card does (`AppState+Clarify.swift:1236`); only the
     * card the withdrawn request asked is touched.
     */
    fun withdrawApproval(s: ChatState, requestId: String, reason: String?): ChatState {
        val approval = s.approval ?: return s
        if (reason == Parse.APPROVAL_SETTLED) {
            // The authority's `approval.settled` names its prompt
            // (`session_pending_controls.py:72-73, 94-95`): whoever answered
            // (this card, Telegram) or ended it, nothing waits, so the card goes
            // without a notice, even one whose answer is in flight (iOS forgets
            // a settled prompt too, `HermesClient.swift:4771`).
            return if (approval.serverRequestId == null && approval.requestId == requestId) {
                s.copy(approval = null)
            } else {
                s
            }
        }
        if (approval.serverRequestId != requestId) return s
        if (approval.status == ApprovalStatus.Expired) return s
        return s.copy(
            approval = approval.copy(status = ApprovalStatus.Expired, notice = withdrawnNotice(reason)),
        )
    }

    /** iOS' words for a withdrawn approval card (`AppState+Clarify.swift:1242`). */
    private fun withdrawnNotice(reason: String?): String = when (reason) {
        "resolved" -> tr("This approval was answered elsewhere.")
        "timeout" -> tr("This approval is no longer active — Hermes timed it out and continued.")
        else -> tr("This approval is no longer active.")
    }

    // --- clarify (plan 2, task 2.4) ---

    /**
     * A clarify request arrives (or is replayed): upsert its card where it was
     * asked. Local answered/submitting/expired state is strictly newer than a
     * replayed pending event, so a re-delivery never re-arms a question
     * (iOS `applyClarifyActivity`, `AppState+Clarify.swift:725`).
     */
    fun upsertClarify(s: ChatState, activity: ClarifyActivity): ChatState {
        val index = s.messages.indexOfFirst { it.clarify?.requestId == activity.requestId }
        if (index >= 0) {
            val existing = s.messages[index].clarify ?: activity
            val merged = mergeClarify(existing, activity)
            val list = s.messages.toMutableList()
            list[index] = s.messages[index].copy(text = merged.displayQuestion, clarify = merged)
            return s.copy(messages = list)
        }
        // The row lands below the words streamed before the question. The
        // segment ends here, so the reply after it is a message of its own
        // below the card rather than text that carries the card down with it
        // (iOS flushes the streaming partial first, AppState+Clarify.swift:800-807).
        val row = ChatMessage(
            id = "clarify-" + activity.requestId,
            role = Role.Clarify,
            text = activity.displayQuestion,
            timestamp = System.currentTimeMillis() / 1000.0,
            clarify = activity,
        )
        return s.copy(messages = s.messages + row, streaming = false, segmentBase = 0)
    }

    private fun mergeClarify(existing: ClarifyActivity, incoming: ClarifyActivity): ClarifyActivity {
        var merged = incoming.copy(isExpired = incoming.isExpired || existing.isExpired)
        if (existing.isExpired && merged.error.isNullOrEmpty()) merged = merged.copy(error = existing.error)
        val incomingIds = incoming.questions.map { it.id }.toSet()
        val questions = incoming.questions.map { question ->
            val prior = existing.questions.firstOrNull { it.id == question.id }
            when {
                prior == null -> question
                prior.status == ClarifyStatus.Answered ||
                    prior.status == ClarifyStatus.Submitting ||
                    prior.status == ClarifyStatus.Expired -> question.copy(status = prior.status, answer = prior.answer)
                else -> question
            }
        } + existing.questions.filterNot { it.id in incomingIds }
        return markExpired(merged.copy(questions = questions))
    }

    /**
     * `request.cancel {method:"clarify"}` / `clarify.expire`: unanswered
     * questions stop accepting answers and a late answer can no longer make
     * the request read as answered. `resolved` is an answer, never an expiry.
     */
    fun expireClarify(s: ChatState, requestId: String, reason: String?): ChatState {
        val index = s.messages.indexOfFirst { it.clarify?.requestId == requestId }
        if (index < 0) return s
        val activity = s.messages[index].clarify ?: return s
        if (activity.isExpired) return s
        if (reason == "resolved") {
            if (activity.questions.any { it.status == ClarifyStatus.Submitting }) return s
            if (activity.questions.all { it.status == ClarifyStatus.Answered }) return s
        }
        val expired = activity.copy(
            isExpired = true,
            error = ClarifyActivity.expiredNotice(activity.questions.size, reason),
        )
        val list = s.messages.toMutableList()
        list[index] = s.messages[index].copy(clarify = markExpired(expired))
        return s.copy(messages = list)
    }

    /** Marks an in-flight answer; unchanged when the question wasn't answerable (so a tap can't send twice). */
    fun beginClarifyAnswer(s: ChatState, requestId: String, questionId: String): ChatState =
        updateClarifyQuestion(s, requestId, questionId) {
            if (it.isAnswerable) it.copy(status = ClarifyStatus.Submitting, error = null) else it
        }

    /** A form's fields go out together: every answerable question reads Sending at once. */
    fun beginClarifyForm(s: ChatState, requestId: String): ChatState = updateClarify(s, requestId) { activity ->
        if (!activity.needsAnswer) {
            activity
        } else {
            activity.copy(
                questions = activity.questions.map {
                    if (it.isAnswerable) it.copy(status = ClarifyStatus.Submitting, error = null) else it
                },
            )
        }
    }

    /**
     * The gateway took an answer. Siblings are reconciled only on an
     * explicit [remaining] list; an omitted field carries no sibling
     * information at all (iOS `applyClarifyResponseOutcome`).
     */
    fun settleClarifyAnswer(
        s: ChatState,
        requestId: String,
        questionId: String,
        answer: String,
        remaining: List<String>?,
    ): ChatState = updateClarify(s, requestId) { activity ->
        if (activity.isExpired) {
            activity
        } else {
            val open = remaining?.toSet()
            activity.copy(
                questions = activity.questions.map { question ->
                    when {
                        question.id == questionId ->
                            question.copy(status = ClarifyStatus.Answered, answer = answer, error = null)
                        open != null && question.status == ClarifyStatus.Pending && question.id !in open ->
                            question.copy(status = ClarifyStatus.Answered, answer = null)
                        else -> question
                    }
                },
            )
        }
    }

    /** An answer that wasn't taken: only this question can be answered again. */
    fun failClarifyAnswer(s: ChatState, requestId: String, questionId: String, message: String): ChatState =
        updateClarifyQuestion(s, requestId, questionId) {
            it.copy(status = ClarifyStatus.Error, answer = null, error = message)
        }

    private fun markExpired(activity: ClarifyActivity): ClarifyActivity {
        if (!activity.isExpired) return activity
        val questions = activity.questions.map {
            if (it.status == ClarifyStatus.Answered) it
            else it.copy(status = ClarifyStatus.Expired, error = null)
        }
        val error = activity.error?.takeIf { it.isNotEmpty() }
            ?: ClarifyActivity.expiredNotice(questions.size, null)
        return activity.copy(questions = questions, error = error)
    }

    private fun updateClarify(
        s: ChatState,
        requestId: String,
        f: (ClarifyActivity) -> ClarifyActivity,
    ): ChatState {
        val index = s.messages.indexOfFirst { it.clarify?.requestId == requestId }
        if (index < 0) return s
        val row = s.messages[index]
        val activity = row.clarify ?: return s
        val next = f(activity)
        val list = s.messages.toMutableList()
        list[index] = row.copy(text = next.displayQuestion, clarify = next)
        return s.copy(messages = list)
    }

    private fun updateClarifyQuestion(
        s: ChatState,
        requestId: String,
        questionId: String,
        f: (ClarifyQuestion) -> ClarifyQuestion,
    ): ChatState = updateClarify(s, requestId) { activity ->
        activity.copy(questions = activity.questions.map { if (it.id == questionId) f(it) else it })
    }

    // --- private-input prompts (sudo / secret / vault.*) ---

    /** Upserts a live-only private-input card; never re-arms settled or active-submitting cards. */
    fun upsertInputPrompt(
        s: ChatState,
        activity: InputPromptActivity,
        authoritative: Boolean = false,
        activeSubmissions: Set<String> = emptySet(),
    ): ChatState {
        val index = s.messages.indexOfFirst { it.inputPrompt?.requestId == activity.requestId }
        if (index >= 0) {
            val cur = s.messages[index].inputPrompt ?: return s
            val orphaned = authoritative && cur.status == InputPromptStatus.Submitting && activity.requestId !in activeSubmissions
            return if (cur.isAnswerable || orphaned) replaceMessage(s, index, s.messages[index].copy(text = activity.title, inputPrompt = activity)) else s
        }
        val entry = if (activity.requestId in activeSubmissions) activity.copy(status = InputPromptStatus.Submitting, error = null) else activity
        val row = ChatMessage("input-prompt-${activity.requestId}", Role.InputPrompt, entry.title, timestamp = System.currentTimeMillis() / 1000.0, inputPrompt = entry)
        return s.copy(messages = s.messages + row, streaming = false, segmentBase = 0)
    }

    fun beginInputPromptAnswer(s: ChatState, requestId: String): ChatState =
        transitionInputPrompt(s, requestId, InputPromptStatus.Submitting, null) { it.isAnswerable }

    fun settleInputPromptAnswer(s: ChatState, requestId: String, skipped: Boolean): ChatState =
        transitionInputPrompt(s, requestId, if (skipped) InputPromptStatus.Skipped else InputPromptStatus.Submitted, null) {
            it.status == InputPromptStatus.Submitting
        }

    fun failInputPromptAnswer(s: ChatState, requestId: String, message: String): ChatState =
        transitionInputPrompt(s, requestId, InputPromptStatus.Error, message) { it.status == InputPromptStatus.Submitting }

    fun expireInputPrompt(s: ChatState, requestId: String, reason: String?, forceSubmitting: Boolean = false): ChatState =
        transitionInputPrompt(s, requestId, InputPromptStatus.Expired, InputPromptActivity.withdrawnNotice(reason)) {
            it.isAnswerable || (forceSubmitting && it.status == InputPromptStatus.Submitting)
        }

    private fun transitionInputPrompt(
        s: ChatState,
        requestId: String,
        status: InputPromptStatus,
        error: String?,
        whenCurrent: (InputPromptActivity) -> Boolean,
    ): ChatState {
        val index = s.messages.indexOfFirst { it.inputPrompt?.requestId == requestId }
        val current = s.messages.getOrNull(index)?.inputPrompt?.takeIf(whenCurrent) ?: return s
        val next = current.copy(status = status, error = error)
        return replaceMessage(s, index, s.messages[index].copy(text = next.title, inputPrompt = next))
    }

    // --- connect cards (connection.request) ---

    /** Opens a connect card or moves it on. An operation that settled before this phone showed it opens none. */
    fun applyConnection(s: ChatState, activity: ConnectionActivity): ChatState {
        if (s.connections.any { it.opId == activity.opId }) {
            return updateConnection(s, activity.opId) { activity.over(it) ?: it }
        }
        if (activity.settled) return s
        val row = ChatMessage("connection-${activity.opId}", Role.Connection, activity.title, timestamp = System.currentTimeMillis() / 1000.0, connection = activity)
        return s.copy(messages = s.messages + row, streaming = false, segmentBase = 0)
    }

    fun updateConnection(s: ChatState, opId: String, f: (ConnectionActivity) -> ConnectionActivity): ChatState {
        val index = s.messages.indexOfFirst { it.connection?.opId == opId }
        val next = s.messages.getOrNull(index)?.connection?.let(f) ?: return s
        return replaceMessage(s, index, s.messages[index].copy(text = next.title, connection = next))
    }

    // --- event matching ---

    private fun matches(ids: ChatIds, sessionId: String): Boolean =
        sessionId == ids.live || sessionId == ids.stored

    private fun ChatMessage.isEmptyAssistantShell(): Boolean =
        role == Role.Assistant &&
            text.isEmpty() &&
            reasoning.isNullOrEmpty() &&
            tools.isEmpty() &&
            clarify == null &&
            attachments.isEmpty() &&
            reactions.isEmpty() &&
            rowId == null

    private fun settleTurn(
        s: ChatState,
        error: String? = s.error,
        clearApproval: Boolean = false,
    ): ChatState {
        val last = s.messages.lastOrNull()
        val settledMessages = when {
            last == null || last.role != Role.Assistant -> s.messages
            last.isEmptyAssistantShell() -> s.messages.dropLast(1)
            last.tools.any { !it.done } -> s.messages.dropLast(1) +
                last.copy(tools = last.tools.map { if (it.done) it else it.copy(done = true) })
            else -> s.messages
        }
        return s.copy(
            messages = settledMessages,
            busy = false,
            streaming = false,
            error = error,
            approval = if (clearApproval) null else s.approval,
            segmentBase = 0,
            turnId = null,
        )
    }

    // --- message streaming ---

    /**
     * A segment begins: a new turn appends an empty assistant message, a
     * later segment of the turn already running continues that message, so
     * one turn draws one Hermes header (iOS draws one reply per turn and
     * gives its steps rows of their own, `ChatView.swift:1649-1675`).
     */
    private fun startStreaming(s: ChatState, turnId: String?): ChatState {
        if (continuesTurn(s, turnId) && s.messages.lastOrNull()?.role == Role.Assistant) {
            return s.copy(
                streaming = true,
                busy = true,
                turnId = turnId ?: s.turnId,
                segmentBase = s.messages.last().text.length,
            )
        }
        val msg = ChatMessage(id = newLiveId(s.messages), role = Role.Assistant, text = "", timestamp = System.currentTimeMillis() / 1000.0)
        return s.copy(
            messages = s.messages + msg,
            streaming = true,
            busy = true,
            turnId = turnId ?: s.turnId,
            segmentBase = 0,
        )
    }

    /**
     * Whether [turnId] names the turn whose assistant message sits last. A
     * start that omits the id while a turn is known (an older host) still
     * continues it: the turn ends only with the user's next words.
     */
    private fun continuesTurn(s: ChatState, turnId: String?): Boolean =
        when {
            turnId != null -> turnId == s.turnId
            else -> s.turnId != null
        }

    /**
     * The message the segment writes into, appending one when it starts
     * outside a known turn, or after a question row that ended the segment. A
     * turn's segment after its tool steps continues the same message (the
     * steps stay on it), rather than a bubble of its own.
     */
    private fun ensureStreaming(s: ChatState, turnId: String?): ChatState = when {
        s.streaming && s.messages.lastOrNull()?.role == Role.Assistant -> s
        continuesTurn(s, turnId) && s.messages.lastOrNull()?.role == Role.Assistant -> s.copy(
            streaming = true,
            segmentBase = s.messages.last().text.length,
            turnId = turnId ?: s.turnId,
        )
        else -> startStreaming(s, turnId)
    }

    private fun messageDelta(s: ChatState, text: String, turnId: String?): ChatState {
        if (text.isEmpty()) return s
        val base = ensureStreaming(s, turnId)
        // A turn first seen mid-reply (a reconnect) learns its id here, so its
        // later steps stay on this message.
        val named = if (base.turnId == null && turnId != null) base.copy(turnId = turnId) else base
        return updateLastAssistant(named) { it.copy(text = it.text + text) }
    }

    private fun reasoningDelta(s: ChatState, text: String): ChatState {
        if (text.isEmpty()) return s
        val base = ensureStreaming(s, s.turnId)
        return updateLastAssistant(base) { it.copy(reasoning = (it.reasoning ?: "") + text) }
    }

    private fun messageComplete(s: ChatState, e: StreamEvent.MessageComplete): ChatState {
        var msgs = s.messages
        val last = msgs.lastOrNull()
        if (s.streaming && last?.role == Role.Assistant) {
            // A segment's final words replace what it streamed; words from an
            // earlier segment of the same turn stay above them.
            val idx = msgs.lastIndex
            val previous = last!!.text.take(s.segmentBase.coerceIn(0, last.text.length))
            val text = when (val content = e.content) {
                null -> last.text
                else -> joinSegments(previous, content)
            }
            val id = e.messageId?.takeIf { it.isNotBlank() } ?: last.id
            msgs = msgs.toMutableList().also { it[idx] = last.copy(id = id, text = text) }
        } else if (e.content != null) {
            if (s.turnId != null && last?.role == Role.Assistant) {
                // The turn's words after a step whose own completion carried none.
                msgs = msgs.toMutableList().also {
                    it[it.lastIndex] = last.copy(text = joinSegments(last.text, e.content))
                }
            } else if (last?.role != Role.Assistant || last.text != e.content) {
                // Not streaming + content: append a new assistant message;
                // never merge into a finished reply. A completion whose words
                // the transcript already ends with is that reply settling, not
                // a second one (a turn that ended while its resume answer was
                // on the way).
                val id = e.messageId?.takeIf { it.isNotBlank() } ?: newLiveId(msgs)
                msgs = msgs + ChatMessage(id = id, role = Role.Assistant, text = e.content, timestamp = System.currentTimeMillis() / 1000.0)
            }
        }
        // status "interrupted"/"error" sets busy=false like Interrupted; complete ends the turn
        val ended = e.status == "interrupted" || e.status == "error"
        return s.copy(
            messages = msgs,
            streaming = false,
            busy = false,
            approval = null,
            segmentBase = 0,
            turnId = if (ended) null else s.turnId,
        )
    }

    /** Segment words a paragraph apart, as [Parse] joins a turn re-read from Hermes. */
    private fun joinSegments(earlier: String, later: String): String = when {
        earlier.isEmpty() -> later
        later.isEmpty() -> earlier
        // A turn re-read mid-flight can already end with these words: never
        // twice (iOS `sameTurnReplyIndex`).
        "\n\n${earlier.trim()}".endsWith("\n\n${later.trim()}") -> earlier
        earlier.endsWith("\n") -> earlier + later
        else -> earlier + "\n\n" + later
    }

    // --- tool steps ---

    private fun toolStart(s: ChatState, e: StreamEvent.ToolStart): ChatState {
        val step = ToolStep(id = e.toolId, name = e.name, input = e.input, output = null, done = false)
        // A running turn's step belongs to its reply; without a turn it never
        // attaches to an earlier finished reply.
        val base = ensureStreaming(s, s.turnId)
        return updateLastAssistant(base) { it.copy(tools = it.tools + step) }
    }

    private fun toolComplete(s: ChatState, e: StreamEvent.ToolComplete): ChatState {
        val base = ensureStreaming(s, s.turnId)
        return updateLastAssistant(base) { a ->
            val tools = a.tools.toMutableList()
            val idx = tools.indexOfLast { t -> t.id != null && t.id == e.toolId && !t.done }
                .takeIf { it >= 0 }
                ?: tools.indexOfLast { !it.done }.takeIf { it >= 0 }
            if (idx != null) {
                val t = tools[idx]
                tools[idx] = t.copy(
                    output = e.output ?: t.output,
                    done = true,
                    name = e.name.ifEmpty { t.name },
                )
            } else {
                tools += ToolStep(id = e.toolId, name = e.name, input = null, output = e.output, done = true)
            }
            a.copy(tools = tools)
        }
    }

    // --- helpers ---

    /** Apply [f] to the current streaming assistant message (last message). */
    private fun updateLastAssistant(s: ChatState, f: (ChatMessage) -> ChatMessage): ChatState {
        val msgs = s.messages
        if (msgs.isEmpty()) return s
        val idx = msgs.lastIndex
        val list = msgs.toMutableList()
        list[idx] = f(list[idx])
        return s.copy(messages = list)
    }

    private fun newLiveId(messages: List<ChatMessage>): String =
        "live-" + (messages.count { it.id.startsWith("live-") } + 1)
}
