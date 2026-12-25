package app.conduit.android.proto

import app.conduit.android.data.Attachment

/** One chat row from `session.list`. */
data class SessionSummary(
    val id: String,
    val title: String,
    val preview: String?,
    val updatedAt: Double?,
    val profile: String?,
    val archived: Boolean,
    /** Hermes' `pinned` flag on the row (a host older than the flag reports none). */
    val pinned: Boolean = false,
    /** The session's model, the row's second line when it has no preview (iOS `v2RowPreview`). */
    val model: String? = null,
    /** Hermes' `source` for the row; `cron` marks a scheduled run (iOS `SessionSource`, `Models.swift:33-73`). */
    val source: String? = null,
    /**
     * Chat list read flag (`unread` on dashboard rows, docs/protocol/plan2.md
     * §12; iOS `SessionSummary.isUnread`, Models.swift:1306-1309). Nil when the
     * listing didn't carry it.
     */
    val unread: Boolean? = null,
    /**
     * The host's newest-message preview (`last_message_preview`), when it
     * sends one: unlike [preview] (the first prompt), it follows the chat.
     * Nil on today's hosts; the list then falls back to the newest message
     * in the phone's saved copy (issue #150).
     */
    val lastMessagePreview: String? = null,
    /** Positive read time for a single stored chat. Zero is an explicit unread mark. */
    val lastReadAt: Double? = null,
    /** Running and approval hints still use Hermes' activity even when only tools ran. */
    val hasUnreadActivity: Boolean = unread == true,
    /** The first segment of a compacted chat (`_lineage_root_id`): its id changes with every compaction, this doesn't. */
    val lineageRootId: String? = null,
    /** Every segment of a compacted chat (`_lineage_ids`), any of which can stand for it. */
    val lineageIds: List<String> = emptyList(),
) {
    /** The id the chat is kept under outside Hermes, its lineage root (iOS `SessionPinSync.pinID`). */
    val pinId: String get() = lineageRootId?.trim()?.takeIf { it.isNotEmpty() } ?: id

    /** Every id the chat may have been kept under (iOS `SessionPinSync.pinIDs`). */
    val pinIds: Set<String> get() = LinkedHashSet<String>().apply { add(pinId); add(id); addAll(lineageIds) }
}

/** The identity a session PATCH/DELETE carries (`GET …/mutation-snapshot`). */
data class MutationIdentity(
    val revision: Long,
    val generation: Long?,
    val requestId: String,
)

/** What a session mutation answered. */
data class SessionMutationResult(
    val revision: Long?,
    val pinned: Boolean?,
    val archived: Boolean?,
)

/** One transcript message role. */
enum class Role { User, Assistant, System, Clarify, InputPrompt, Connection }

/** One tool invocation inside an assistant message. */
data class ToolStep(
    val id: String?,
    val name: String,
    val input: String?,
    val output: String?,
    val done: Boolean,
)

/**
 * One emoji reaction on a message (Hermes `MessageReaction`, persisted in the
 * row's `display_metadata.reactions`). Tapback rules: one reaction per author,
 * the same emoji again retracts it, a different one replaces it.
 */
data class MessageReaction(
    val emoji: String,
    val author: String,
    val at: Double? = null,
) {
    val isFromUser: Boolean get() = author == USER_AUTHOR

    companion object {
        const val USER_AUTHOR = "user"
        const val AGENT_AUTHOR = "agent"

        /** The six reactions the picker offers, in order. */
        val tapbacks = listOf("👍", "👎", "❤️", "😂", "😮", "😢")

        /** `reactions` after `author` picks `emoji` (null clears), same Tapback rules as Hermes. */
        fun applying(
            emoji: String?,
            author: String,
            to: List<MessageReaction>,
            at: Double = System.currentTimeMillis() / 1000.0,
        ): List<MessageReaction> {
            val previous = to.firstOrNull { it.author == author }
            val result = to.filterNot { it.author == author }.toMutableList()
            if (!emoji.isNullOrEmpty() && previous?.emoji != emoji) {
                result += MessageReaction(emoji = emoji, author = author, at = at)
            }
            return result
        }
    }
}

/** One transcript message. */
data class ChatMessage(
    val id: String,
    val role: Role,
    val text: String,
    val reasoning: String? = null,
    val tools: List<ToolStep> = emptyList(),
    val timestamp: Double? = null,
    /** Durable Hermes row id (`row_id`), the target `message.react` names. */
    val rowId: Long? = null,
    val reactions: List<MessageReaction> = emptyList(),
    /** A message held locally until the connection is back ("Sends when connected"). */
    val pending: Boolean = false,
    /** Non-null when a background outbox send failed permanently (never persisted in chat cache). */
    val sendFailedError: String? = null,
    /**
     * A clarification row: Hermes' question, drawn in the transcript where it
     * was asked (iOS' `.clarify` row, `AppState+Clarify.swift:808-814`).
     */
    val clarify: ClarifyActivity? = null,
    /** Live-only private-input prompt (`sudo`, `secret`, `vault.*`), never written to disk cache. */
    val inputPrompt: InputPromptActivity? = null,
    /** Live-only connect card (`connection.request`), never written to disk cache. */
    val connection: ConnectionActivity? = null,
    /**
     * The files this message carried when it was sent from this phone. iOS
     * `ChatMessage.attachments` (`Models.swift`), drawn under the bubble's
     * words (`UserAttachmentPreviews`, ChatView.swift:2330-2375).
     */
    val attachments: List<Attachment> = emptyList(),
    /**
     * Hermes' synthetic display kind when one rerouted or tagged this row
     * (iOS `ChatMessage.displayKind`, HermesClient.swift:6890): a known
     * synthetic kind, `steer`, or `content_refused`; null for ordinary rows.
     */
    val displayKind: String? = null,
    /** A notice's longer explanation (`conduit.notice.*`), shown when the row is opened. */
    val detail: String? = null,
    /** Gateway submission identity (`submission_id` / `submissionId`) echoed on resumed user rows when supported. */
    val submissionId: String? = null,
)

/** Where a reaction is addressed: a durable row, else the newest row of a role. */
sealed interface ReactionTarget {
    data class Row(val rowId: Long) : ReactionTarget
    data class Newest(val role: String) : ReactionTarget
}

/** `message.react` result: the row it landed on and the row's full reaction list. */
data class ReactionResult(val rowId: Long, val reactions: List<MessageReaction>)

/** `session.redirect`'s gateway status (unknown reads as rejected, as on iOS). */
enum class RedirectOutcome { Redirected, Queued, Rejected }

/** One slash command from `commands.catalog`, merged with Conduit's built-ins. */
data class SlashCommand(
    val name: String,
    val aliases: List<String> = emptyList(),
    val description: String = "",
    val category: String? = null,
)

/** A loaded slash catalog: the commands and Hermes' subcommand words. */
data class SlashCatalog(
    val commands: List<SlashCommand>,
    val subcommands: Map<String, List<String>> = emptyMap(),
)

/** A typed slash command: `/title Rename` -> name "title", argument "Rename". */
data class SlashInvocation(val name: String, val argument: String, val cleaned: String)

/** Parsed action returned by `slash.exec` or `command.dispatch`. */
sealed interface SlashExecResult {
    data class Print(val text: String) : SlashExecResult
    data class Send(val message: String) : SlashExecResult
    data class Prefill(val message: String? = null, val notice: String? = null) : SlashExecResult
    data class Alias(val target: String) : SlashExecResult
    data object Empty : SlashExecResult

    val printedText: String? get() = (this as? Print)?.text ?: (this as? Prefill)?.notice
}

/** Where an approval card is: answerable, its answer on the wire, or withdrawn by Hermes. */
enum class ApprovalStatus { Pending, Submitting, Expired }

/**
 * What became of a chat approval answer (iOS `ApprovalResponseOutcome`,
 * `HermesClient.swift:4684-4694`). Each one settles the card: only a thrown
 * error leaves it answerable.
 */
enum class ApprovalRespondOutcome {
    Accepted,

    /** The authority's `already_resolved`: another surface answered first. */
    AnsweredElsewhere,

    /** The turn that asked has ended (`stale_generation`): nothing waits any more. */
    Ended,
}

/** A pending command approval. */
data class Approval(
    val sessionId: String,
    /** The approval queue's own id (`request_id`), which `approval.respond` keys on. */
    val requestId: String,
    val command: String,
    val description: String?,
    /**
     * The server request (`srq-…`) the approval arrived as, while it is still
     * open; null for one restored from a resume's `pending_approval`, which has
     * no live request left to answer.
     */
    val serverRequestId: String? = null,
    val status: ApprovalStatus = ApprovalStatus.Pending,
    /** Why a withdrawn card can no longer be answered (`request.cancel`). */
    val notice: String? = null,
    /**
     * The sha256 of [command], when this card was fed from a notification's
     * decision rather than a live chat: the host's `POST /waiting/approval`
     * names the command it showed by it, as a notification's Approve does.
     */
    val commandSha: String? = null,
    /**
     * This card answers through the host plugin's `POST /waiting/approval`
     * (its [sessionId] is the decision's `session_key`), not the chat's
     * `approval.respond`: its chat could not be resumed (a bot workstream's
     * approval-hook id names no stored session), so the card was drawn from
     * the push/`/waiting` row instead (issue #145).
     */
    val answerViaWaitingPost: Boolean = false,
    /**
     * The turn that asked, when the session authority did
     * (`execution_generation` on a canonical `approval.request` /
     * resume `prompts[]`, `session_pending_controls.py:19-39`): such a card
     * answers with `approval.respond {session_id, execution_generation,
     * prompt_id, choice}`. Null for the TUI gateway's approvals.
     */
    val executionGeneration: Long? = null,
    /**
     * The choices the authority accepts for this prompt (`["once","deny"]`
     * plus `session`/`always` when allowed); any other is refused as
     * `invalid_params`. Null when the payload names none: every button shows.
     */
    val choices: List<String>? = null,
) {
    /**
     * Whether this card still asks what [other] asked — the same request, the
     * same command and explanation (iOS `ApprovalActivity.asksSameAs`). Status
     * and notice are progress, not the question.
     */
    fun asksSameAs(other: Approval): Boolean =
        requestId == other.requestId &&
            serverRequestId == other.serverRequestId &&
            command == other.command &&
            description == other.description
}
