package app.conduit.android.proto

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import app.conduit.android.data.AttachmentText
import app.conduit.android.data.SessionAuthority
import app.conduit.android.data.SessionSource
import app.conduit.android.data.SplitPrompt
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import java.util.Locale

/** Pure parsers from Hermes wire JSON into protocol models. */
object Parse {
    /**
     * [StreamEvent.ApprovalWithdrawn.reason] for an authority's
     * `approval.settled`: the prompt is over, so its card goes rather than
     * staying with a notice.
     */
    const val APPROVAL_SETTLED = "settled"

    /** What a saved call's row ends with (voice_calls.py VOICE_END_REASON). */
    private const val VOICE_CALL_END_REASON = "conduit_voice"


    // ------------------------------------------------------------------
    // session.list
    // ------------------------------------------------------------------

    fun sessions(result: JsonElement): List<SessionSummary> {
        val rows = when (result) {
            is JsonArray -> result
            is JsonObject -> result["sessions"] as? JsonArray ?: return emptyList()
            else -> return emptyList()
        }
        return rows.mapNotNull { row ->
            val obj = row as? JsonObject ?: return@mapNotNull null
            val id = nonBlank(stringOf(obj["id"])) ?: return@mapNotNull null
            SessionSummary(
                id = id,
                title = stringOf(obj["title"]) ?: "",
                preview = stringOf(obj["preview"]),
                lastMessagePreview = nonBlank(stringOf(obj["last_message_preview"])),
                updatedAt = numberOf(obj["updated_at"])
                    ?: numberOf(obj["started_at"])
                    ?: numberOf(obj["last_active"]),
                profile = nonBlank(stringOf(obj["profile"])),
                archived = boolOf(obj["archived"])
                    ?: boolOf(obj["is_archived"])
                    ?: boolOf(obj["isArchived"])
                    ?: false,
                pinned = boolOf(obj["pinned"])
                    ?: boolOf(obj["is_pinned"])
                    ?: boolOf(obj["isPinned"])
                    ?: false,
                model = nonBlank(stringOf(obj["model"])),
                source = sessionSource(obj),
                unread = boolOf(obj["unread"])
                    ?: boolOf(obj["isUnread"])
                    ?: boolOf(obj["is_unread"]),
                lineageRootId = nonBlank(stringOf(obj["_lineage_root_id"])),
                lineageIds = lineageIds(obj),
            )
        }
    }

    /**
     * One page of the dashboard's profile-scoped listing
     * (`GET /api/profiles/sessions`, `web_routers/profiles.py:570-664`) as
     * [SessionSummary] rows.
     *
     * The gateway's `session.list` reads the main DB, which on a host serving
     * several profiles says nothing for one of them (iOS `HermesClient.swift:25`),
     * so the chat list reads this route instead. Every row is tagged with its
     * owning `profile`, and iOS keeps only the requested profile's rows, and
     * only those holding a message (`dashboardOwnedSessions`,
     * AppState+SessionCatalog.swift:804-816).
     *
     * @param answer the route's `{ "sessions": [...] }`.
     * @param profile the profile whose rows to keep.
     */
    fun dashboardSessions(answer: JsonObject, profile: String): List<SessionSummary> {
        val rows = answer["sessions"] as? JsonArray ?: return emptyList()
        return rows.mapNotNull { row ->
            val obj = row as? JsonObject ?: return@mapNotNull null
            val id = nonBlank(stringOf(obj["id"])) ?: return@mapNotNull null
            // Never relabel a row the host tagged as another profile's (or with
            // no owner at all): it isn't this list's to show.
            val owner = nonBlank(stringOf(obj["profile"])) ?: return@mapNotNull null
            if (!profilesMatch(owner, profile)) return@mapNotNull null
            // Hermes Desktop's sidebar asks `min_messages=1`; an older host may
            // ignore it, and an empty shadow row must not leak in either.
            if ((numberOf(obj["message_count"]) ?: 0.0) == 0.0) return@mapNotNull null
            // A saved voice call: the plugin archives it as the call ends to keep it out of
            // Hermes Desktop's list, and Conduit lists it (iOS `isArchivedVoiceChat`).
            val archived = boolOf(obj["archived"]) ?: false
            val savedCall = stringOf(obj["end_reason"]) == VOICE_CALL_END_REASON &&
                // The host sends this one as 0 or 1.
                (!archived || boolOf(obj["auto_archived"]) == true || numberOf(obj["auto_archived"]) == 1.0)
            SessionSummary(
                id = id,
                title = stringOf(obj["title"]) ?: "",
                preview = nonBlank(stringOf(obj["preview"])),
                lastMessagePreview = nonBlank(stringOf(obj["last_message_preview"])),
                updatedAt = numberOf(obj["last_active"])
                    ?: numberOf(obj["started_at"]),
                profile = owner,
                archived = archived && !savedCall,
                pinned = boolOf(obj["pinned"]) ?: false,
                model = nonBlank(stringOf(obj["model"])),
                source = if (savedCall) "voice" else sessionSource(obj),
                unread = boolOf(obj["unread"]),
                // A single segment's last visible row can't speak for a whole lineage.
                lastReadAt = numberOf(obj["last_read_at"])?.takeIf {
                    "_lineage_ids" !in obj && "_lineage_root_id" !in obj && numberOf(obj["last_active"]) != null
                },
                lineageRootId = nonBlank(stringOf(obj["_lineage_root_id"])),
                lineageIds = lineageIds(obj),
            )
        }
    }

    private fun lineageIds(row: JsonObject): List<String> =
        (row["_lineage_ids"] as? JsonArray).orEmpty().mapNotNull { nonBlank(stringOf(it)) }

    /**
     * Hermes' `source`, or the platform a chat was handed off to once that is done (iOS
     * `classifySource`). A pending or failed handoff names its platform too, but the chat is still
     * where it started.
     */
    private fun sessionSource(row: JsonObject): String? {
        val source = nonBlank(stringOf(row["source"]))
        val platform = nonBlank(stringOf(row["handoff_platform"])) ?: return source
        val state = nonBlank(stringOf(row["handoff_state"]))
        val done = state == null || state.equals("completed", ignoreCase = true)
        val unnamed = SessionSource.of(source).let { it == SessionSource.Chat || it == SessionSource.Other }
        val moved = done && unnamed && SessionSource.of(platform) != SessionSource.Other
        return if (moved) platform else source
    }

    // ------------------------------------------------------------------
    // profiles.list
    // ------------------------------------------------------------------

    fun profiles(result: JsonElement): List<String> {
        val rows = when (result) {
            is JsonArray -> result
            is JsonObject -> result["profiles"] as? JsonArray ?: return emptyList()
            else -> return emptyList()
        }
        return rows.mapNotNull { row ->
            when (row) {
                is JsonPrimitive -> nonBlank(stringOf(row))
                is JsonObject -> nonBlank(stringOf(row["name"]))
                else -> null
            }
        }
    }

    // ------------------------------------------------------------------
    // session.resume transcript
    // ------------------------------------------------------------------

    /**
     * A Pulse ask (morning brief, delivery probe, follow-up, reminder, watch,
     * report) whose stamped first line gives it away (`Pulse morning brief
     * p…-1.`, …). Pulse submits these as hidden turns; when host compaction
     * strips `display_kind` (the plugin's `carried_display.py` repairs most,
     * iOS drops synthetic asks in `MessageNormalizer`) the row arrives as a
     * plain user row and would paint prompt scaffolding as a user bubble.
     * The tagless asks (`Pulse report list.`, `Pulse look ahead.`) match by
     * their first line alone.
     */
    private val pulseAskHeader = Regex(
        """^Pulse (morning brief|delivery check|follow-up|reminder|watch|report) p[\w-]+-\d+\."""
    )

    private fun isPulseSyntheticAsk(text: String): Boolean {
        val first = text.trimStart()
        return pulseAskHeader.containsMatchIn(first) ||
            first.startsWith("Pulse report list.") ||
            first.startsWith("Pulse look ahead.")
    }

    fun transcript(resumeResult: JsonElement): List<ChatMessage> {
        val rows = when (resumeResult) {
            is JsonArray -> resumeResult
            is JsonObject -> resumeResult["messages"] as? JsonArray ?: return emptyList()
            else -> return emptyList()
        }
        val out = mutableListOf<ChatMessage>()
        // A dropped user turn (typed hidden, or a Pulse ask below) still ends
        // the previous reply: without this, the next reply folds into it.
        var turnBreak = false
        rows.forEachIndexed { index, raw ->
            val obj = raw as? JsonObject ?: return@forEachIndexed
            val rawRole = (stringOf(obj["role"]) ?: stringOf(obj["type"]) ?: "")
                .trim().lowercase()
            // Hidden rows are model-facing scaffolding, never shown.
            if (stringOf(obj["display_kind"])?.trim() == "hidden") {
                if (rawRole == "user") turnBreak = true
                return@forEachIndexed
            }

            // Tool result rows are folded into the preceding assistant message
            // (Android draws a turn's steps inside its reply); a step with no
            // assistant row before it starts the turn's message.
            if (rawRole == "tool" || rawRole.contains("tool_result") || rawRole.contains("tool-result")) {
                val step = ToolSearchBridge.unwrapped(toolStepFromToolRow(obj))
                val rowID = nonBlank(stringOf(obj["row_id"])) ?: index.toString()
                // A finished clarify is its answered card here, where the
                // question was asked, not a step and not a card under the
                // reply that follows (iOS `ClarifyHistoryRecord.swift:24`).
                val clarify = ClarifyHistory.record(step, rowID)
                if (clarify != null) {
                    out += ChatMessage(
                        id = "clarify-" + clarify.requestId,
                        role = Role.Clarify,
                        text = clarify.displayQuestion,
                        timestamp = numberOf(obj["timestamp"]),
                        clarify = clarify,
                    )
                    turnBreak = false
                    return@forEachIndexed
                }
                val last = out.lastOrNull()
                if (last != null && last.role == Role.Assistant && !turnBreak) {
                    out[out.lastIndex] = last.copy(tools = last.tools + step)
                } else {
                    out += ChatMessage(
                        id = "tool-$index",
                        role = Role.Assistant,
                        text = "",
                        timestamp = numberOf(obj["timestamp"]),
                        tools = listOf(step),
                    )
                    turnBreak = false
                }
                return@forEachIndexed
            }

            val baseRole = when (rawRole) {
                "user" -> Role.User
                "assistant" -> Role.Assistant
                "system" -> Role.System
                else -> return@forEachIndexed
            }

            // Hermes' display projection is resolved before any content
            // work (iOS MessageNormalizer, HermesClient.swift:6605-6737):
            // a known synthetic kind reroutes to a system notice, an
            // explicit display_content replaces the physical carrier and
            // is never re-judged, compaction bookkeeping is removed, and
            // steer/refused rows keep the user's words under their tag.
            // Unknown kinds keep ordinary normalization, deliberately: a
            // future kind can never delete an ordinary visible row.
            val kindName = stringOf(obj["display_kind"])?.trim()
            var kind = kindName?.takeIf { it in DISPLAY_KINDS }
            val isSteerRow = baseRole == Role.User && kindName == STEER_KIND
            val isRefusedRow = baseRole == Role.User && kindName == CONTENT_REFUSED_KIND
            val metadata = displayMetadata(obj["display_metadata"])
            val projected: String? = if (obj.containsKey("display_content")) {
                displayTextOf(obj["display_content"])
            } else {
                null
            }
            var rawContent = projected ?: displayTextOf(obj["content"] ?: obj["text"] ?: JsonNull)
            if (projected == null) {
                rawContent = visibleContentRemovingCompaction(obj, rawContent) ?: run {
                    if (rawRole == "user") turnBreak = true
                    return@forEachIndexed
                }
            }
            // A Pulse ask that lost its hidden kind to compaction (see
            // isPulseSyntheticAsk): prompt scaffolding, never a user bubble.
            // The reply it prompted is its own row and stays. An explicit
            // projection is never re-judged, as on iOS.
            if (baseRole == Role.User && !isSteerRow && projected == null && isPulseSyntheticAsk(rawContent)) {
                turnBreak = true
                return@forEachIndexed
            }
            // A scheduled cron job's prompt carries Hermes' scheduler
            // preamble ahead of the real job prompt; folded out, the row
            // reads as a system notice, never a giant user bubble. An
            // explicit projection is never re-judged, as on the Pulse check.
            if (baseRole == Role.User && projected == null && !isSteerRow) {
                val stripped = stripCronJobPreamble(rawContent)
                if (stripped != null) {
                    if (stripped.isBlank()) {
                        turnBreak = true
                        return@forEachIndexed
                    }
                    rawContent = stripped
                    if (kind == null) kind = "cron_job"
                }
            }
            if (isSteerRow) rawContent = steerText(rawContent)
            // A note Hermes wrote between turns whose kind compaction
            // stripped: completion metadata, or a cron report's first
            // line, still says what it is (iOS untyped-note fallback).
            if (kind == null && rawRole == "user" && !isSteerRow && !isRefusedRow && projected == null &&
                isUntypedNote(metadata, rawContent)
            ) {
                kind = "internal_notification"
                rawContent = rawContent.trim()
            }
            if (baseRole == Role.Assistant && kind == null) {
                rawContent = SilenceMarkers.shown(rawContent)
            }
            val modelChange = if (isRefusedRow) null else modelChangeActivity(rawContent)
            val systemNotice = if (isRefusedRow) null else systemNoticeText(rawContent)
            val role = if (modelChange != null || systemNotice != null || kind != null) Role.System else baseRole

            val id = nonBlank(stringOf(obj["row_id"]))
                ?: nonBlank(stringOf(obj["id"]))
                ?: nonBlank(stringOf(obj["message_id"]))
                ?: index.toString()
            val rowId = longOf(obj["row_id"]) ?: longOf(obj["id"]) ?: longOf(obj["message_id"])
            // A persisted prompt's pictures are the pictures under its bubble,
            // and their `@image:` references (and Hermes' stand-ins, files and
            // context footer) are not the user's words (iOS
            // `splitUserAttachmentReferences`, HermesClient.swift:7473-7505,
            // 7749-7890).
            val contentText: String
            val attachments: List<app.conduit.android.data.Attachment>
            if (kind != null) {
                contentText = timelineNoticeContent(kind, projected, metadata, modelChange, systemNotice, rawContent)
                attachments = emptyList()
            } else if (modelChange != null) {
                contentText = "[Model has been changed to ${modelChange.second}/${modelChange.first}]"
                attachments = emptyList()
            } else if (systemNotice != null) {
                contentText = systemNotice
                attachments = emptyList()
            } else if (role == Role.User) {
                val prompt = AttachmentText.splitUserAttachmentReferences(rawContent, id, stored = rowId != null)
                contentText = prompt.text
                attachments = prompt.attachments
            } else {
                contentText = rawContent
                attachments = emptyList()
            }
            // Presence of display_reasoning is authoritative, empty
            // included (iOS HermesClient.swift:6759). Its display_commentary
            // rows are a follow-up: Android draws one bubble per turn.
            val reasoning = if (role == Role.Assistant) {
                if (obj.containsKey("display_reasoning")) {
                    stringOf(obj["display_reasoning"]) ?: ""
                } else {
                    stringOf(obj["reasoning"]) ?: stringOf(obj["reasoning_content"])
                }
            } else {
                null
            }
            val submissionId = nonBlank(stringOf(obj["submission_id"]))
                ?: nonBlank(stringOf(obj["submissionId"]))
                ?: nonBlank(stringOf(metadata?.get("submission_id")))
                ?: nonBlank(stringOf(metadata?.get("submissionId")))
            val incoming = ChatMessage(
                id = id,
                role = role,
                text = contentText,
                reasoning = reasoning,
                timestamp = numberOf(obj["timestamp"]),
                rowId = rowId,
                reactions = messageReactions(metadata?.get("reactions")),
                attachments = attachments,
                displayKind = kind
                    ?: if (isSteerRow && role == Role.User) STEER_KIND
                    else if (isRefusedRow && role == Role.User) CONTENT_REFUSED_KIND
                    else null,
                submissionId = submissionId,
            )

            // Hermes stores a turn's steps as several assistant rows with the
            // tool rows between them; iOS draws one reply per turn (the
            // content-less step rows make no bubble of their own,
            // `HermesClient.swift:6890-6902`). Fold them into the reply they
            // belong to.
            if (role == Role.Assistant && incoming.text.isBlank() &&
                incoming.reasoning.isNullOrBlank() && incoming.tools.isEmpty()
            ) {
                return@forEachIndexed
            }

            val last = out.lastOrNull()
            if (role == Role.Assistant && last?.role == Role.Assistant && !turnBreak) {
                out[out.lastIndex] = mergeAssistantSegments(last, incoming)
            } else {
                out += incoming
                turnBreak = false
            }
        }
        return out
    }

    // ------------------------------------------------------------------
    // transcript display kinds (iOS MessageNormalizer)
    // ------------------------------------------------------------------

    /** Hermes' synthetic display kinds (iOS `HermesDisplayKind`). */
    private val DISPLAY_KINDS = setOf(
        "hidden", "model_switch", "personality_switch", "auto_continue",
        "async_delegation_complete", "process_complete", "internal_notification",
    )

    /** A delivered steer stays the user's row, tagged (iOS `ChatMessage.steerDisplayKind`). */
    private const val STEER_KIND = "steer"

    /** A turn the safety filter refused stays the user's row, tagged (iOS `contentRefusedDisplayKind`). */
    private const val CONTENT_REFUSED_KIND = "content_refused"

    /**
     * Visible text of a wire payload (iOS `extractContent`): a string stands,
     * an array joins its parts, an object reads `text` then `content`. Odd
     * scalars are nothing. (iOS also pretty-prints other objects and marks
     * inline pictures; Android drops those to empty here — a picture part in
     * a projection is a follow-up, never scaffold text.)
     */
    private fun displayTextOf(value: JsonElement?): String = when (value) {
        null, JsonNull -> ""
        is JsonPrimitive -> if (value.isString) value.contentOrNull ?: "" else ""
        is JsonArray -> value.joinToString("") { displayTextOf(it) }
        is JsonObject -> value["text"]?.let { displayTextOf(it) }
            ?: value["content"]?.let { displayTextOf(it) }
            ?: ""
    }

    private const val COMPACTION_DELIMITER = "[END OF PRIOR CONTEXT — COMPACTION SUMMARY BELOW]"
    private const val PRIOR_CONTEXT_WRAPPER = "[PRIOR CONTEXT — for reference only; not a new message]"
    private val CONTEXT_ENGINE_SUMMARY_HEADER =
        Regex("""^\[(recent|session arc|durable|depth-\d+) summary \(d\d+, node \d+\)\]""")

    /**
     * [content] with compaction bookkeeping removed, or null when the whole
     * row is a summary and must produce no message (iOS
     * `visibleContentRemovingCompaction`): a standalone summary drops, a
     * merged row keeps its genuine prefix (minus the wrapper header), and a
     * `_compressed_summary`-flagged carrier drops. Tool rows never reach
     * here, as on iOS.
     */
    private fun visibleContentRemovingCompaction(obj: JsonObject, content: String): String? {
        if (hasCompactionSummaryPrefix(content)) return null
        val range = content.indexOf(COMPACTION_DELIMITER)
        if (range >= 0) {
            var visible = content.substring(0, range)
            if (visible.trim().startsWith(PRIOR_CONTEXT_WRAPPER)) {
                visible = visible.replaceFirst(PRIOR_CONTEXT_WRAPPER, "")
            }
            val trimmed = visible.trim()
            if (trimmed.isEmpty() || hasCompactionSummaryPrefix(trimmed)) return null
            return trimmed
        }
        val flagged = (obj["_compressed_summary"] as? JsonPrimitive)?.booleanOrNull == true ||
            ((obj["metadata"] as? JsonObject)?.get("_compressed_summary") as? JsonPrimitive)?.booleanOrNull == true
        return if (flagged) null else content
    }

    /**
     * Whether [content] opens as a compaction summary (iOS
     * `hasCompactionSummaryPrefix`): only a bounded head is read, so a
     * multi-megabyte summary is never tail-scanned to classify it.
     */
    private fun hasCompactionSummaryPrefix(content: String): Boolean {
        val head = content.trimStart().take(48).lowercase()
        return head.startsWith("[context compaction") ||
            head.startsWith("[context summary]:") ||
            CONTEXT_ENGINE_SUMMARY_HEADER.containsMatchIn(head)
    }

    private val MODEL_CHANGE_PATTERN = Regex(
        """^\s*\[?System:\s*The active model for this chat has changed to\s+(\S+)\s+via provider\s+(.+?)(?:\.\s+From this point forward\b|\.?\]\s*$|$)""",
        RegexOption.IGNORE_CASE,
    )

    /** `(model, provider)` when [text] is Hermes' model-change marker (iOS `modelChangeActivity`). */
    private fun modelChangeActivity(text: String): Pair<String, String>? {
        var head = text.trimStart()
        if (head.startsWith("[")) head = head.substring(1)
        if (!head.take(7).equals("system:", ignoreCase = true)) return null
        val match = MODEL_CHANGE_PATTERN.find(text) ?: return null
        val model = match.groupValues[1].trim()
        val provider = match.groupValues[2].trim()
        if (model.isEmpty() || provider.isEmpty()) return null
        return model to provider
    }

    /**
     * A runtime-instruction notice's visible body (iOS `systemNoticeText`):
     * a `[System: …]` row stripped of its frame, or the canned words for a
     * user-correction interruption. Null for ordinary text.
     */
    private fun systemNoticeText(text: String): String? {
        val trimmed = text.trim()
        val prefix = "[System:"
        if (trimmed.lowercase().startsWith(prefix.lowercase())) {
            var body = trimmed.substring(prefix.length).trim()
            if (body.endsWith("]")) body = body.dropLast(1).trim()
            return body.takeIf { it.isNotEmpty() }
        }
        if (trimmed.equals("[This response was interrupted by a user correction.]", ignoreCase = true)) {
            return tr("Response interrupted by a user correction.")
        }
        return null
    }

    /**
     * A steer's own words (iOS `steerText`): Hermes wraps a delivered steer
     * in `[OUT-OF-BAND USER MESSAGE …]` markers so the model trusts it; the
     * header ends at its own `]` on the first line.
     */
    private fun steerText(text: String): String {
        var body = text.trim()
        val opener = "[OUT-OF-BAND USER MESSAGE"
        val closer = "[/OUT-OF-BAND USER MESSAGE]"
        val headerLine = body.substringBefore("\n")
        val headerEnd = headerLine.indexOf(']')
        if (body.startsWith(opener) && headerEnd >= 0) {
            body = headerLine.substring(headerEnd + 1) + body.substring(headerLine.length)
        }
        if (body.endsWith(closer)) body = body.dropLast(closer.length)
        return body.trim()
    }

    private const val CRON_JOB_PREAMBLE_ANCHOR =
        "[IMPORTANT: You are running as a scheduled cron job."
    private const val CRON_JOB_PREAMBLE_SCAN_LIMIT = 2048
    private const val CRON_JOB_BLOCK_END = "]\n\n"
    private const val CRON_JOB_RUN_TIME_PREFIX = "[CURRENT RUN TIME:"

    // A cron job's `skills` load ahead of its prompt (hermes-agent
    // `cron/scheduler_prompt.py:_load_cron_skill_parts`): the activation
    // note, the whole skill payload, then the instruction marker carrying
    // the scheduler preamble + job prompt. The marker is matched from the
    // END (hermes-agent `session_rules/turns.py`
    // `extract_user_instruction_from_skill_message`): a skill body may
    // quote the marker, and frontmatter arrays/tags carry `]`s, so no
    // bracket-counting boundary is safe.
    private const val SKILL_INVOCATION_PREFIX = "[IMPORTANT: The user has invoked the \""
    private const val SKILL_INVOCATION_SUFFIX =
        "\" skill, indicating they want you to follow its instructions. " +
            "The full skill content is loaded below.]\n\n"
    private const val SKILL_INSTRUCTION_MARKER =
        "The user has provided the following instruction alongside the skill invocation: "
    private const val SKILL_RUNTIME_NOTE = "\n\n[Runtime note:"

    /**
     * The job prompt after a scheduled cron job's scheduler preamble
     * (hermes-agent `cron/scheduler_prompt.py`), or null when [text] does
     * not open with it. The hint block ends at its first `]\n\n` — it
     * carries internal tokens such as `[SILENT]` and `[CRON_FAILURE]`, so
     * the first `]` alone is never the end. A following
     * `[CURRENT RUN TIME: …]\n\n` block is consumed when present. Only a
     * bounded head is scanned, as in [hasCompactionSummaryPrefix]; a miss
     * leaves the row exactly as it arrived.
     *
     * A job that also loads a skill prepends the whole skill payload
     * ahead of that same preamble (see [stripCronSkillPreamble]), and a
     * gateway that already projected the turn to its typed invocation
     * (see [stripProjectedCronSkillPreamble]) arrives whitespace-folded;
     * both fold to the same remainder here.
     *
     * Internal so the offline cache can fold pre-fix copies out the same
     * way (see `ChatCache.decodeMessage`).
     */
    internal fun stripCronJobPreamble(text: String): String? {
        if (text.startsWith(CRON_JOB_PREAMBLE_ANCHOR)) {
            val head = text.take(CRON_JOB_PREAMBLE_SCAN_LIMIT)
            val terminator = head.indexOf(CRON_JOB_BLOCK_END)
            if (terminator < 0) return null
            var remainderStart = terminator + CRON_JOB_BLOCK_END.length
            if (text.startsWith(CRON_JOB_RUN_TIME_PREFIX, remainderStart)) {
                val runtimeEnd = minOf(text.length, remainderStart + CRON_JOB_PREAMBLE_SCAN_LIMIT)
                val runtimeTerminator = text.subSequence(remainderStart, runtimeEnd)
                    .indexOf(CRON_JOB_BLOCK_END)
                if (runtimeTerminator < 0) return null
                remainderStart += runtimeTerminator + CRON_JOB_BLOCK_END.length
            }
            return text.substring(remainderStart)
        }
        return stripCronSkillPreamble(text) ?: stripProjectedCronSkillPreamble(text)
    }

    /**
     * The instruction after a raw skill payload in a cron-shaped row, or
     * null when [text] does not open with the exact single-skill activation
     * note (hermes-agent `cron/scheduler_prompt.py:259`,
     * `agent/skill_commands.py:897`) followed by a skill payload
     * (frontmatter or a body heading) and the instruction marker. The
     * instruction is matched from the last marker, since the body may
     * quote it. A cron instruction carries the scheduler preamble, which
     * folds out through [stripCronJobPreamble] as usual; any other
     * instruction is the real remainder verbatim. Prose that merely
     * starts with `[IMPORTANT:` never matches the full shape.
     */
    private fun stripCronSkillPreamble(text: String): String? {
        if (!text.startsWith(SKILL_INVOCATION_PREFIX)) return null
        val nameEnd = text.indexOf('"', SKILL_INVOCATION_PREFIX.length)
        if (nameEnd < 0 || nameEnd == SKILL_INVOCATION_PREFIX.length) return null
        if (!text.startsWith(SKILL_INVOCATION_SUFFIX, nameEnd)) return null
        val contentStart = nameEnd + SKILL_INVOCATION_SUFFIX.length
        if (!text.startsWith("---\n", contentStart) && !text.startsWith("# ", contentStart)) {
            return null
        }
        val marker = text.lastIndexOf(SKILL_INSTRUCTION_MARKER)
        if (marker < contentStart) return null
        var instruction = text.substring(marker + SKILL_INSTRUCTION_MARKER.length)
        val runtimeNote = instruction.indexOf(SKILL_RUNTIME_NOTE)
        if (runtimeNote >= 0) instruction = instruction.substring(0, runtimeNote)
        if (instruction.startsWith(CRON_JOB_PREAMBLE_ANCHOR)) {
            return stripCronJobPreamble(instruction)
        }
        return instruction
    }

    /**
     * The job prompt after a gateway-projected cron skill row, or null.
     * Hermes' history projection collapses a skill turn to
     * `/<skill> <instruction>` with whitespace folded
     * (`tui_gateway/session_history.py:_skill_scaffold_projection`), so a
     * cron job's instruction arrives as one line and the hint's
     * `]\n\n` terminators are gone. The run-time block still ends at its
     * own `]`: a date string carries no `]`.
     */
    private fun stripProjectedCronSkillPreamble(text: String): String? {
        if (!text.startsWith("/")) return null
        val nameEnd = text.indexOf(' ')
        if (nameEnd <= 1) return null
        if (!text.startsWith(CRON_JOB_PREAMBLE_ANCHOR, nameEnd + 1)) return null
        val runTimeStart = text.indexOf(CRON_JOB_RUN_TIME_PREFIX, nameEnd)
        if (runTimeStart < 0) return null
        val runTimeEnd = text.indexOf(']', runTimeStart)
        if (runTimeEnd < 0) return null
        return text.substring(runTimeEnd + 1).trimStart()
    }

    /**
     * Whether an untyped user row is a note Hermes wrote between turns (iOS
     * `isUntypedNote`): completion metadata, or a cron report's first line.
     */
    private fun isUntypedNote(metadata: JsonObject?, text: String): Boolean {
        if (metadata != null) {
            if (metadata["completion_note"] is JsonArray) return true
            val admission = (metadata["completion_admission"] as? JsonPrimitive)?.contentOrNull
            if (!admission.isNullOrEmpty()) return true
        }
        return isCronReport(text.trim())
    }

    private val CRON_TURN_WRAPPER = Regex("""^\[Cronjob "(.*?)" output(?: [—-].*)?\]""")

    /** Whether [text] opens as the plugin's cron report header or wrapper (iOS `CronBotChatReport.parse`). */
    private fun isCronReport(text: String): Boolean {
        val normalized = text.replace("\r\n", "\n")
        val firstLine = normalized.substringBefore("\n")
        if (firstLine.startsWith("[Cronjob \"")) {
            val job = CRON_TURN_WRAPPER.find(firstLine)?.groupValues?.get(1)?.trim().orEmpty()
            return job.isNotEmpty()
        }
        val prefix = "[Cron job \""
        val suffix = "\" report: shown in the chat, no reply asked for]"
        return firstLine.endsWith(suffix) && firstLine.length > prefix.length + suffix.length
    }

    /** Hermes' one-line title on a row's `display_metadata.display_text` (iOS `timelineDisplayText`). */
    private fun timelineDisplayText(metadata: JsonObject?): String? =
        (metadata?.get("display_text") as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    /** A delegation completion's agent count, when upstream stamped a usable one (iOS `delegationTaskCount`). */
    private fun delegationTaskCount(metadata: JsonObject?): Int? {
        val count = (metadata?.get("task_count") as? JsonPrimitive)?.doubleOrNull ?: return null
        val asInt = count.toInt()
        return if (count == asInt.toDouble() && asInt > 0) asInt else null
    }

    /**
     * Final visible text for a row tagged with a known synthetic kind (iOS
     * `timelineNoticeContent`): an explicit projection is authoritative,
     * else Desktop's canned labels — the physical scaffold never shows.
     */
    private fun timelineNoticeContent(
        kind: String,
        projected: String?,
        metadata: JsonObject?,
        modelChange: Pair<String, String>?,
        systemNotice: String?,
        rawVisible: String,
    ): String = when (kind) {
        "hidden" -> tr("Hidden system event")
        "model_switch" -> projected
            ?: modelChange?.let { "[Model has been changed to ${it.second}/${it.first}]" }
            ?: tr("Model changed")
        "personality_switch" -> projected ?: tr("Personality changed")
        "auto_continue" -> projected ?: tr("Resumed interrupted turn")
        "async_delegation_complete" -> projected ?: run {
            val count = delegationTaskCount(metadata)
            val title = timelineDisplayText(metadata)
            if (count == null && title != null) {
                title
            } else if (count != null) {
                trf("%s background agents finished", count)
            } else {
                tr("Background agent work finished")
            }
        }
        "process_complete" -> projected
            ?: timelineDisplayText(metadata)
            ?: tr("Background process finished")
        "internal_notification" -> projected
            ?: (systemNotice ?: rawVisible).takeIf { it.isNotEmpty() }
            ?: tr("System notification")
        else -> rawVisible
    }

    /** One turn's assistant segments as one reply: its words, its trace, its newest row. */
    private fun mergeAssistantSegments(earlier: ChatMessage, later: ChatMessage): ChatMessage =
        earlier.copy(
            text = joinSegments(earlier.text, later.text),
            reasoning = joinReasoning(earlier.reasoning, later.reasoning),
            timestamp = later.timestamp ?: earlier.timestamp,
            rowId = later.rowId ?: earlier.rowId,
            reactions = later.reactions.ifEmpty { earlier.reactions },
        )

    /** Two segments' words, a paragraph apart; one side empty keeps the other as it is. */
    private fun joinSegments(earlier: String, later: String): String = when {
        earlier.isEmpty() -> later
        later.isEmpty() -> earlier
        earlier.endsWith("\n") -> earlier + later
        else -> earlier + "\n\n" + later
    }

    private fun joinReasoning(earlier: String?, later: String?): String? {
        if (earlier.isNullOrBlank()) return later
        if (later.isNullOrBlank()) return earlier
        return joinSegments(earlier, later)
    }

    // ------------------------------------------------------------------
    // stream events
    // ------------------------------------------------------------------

    fun event(params: JsonObject): StreamEvent? {
        // Tolerate being handed a whole `{"method":"event","params":{...}}` frame.
        val obj = if (params["type"] == null || params["type"] is JsonNull) {
            (params["params"] as? JsonObject) ?: params
        } else {
            params
        }

        val type = stringOf(obj["type"])?.trim() ?: return null
        val sessionId = stringOf(obj["session_id"])?.trim() ?: ""
        val payload = obj["payload"] as? JsonObject ?: JsonObject(emptyMap())

        return when (type) {
            "message.start" -> StreamEvent.MessageStart(
                sessionId = sessionId,
                turnId = turnId(payload) ?: turnId(obj),
            )

            "message.delta" -> {
                val text = stringOf(payload["text"]) ?: stringOf(obj["text"]) ?: ""
                if (text.isEmpty()) null
                else StreamEvent.MessageDelta(
                    sessionId = sessionId,
                    text = text,
                    turnId = turnId(payload) ?: turnId(obj),
                )
            }

            "reasoning.delta", "thinking.delta" -> {
                val text = stringOf(payload["reasoning"])
                    ?: stringOf(payload["reasoning_content"])
                    ?: stringOf(payload["text"])
                    ?: stringOf(payload["content"])
                    ?: stringOf(obj["reasoning"])
                    ?: stringOf(obj["text"])
                    ?: ""
                if (text.isEmpty()) null else StreamEvent.ReasoningDelta(sessionId = sessionId, text = text)
            }

            "message.complete" -> StreamEvent.MessageComplete(
                sessionId = sessionId,
                messageId = nonBlank(stringOf(payload["message_id"]))
                    ?: nonBlank(stringOf(payload["id"]))
                    ?: nonBlank(stringOf((payload["message"] as? JsonObject)?.get("id")))
                    ?: nonBlank(stringOf(obj["message_id"]))
                    ?: nonBlank(stringOf(obj["id"])),
                // payload.text first, then content
                content = stringOf(payload["text"])
                    ?: stringOf(payload["content"])
                    ?: stringOf(payload["rendered"]),
                status = stringOf(payload["status"]),
            )

            "tool.start", "tool_call" -> StreamEvent.ToolStart(
                sessionId = sessionId,
                name = stringOf(payload["name"]) ?: "",
                input = firstToolInput(payload),
                toolId = toolId(payload),
            )

            "tool.complete", "tool_result" -> StreamEvent.ToolComplete(
                sessionId = sessionId,
                name = stringOf(payload["name"]) ?: "",
                output = displayString(payload["output"]) ?: displayString(payload["result"]),
                toolId = toolId(payload),
            )

            "approval.request" -> {
                val requestId = firstNonBlank(
                    stringOf(payload["request_id"]),
                    stringOf(payload["prompt_id"]),
                    stringOf(payload["requestId"]),
                )?.trim() ?: return null
                StreamEvent.ApprovalRequest(
                    sessionId = sessionId,
                    approval = Approval(
                        sessionId = sessionId,
                        requestId = requestId,
                        command = firstNonBlank(
                            stringOf(payload["command"]),
                            stringOf(payload["code"]),
                        )?.trim() ?: "",
                        description = firstNonBlank(
                            stringOf(payload["description"]),
                            stringOf(payload["message"]),
                            stringOf(payload["prompt"]),
                            stringOf(payload["text"]),
                        )?.trim(),
                        // The prompt's own turn, else its event's (iOS
                        // `notePrompt`, `HermesClient.swift:2893-2900`): never
                        // the chat's latest, which reads as stale once it moves on.
                        executionGeneration = SessionAuthority.exactLong(payload["execution_generation"])
                            ?: SessionAuthority.eventExecutionGeneration(obj),
                        choices = promptChoices(payload),
                    ),
                )
            }

            // The session authority settled a prompt (answered here or on
            // another surface, or its turn ended; `session_pending_controls.py:72-73,
            // 94-95`): the card goes, by its `prompt_id`.
            "approval.settled" -> nonBlank(stringOf(payload["prompt_id"]))?.trim()
                ?.let { StreamEvent.ApprovalWithdrawn(sessionId, it, reason = APPROVAL_SETTLED) }
            "clarify.settled" -> nonBlank(stringOf(payload["prompt_id"]))?.trim()
                ?.let { StreamEvent.ClarifyExpired(sessionId, it, reason = "resolved") }

            // A host that sends clarifications as events rather than as a
            // server→client request (iOS `StreamEventParser.swift:177`).
            "clarify", "clarify.request" -> {
                val requestId = firstNonBlank(
                    stringOf(payload["prompt_id"]),
                    stringOf(payload["request_id"]),
                    stringOf(payload["requestId"]),
                    stringOf(payload["id"]),
                )?.trim()
                if (requestId.isNullOrEmpty()) null
                else clarify(payload, requestId)
                    ?.let { activity ->
                        // As the approval's: the prompt's turn, else its event's.
                        val generation = SessionAuthority.exactLong(payload["execution_generation"])
                            ?: SessionAuthority.eventExecutionGeneration(obj)
                        StreamEvent.ClarifyRequest(sessionId, activity.copy(executionGeneration = generation))
                    }
            }

            "clarify.expire" -> {
                val requestId = firstNonBlank(
                    stringOf(payload["request_id"]),
                    stringOf(payload["requestId"]),
                )?.trim()
                if (requestId.isNullOrEmpty()) null
                else StreamEvent.ClarifyExpired(sessionId, requestId, reason = null)
            }

            // The gateway withdraws a server→client request (timeout,
            // interrupt, shutdown); a clarify or approval card is keyed by
            // that request id.
            "request.cancel" -> {
                val requestId = stringOf(payload["id"])?.trim()?.takeIf { it.isNotEmpty() }
                val reason = stringOf(payload["reason"])?.trim()?.takeIf { it.isNotEmpty() }
                val method = stringOf(payload["method"])?.trim()
                when {
                    requestId == null || method == null -> null
                    method == "clarify" -> StreamEvent.ClarifyExpired(sessionId, requestId, reason = reason)
                    method == "approval" -> StreamEvent.ApprovalWithdrawn(sessionId, requestId, reason = reason)
                    InputPromptKind.fromWire(method) != null -> StreamEvent.InputPromptExpired(sessionId, requestId, reason = reason)
                    else -> null
                }
            }

            "connection.request", "connection.update" ->
                ConnectionActivity.from(payload)?.let { StreamEvent.Connection(sessionId, it) }

            "notification.show" -> HermesNotice.parsePayload(payload)?.let { StreamEvent.Notice(sessionId, it) }

            "notification.clear" -> stringOf(payload["key"])?.trim()?.ifEmpty { null }?.let { key ->
                StreamEvent.NoticeClear(sessionId, key, everyChat = stringOf(payload["scope"]) == "account")
            }

            "session.busy" -> StreamEvent.Busy(
                sessionId = sessionId,
                busy = boolOf(payload["busy"]) ?: false,
            )

            // `session.info`'s payload is the whole live-session snapshot
            // (`server.py:_session_info`), and its `running` is the authority
            // on the turn (iOS `SessionRuntimeSnapshot.running`,
            // HermesClient.swift:621; `.sessionInfo` applies it,
            // AppState+StreamEvents.swift:778-803). A snapshot without the
            // flag says nothing about the turn.
            "session.info" -> boolOf(payload["running"])
                ?.let {
                    StreamEvent.Running(
                        sessionId = sessionId,
                        running = it,
                        context = ContextParse.snapshotContext(payload),
                        promptCache = PromptCacheReading.fromFrame(payload),
                    )
                }

            // The window's live fullness (`context.update` / `session.context`),
            // and the usage tick that also carries the prompt cache's deadline
            // (`session.usage`; docs/protocol/plan2.md §10).
            "context.update", "session.context" -> {
                val reading = ContextParse.contextUpdate(payload)
                StreamEvent.ContextUpdated(
                    sessionId = sessionId,
                    percent = reading.percent,
                    used = reading.used,
                    max = reading.max,
                )
            }

            "session.usage" -> ContextParse.usageTick(payload)?.let { tick ->
                StreamEvent.UsageTick(
                    sessionId = sessionId,
                    context = tick.context,
                    promptCache = tick.promptCache,
                )
            }

            "session.control.update" -> SessionControlSnapshot.from(payload)
                ?.let { StreamEvent.SessionControl(sessionId, it) }

            "message.interrupted", "session.interrupted", "interrupted" ->
                StreamEvent.Interrupted(sessionId = sessionId)

            "error" -> StreamEvent.Error(
                sessionId = sessionId,
                message = stringOf(payload["message"])
                    ?: stringOf(payload["error"])
                    ?: "Hermes reported an error.",
            )

            "session.title" -> {
                val title = stringOf(payload["title"])?.trim().orEmpty()
                if (title.isEmpty()) null
                else StreamEvent.TitleChanged(sessionId = sessionId, title = title)
            }

            "sessions.changed" -> StreamEvent.SessionsChanged(sessionId = sessionId)

            "message.reaction" -> {
                val rowId = longOf(payload["row_id"])?.takeIf { it > 0 } ?: return null
                StreamEvent.MessageReaction(
                    sessionId = sessionId,
                    rowId = rowId,
                    reactions = messageReactions(payload["reactions"]),
                    role = stringOf(payload["role"]).orEmpty(),
                )
            }

            else -> null
        }
    }

    /** Runtime model/provider/reasoning from `session.info`, `session.control.update`, or `session.usage`. */
    fun sessionRuntime(params: JsonObject): StreamEvent.SessionRuntime? {
        val obj = if (params["type"] == null || params["type"] is JsonNull) (params["params"] as? JsonObject) ?: params else params
        val type = stringOf(obj["type"])?.trim() ?: return null
        val sessionId = stringOf(obj["session_id"])?.trim().orEmpty().ifEmpty { return null }
        val payload = obj["payload"] as? JsonObject ?: return null
        val usage = payload["usage"] as? JsonObject
        val fromUsage = when (type) {
            "session.info", "session.control.update" -> false
            "session.usage" -> true
            else -> return null
        }
        val model = (if (fromUsage) firstNonBlank(stringOf(usage?.get("model")), stringOf(payload["model"]))
            else firstNonBlank(stringOf(payload["model"]), stringOf(usage?.get("model"))))?.trim()
        val provider = (if (fromUsage) firstNonBlank(stringOf(usage?.get("provider")), stringOf(payload["provider"]))
            else firstNonBlank(stringOf(payload["provider"]), stringOf(usage?.get("provider"))))?.trim()?.takeIf { it.isNotEmpty() }
        val reasoning = if (fromUsage) null else reasoningEffortOf(payload)
        if (model == null && provider == null && reasoning == null) return null
        return StreamEvent.SessionRuntime(sessionId, model, provider, reasoning, fromUsage)
    }

    /** Reads `reasoning_effort` / `reasoning` from a runtime snapshot; explicit `""` or `"off"` means `"none"`. */
    fun reasoningEffortOf(obj: JsonObject?): String? {
        val raw = (obj?.get("reasoning_effort") as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?: (obj?.get("reasoning") as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?: return null
        val word = raw.trim().lowercase(Locale.ROOT)
        return if (word.isEmpty() || word == "off") "none" else word
    }

    // ------------------------------------------------------------------
    // approvals (approval fix)
    // ------------------------------------------------------------------

    /**
     * An `approval` server request's params (plus the request's own id) ->
     * [Approval] (iOS `MessageNormalizer.approvalActivity`,
     * `HermesClient.swift:7395`). The queue's `request_id` is kept apart from
     * the request id: `approval.respond` keys on the queue's. Null when the
     * request names no session — no chat could show the card, so it is
     * declined rather than shown or answered.
     */
    fun approval(params: JsonObject, sessionId: String, serverRequestId: String? = null): Approval? {
        val session = sessionId.trim()
        if (session.isEmpty()) return null
        return Approval(
            sessionId = session,
            // `prompt_id` first: the session authority's approval prompt.
            requestId = firstNonBlank(
                stringOf(params["prompt_id"]),
                stringOf(params["request_id"]),
                stringOf(params["requestId"]),
            )?.trim().orEmpty(),
            command = firstNonBlank(
                stringOf(params["command"]),
                stringOf(params["code"]),
                stringOf(params["text"]),
            )?.trim() ?: "",
            // The card's title already reads "Approval required", so a payload
            // without its own words shows none.
            description = firstNonBlank(
                stringOf(params["description"]),
                stringOf(params["message"]),
                stringOf(params["prompt"]),
            )?.trim(),
            serverRequestId = serverRequestId,
            executionGeneration = SessionAuthority.exactLong(params["execution_generation"]),
            choices = promptChoices(params),
        )
    }

    /** The `choices` an authority approval prompt accepts; null when it names none. */
    private fun promptChoices(params: JsonObject): List<String>? =
        (params["choices"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim()?.takeIf(String::isNotEmpty) }

    /**
     * The first prompt of [kind] a session authority's resume still lists
     * (`prompts[]`, `session_controls.py:858`), each shaped as its
     * `approval.request` / `clarify.request` payload.
     */
    private fun resumePrompt(obj: JsonObject, kind: String): JsonObject? =
        (obj["prompts"] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .firstOrNull { stringOf(it["kind"])?.trim() == kind }

    /**
     * The approval a `session.resume` result says Hermes still waits on
     * (`pending_approval`, `server.py:_pending_approval_request_payload`), with
     * the server request `open_requests` still lists for it, so a later
     * `request.cancel` can find the card (iOS `HermesClient.swift:3542`).
     */
    fun pendingApproval(resumeResult: JsonElement): Approval? {
        val obj = resumeResult as? JsonObject ?: return null
        val sessionId = nonBlank(stringOf(obj["session_id"]))?.trim()
            ?: nonBlank(stringOf(obj["resumed"]))?.trim()
        // The authority lists what it still waits on in `prompts[]`; the
        // prompt carries its own turn, so no `open_requests` match is needed.
        resumePrompt(obj, "approval")?.let { prompt ->
            return approval(prompt, sessionId ?: return null)?.takeIf { it.requestId.isNotEmpty() }
        }
        val payload = obj["pending_approval"] as? JsonObject ?: return null
        sessionId ?: return null
        val approval = approval(payload, sessionId) ?: return null
        if (approval.requestId.isEmpty()) return approval
        val serverRequestId = (obj["open_requests"] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .firstOrNull { entry ->
                stringOf(entry["method"])?.trim() == "approval" &&
                    stringOf((entry["params"] as? JsonObject)?.get("request_id"))?.trim() == approval.requestId
            }
            ?.let { nonBlank(stringOf(it["id"]))?.trim() }
        return if (serverRequestId != null) approval.copy(serverRequestId = serverRequestId) else approval
    }

    /**
     * The clarification a `session.resume` result says Hermes still waits on
     * (`pending_clarify`). The snapshot is the gateway's current truth: its
     * questions and locked answers outrank local presentation state (iOS
     * `ClarifyActivitySource.authoritativeSnapshot`, `AppState+Clarify.swift:698-774`).
     */
    fun pendingClarify(resumeResult: JsonElement): ClarifyActivity? {
        val obj = resumeResult as? JsonObject ?: return null
        val payload = resumePrompt(obj, "clarify")
            ?: obj["pending_clarify"] as? JsonObject
            ?: return null
        val requestId = firstNonBlank(
            stringOf(payload["request_id"]),
            stringOf(payload["prompt_id"]),
            stringOf(payload["requestId"]),
            stringOf(payload["id"]),
        )?.trim() ?: return null
        return clarify(payload, requestId)
            ?.copy(executionGeneration = SessionAuthority.exactLong(payload["execution_generation"]))
    }

    // ------------------------------------------------------------------
    // message.react / message.reaction
    // ------------------------------------------------------------------

    /** A `MessageReaction` list as Hermes sends it (result, event, stored metadata). */
    fun messageReactions(value: JsonElement?): List<MessageReaction> {
        val rows = when (value) {
            is JsonArray -> value
            is JsonObject -> value["reactions"] as? JsonArray ?: return emptyList()
            else -> return emptyList()
        }
        return rows.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val emoji = stringOf(obj["emoji"])?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val author = stringOf(obj["author"])?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            MessageReaction(emoji = emoji, author = author, at = numberOf(obj["at"]))
        }
    }

    /** `message.react` result `{ row_id, reactions }`; null when the row is missing. */
    fun reactionResult(result: JsonElement): ReactionResult? {
        val obj = result as? JsonObject ?: return null
        val rowId = longOf(obj["row_id"])?.takeIf { it > 0 } ?: return null
        return ReactionResult(rowId = rowId, reactions = messageReactions(obj["reactions"]))
    }

    // ------------------------------------------------------------------
    // slash commands
    // ------------------------------------------------------------------

    /** Commands Hermes refuses for a chat like Conduit's that Conduit has no route for. */
    val slashCommandsWithoutConduitRoute: Set<String> = setOf(
        "backup", "battery", "browser", "config", "copy", "discard",
        "export", "focus", "handoff", "hatch", "generate-pet", "history",
        "image", "import", "indicator", "journey", "learning", "memory-graph",
        "mute", "palette", "paste", "pet", "platform", "plugins", "prompt",
        "compose", "quit", "exit", "redraw", "reload", "restart", "resume", "rewind",
        "save", "sessions", "sethome", "set-home", "skin",
        "snapshot", "snap", "start", "statusbar", "sb", "subscription",
        "upgrade", "timestamps", "ts", "tools", "topic", "update",
        "wake", "worktree",
    )

    /** Commands Conduit runs itself without Hermes' subcommands. */
    private val slashCommandsWithoutHermesSubcommands: Set<String> = setOf("queue")

    /** Argument words for commands Conduit runs itself. */
    val conduitSlashSubcommands: Map<String, List<String>> = mapOf("reload-mcp" to listOf("now", "always"))

    /**
     * The common Hermes commands kept discoverable even when an older gateway
     * returns only skill entries from `commands.catalog`. English copy copied
     * verbatim from the iOS app (`AppState+SlashCommands.swift:25`).
     */
    val builtInSlashCommands: List<SlashCommand> = listOf(
        SlashCommand("new", listOf("reset", "clear"), "Start a new conversation", "Session"),
        SlashCommand("branch", listOf("fork"), "Branch this conversation into a new chat", "Session"),
        SlashCommand("model", description = "Open the model and run settings", category = "Session"),
        SlashCommand("yolo", description = "Toggle automatic tool approval", category = "Session"),
        SlashCommand("help", listOf("commands"), "Show available slash commands", "Session"),
        SlashCommand("agents", listOf("tasks"), "Show this chat's agents and background processes", "Hermes"),
        SlashCommand("approvals", description = "Show or set approval mode", category = "Hermes"),
        SlashCommand("background", listOf("bg"), "Run a prompt in the background", "Hermes"),
        SlashCommand("btw", description = "Ask a side question about this chat", category = "Hermes"),
        SlashCommand("compress", listOf("compact"), "Compress this conversation context", "Hermes"),
        SlashCommand("debug", description = "Create a debug report", category = "Hermes"),
        SlashCommand("goal", description = "Manage this session's standing goal", category = "Hermes"),
        SlashCommand("personality", description = "Switch the session personality", category = "Hermes"),
        SlashCommand("reload-mcp", listOf("reload_mcp"), "Reload MCP servers from config", "Hermes"),
        SlashCommand("reload-skills", listOf("reload_skills"), "Rescan installed skills", "Hermes"),
        SlashCommand("queue", listOf("q"), "Queue a prompt for the next turn", "Hermes"),
        SlashCommand("retry", description = "Retry the last user message", category = "Hermes"),
        SlashCommand("rollback", description = "List or restore file checkpoints", category = "Hermes"),
        SlashCommand("status", description = "Show current session status", category = "Hermes"),
        SlashCommand("steer", listOf("s"), "Steer the current run", "Hermes"),
        SlashCommand("stop", description = "Stop the reply and background processes", category = "Hermes"),
        SlashCommand("undo", description = "Remove the last user and assistant exchange", category = "Hermes"),
        SlashCommand("usage", description = "Show this session's token usage", category = "Hermes"),
        SlashCommand("version", description = "Show the Hermes Agent version", category = "Hermes"),
    )

    /** `commands.catalog` -> commands merged with built-ins, sorted by name. */
    fun slashCatalog(payload: JsonElement): SlashCatalog {
        val obj = payload as? JsonObject ?: return SlashCatalog(builtInSlashCommands, conduitSlashSubcommands)
        val commands = LinkedHashMap<String, SlashCommand>()

        fun add(command: SlashCommand) {
            if (command.name.isEmpty() || commands.containsKey(command.name)) return
            if (command.category != "User commands" && command.name in slashCommandsWithoutConduitRoute) return
            commands[command.name] = command
        }

        (obj["categories"] as? JsonArray)?.forEach { category ->
            val categoryObject = category as? JsonObject ?: return@forEach
            val categoryName = stringOf(categoryObject["name"])?.trim()
            (categoryObject["pairs"] as? JsonArray)?.forEach { pair ->
                slashCommand(pair, categoryName)?.let(::add)
            }
        }

        (obj["pairs"] as? JsonArray)?.forEach { pair ->
            slashCommand(pair, "Skills & extensions")?.let(::add)
        }

        (obj["canon"] as? JsonObject)?.forEach { (rawAlias, rawCanonical) ->
            val alias = normalizedSlashName(rawAlias)
            val canonical = normalizedSlashName(stringOf(rawCanonical) ?: "")
            val command = commands[canonical]
            if (alias.isNotEmpty() && alias != canonical && command != null && alias !in command.aliases) {
                commands[canonical] = command.copy(aliases = (command.aliases + alias).sorted())
            }
        }

        builtInSlashCommands.forEach { if (!commands.containsKey(it.name)) commands[it.name] = it }

        return SlashCatalog(
            commands = commands.values.sortedBy { it.name.lowercase() },
            subcommands = slashSubcommands(obj),
        )
    }

    /** `commands.catalog`'s `sub` words by bare command name. */
    fun slashSubcommands(payload: JsonElement): Map<String, List<String>> {
        val obj = payload as? JsonObject ?: return conduitSlashSubcommands
        val meta = obj["commands"] as? JsonObject
        val map = LinkedHashMap<String, List<String>>()
        (obj["sub"] as? JsonObject)?.forEach { (rawName, value) ->
            val name = normalizedSlashName(rawName)
            if (name.isEmpty() || name in slashCommandsWithoutConduitRoute) return@forEach
            if (name in slashCommandsWithoutHermesSubcommands) return@forEach
            val narrowed = ((meta?.get("/$name") as? JsonObject)?.get("desktop_subcommands") as? JsonArray)
            val words = (narrowed ?: value as? JsonArray ?: return@forEach)
                .mapNotNull { stringOf(it)?.trim() }
                .filter { it.isNotEmpty() && !it.contains(" ") }
            if (words.isNotEmpty()) map[name] = words
        }
        conduitSlashSubcommands.forEach { (name, words) -> if (!map.containsKey(name)) map[name] = words }
        return map
    }

    /** Parsed `slash.exec` / `command.dispatch` result, matching iOS `handleSlashResult`. */
    fun slashExecResult(result: JsonElement): SlashExecResult {
        val obj = result as? JsonObject ?: return SlashExecResult.Empty
        fun field(vararg keys: String): String? = keys.firstNotNullOfOrNull { stringOf(obj[it])?.ifEmpty { null } }
        val output = field("output", "message", "notice")
        return when (stringOf(obj["type"])) {
            "send", "skill" -> field("message", "output", "notice")?.let(SlashExecResult::Send)
            "prefill" -> {
                val message = field("message", "output")
                val notice = field("notice")
                if (message != null || notice != null) SlashExecResult.Prefill(message, notice) else null
            }
            "alias" -> listOf("target", "command", "name")
                .firstNotNullOfOrNull { field(it)?.trim()?.trimStart('/')?.trim()?.ifEmpty { null } }
                ?.let(SlashExecResult::Alias) ?: output?.let(SlashExecResult::Print)
            else -> output?.let(SlashExecResult::Print)
        } ?: SlashExecResult.Empty
    }

    /** Commands that change the chat's goal, loop or heartbeat, old names included (iOS `sessionControlCommands`). */
    val sessionControlCommands: Set<String> = setOf("goal", "subgoal", "loop", "proactive", "heartbeat", "hb")

    /** What a `slash.exec` result prints: an exec/plugin output, a prefill notice, an alias's output. */
    fun slashOutput(result: JsonElement): String? = slashExecResult(result).printedText

    /**
     * `/title Rename` -> ("title", "Rename", "title Rename"). Null for text that
     * isn't a slash command; a bare "/" gives null.
     */
    fun parseSlashCommand(text: String): SlashInvocation? {
        val trimmed = text.trimStart()
        if (!trimmed.startsWith("/")) return null
        val cleaned = trimmed.trimStart('/').trim().ifEmpty { return null }
        val ws = cleaned.indexOfFirst(Char::isWhitespace)
        val first = if (ws < 0) cleaned else cleaned.substring(0, ws)
        val argument = if (ws < 0) "" else cleaned.substring(ws + 1).trimStart()
        return SlashInvocation(normalizedSlashName(first), argument, cleaned)
    }

    private fun slashCommand(value: JsonElement, category: String?): SlashCommand? {
        if (value is JsonArray) {
            val rawName = value.firstOrNull()?.let { stringOf(it) } ?: return null
            val name = normalizedSlashName(rawName)
            if (name.isEmpty()) return null
            val description = value.drop(1).firstOrNull()?.let { stringOf(it) }?.trim()
            return SlashCommand(
                name = name,
                description = description?.takeIf { it.isNotEmpty() } ?: "Hermes command",
                category = category,
            )
        }
        val obj = value as? JsonObject ?: return null
        val name = normalizedSlashName(stringOf(obj["name"]) ?: stringOf(obj["command"]) ?: "")
        if (name.isEmpty()) return null
        return SlashCommand(
            name = name,
            aliases = (obj["aliases"] as? JsonArray).orEmpty()
                .mapNotNull { stringOf(it) }
                .map { normalizedSlashName(it) }
                .filter { it.isNotEmpty() },
            description = stringOf(obj["description"]) ?: stringOf(obj["desc"]) ?: "Hermes command",
            category = category,
        )
    }

    /** Leading slashes dropped, whitespace trimmed, lowercased. */
    fun normalizedSlashName(value: String): String =
        value.trim().trimStart('/').lowercase()

    // ------------------------------------------------------------------
    // session.redirect
    // ------------------------------------------------------------------

    fun redirectOutcome(result: JsonElement): RedirectOutcome {
        val status = stringOf((result as? JsonObject)?.get("status"))?.trim()?.lowercase()
        return when (status) {
            "redirected" -> RedirectOutcome.Redirected
            "queued" -> RedirectOutcome.Queued
            else -> RedirectOutcome.Rejected
        }
    }

    // ------------------------------------------------------------------
    // clarify (plan 2, task 2.4)
    // ------------------------------------------------------------------

    /**
     * A `clarify` server request's params (plus its request id) -> [ClarifyActivity]
     * (iOS `MessageNormalizer.clarifyActivity`, `HermesClient.swift:7253`).
     * Null when no answerable question survives — a malformed payload is
     * dropped, never half-presented.
     */
    fun clarify(params: JsonObject, requestId: String): ClarifyActivity? {
        val id = requestId.trim()
        if (id.isEmpty()) return null
        val rawQuestions = params["questions"] as? JsonArray
        if (rawQuestions != null && rawQuestions.isNotEmpty()) {
            val questions = mutableListOf<ClarifyQuestion>()
            rawQuestions.forEach { entry ->
                // Preserve gateway order, drop duplicate qids: they key the card.
                val question = clarifyQuestion(entry as? JsonObject ?: return@forEach) ?: return@forEach
                if (questions.none { it.id == question.id }) questions += question
            }
            if (questions.isNotEmpty()) return ClarifyActivity(requestId = id, questions = questions)
            // A `questions[]` payload where nothing survived parsing falls
            // through to the scalar shape, as on iOS.
        }
        // Legacy scalar shape (also the single-question form older hosts emit).
        val text = scalarClarifyText(params) ?: return null
        val choices = clarifyChoices(params)
        return ClarifyActivity(
            requestId = id,
            questions = listOf(
                ClarifyQuestion(
                    id = "q0",
                    text = text,
                    choices = choices,
                    multiSelect = boolOf(params["multi_select"]) == true && choices.isNotEmpty(),
                    syntheticId = true,
                ),
            ),
        )
    }

    /** One batch question. A qid-less entry has no per-question protocol address and is dropped. */
    private fun clarifyQuestion(obj: JsonObject): ClarifyQuestion? {
        val text = scalarClarifyText(obj) ?: return null
        val qid = firstNonBlank(
            stringOf(obj["qid"]),
            stringOf(obj["question_id"]),
            stringOf(obj["id"]),
        )?.trim() ?: return null
        val choices = clarifyChoices(obj)
        return ClarifyQuestion(
            id = qid,
            text = text,
            choices = choices,
            multiSelect = boolOf(obj["multi_select"]) == true && choices.isNotEmpty(),
        )
    }

    private fun scalarClarifyText(obj: JsonObject): String? =
        listOf("question", "prompt", "text")
            .map { extractContent(obj[it])?.trim().orEmpty() }
            .firstOrNull { it.isNotEmpty() }

    /**
     * Choices accept the native string form plus the older label/value
     * object; duplicates by value are dropped (iOS `clarifyChoices`).
     */
    private fun clarifyChoices(obj: JsonObject): List<ClarifyChoice> {
        val raw = (obj["choices"] as? JsonArray) ?: (obj["options"] as? JsonArray) ?: return emptyList()
        val out = mutableListOf<ClarifyChoice>()
        raw.forEach { entry ->
            val choice = when (entry) {
                is JsonPrimitive -> {
                    val text = entry.contentOrNull?.trim().orEmpty()
                    if (text.isEmpty()) null else ClarifyChoice(label = text, value = text)
                }
                is JsonObject -> {
                    val label = listOf("label", "title", "text", "name", "value")
                        .map { extractContent(entry[it])?.trim().orEmpty() }
                        .firstOrNull { it.isNotEmpty() }
                    val value = listOf("value", "answer", "id")
                        .map { extractContent(entry[it])?.trim().orEmpty() }
                        .firstOrNull { it.isNotEmpty() } ?: label
                    if (label.isNullOrEmpty() || value.isNullOrEmpty()) null
                    else ClarifyChoice(label = label, value = value)
                }
                else -> null
            } ?: return@forEach
            if (out.none { it.value == choice.value }) out += choice
        }
        return out
    }

    /** A string, an object's text/content, or an array's joined parts (iOS `extractContent`). */
    private fun extractContent(el: JsonElement?): String? = when (el) {
        null, JsonNull -> null
        is JsonPrimitive -> el.contentOrNull
        is JsonObject -> extractContent(el["text"]) ?: extractContent(el["content"])
        is JsonArray -> el.joinToString("") { extractContent(it).orEmpty() }
    }

    // ------------------------------------------------------------------
    // session management (plan 2, task 2.2)
    // ------------------------------------------------------------------

    /**
     * `session.title` result `{ pending, title }` -> the title Hermes kept
     * (`Conduit/Services/HermesClient.swift:3682`, fixture `session_title.json`).
     */
    fun keptTitle(result: JsonElement): String? {
        val obj = result as? JsonObject ?: return null
        return stringOf(obj["title"])?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * `GET /api/sessions/{id}/mutation-snapshot` -> the identity a PATCH or
     * DELETE carries (iOS `SessionMutationIdentity.fields`,
     * `Conduit/Services/SessionMutationIdentity.swift:18`; fixture
     * `mutation_snapshot.json`). Null when the host reports no revision (an
     * older host takes the bare write).
     */
    fun mutationIdentity(snapshot: JsonElement): MutationIdentity? {
        val obj = snapshot as? JsonObject ?: return null
        val revision = longOf(obj["runtime_revision"])?.takeIf { it >= 0 } ?: return null
        val generation = longOf(obj["runtime_generation"])?.takeIf { it >= 0 }
        return MutationIdentity(
            revision = revision,
            generation = generation,
            requestId = java.util.UUID.randomUUID().toString().lowercase(),
        )
    }

    /** A session PATCH's answer (`http_pin.json`, `http_archive.json`, `http_unpin.json`). */
    fun sessionMutation(result: JsonElement): SessionMutationResult {
        val obj = result as? JsonObject ?: return SessionMutationResult(null, null, null)
        return SessionMutationResult(
            revision = longOf(obj["revision"]),
            pinned = boolOf(obj["pinned"]),
            archived = boolOf(obj["archived"]),
        )
    }

    /**
     * The Done plugin's answer -> every id it marks done: `{ done: [{ ids,
     * at, by }] }` (iOS `ChatDoneMarks.marks`,
     * `Conduit/Models/ChatDoneMarks.swift:105`). Null when the answer isn't
     * one, so a caller keeps what it had instead of clearing the marks.
     */
    fun doneMarks(answer: JsonElement): Set<String>? {
        val obj = answer as? JsonObject ?: return null
        val rows = (obj["done"] ?: obj["marks"]) as? JsonArray ?: return null
        val ids = LinkedHashSet<String>()
        rows.forEach { row ->
            val mark = row as? JsonObject ?: return@forEach
            (mark["ids"] as? JsonArray)?.forEach { id ->
                stringOf(id)?.takeIf { it.isNotBlank() }?.let { ids += it }
            }
        }
        return ids
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    /** `display_metadata` as an object, whether Hermes sent an object or its JSON string. */
    fun displayMetadata(value: JsonElement?): JsonObject? = when (value) {
        is JsonObject -> value
        is JsonPrimitive -> runCatching { Json.parseToJsonElement(value.content) as? JsonObject }.getOrNull()
        else -> null
    }

    private fun toolStepFromToolRow(obj: JsonObject): ToolStep = ToolStep(
        id = firstNonBlank(
            stringOf(obj["tool_id"]),
            stringOf(obj["tool_call_id"]),
            stringOf(obj["call_id"]),
            stringOf(obj["id"]),
        )?.trim(),
        name = firstNonBlank(stringOf(obj["name"]), stringOf(obj["tool_name"])) ?: "",
        input = firstDisplay(obj["input"], obj["args"], obj["arguments"], obj["args_text"]),
        output = firstDisplay(
            obj["output"],
            obj["result"],
            obj["tool_result"],
            obj["response"],
            obj["stdout"],
            obj["content"],
            obj["text"],
            obj["data"],
        ),
        done = true,
    )

    /** A segment's `turn_id`: one id for every segment of one agent turn. */
    private fun turnId(obj: JsonObject): String? = firstNonBlank(
        stringOf(obj["turn_id"]),
        stringOf(obj["turnId"]),
    )?.trim()

    private fun toolId(payload: JsonObject): String? = firstNonBlank(
        stringOf(payload["tool_id"]),
        stringOf(payload["tool_call_id"]),
        stringOf(payload["call_id"]),
    )?.trim()

    private fun firstToolInput(payload: JsonObject): String? = firstDisplay(
        payload["args_text"],
        payload["input"],
        payload["arguments"],
        payload["args"],
    )

    internal fun firstDisplay(vararg els: JsonElement?): String? =
        els.firstNotNullOfOrNull { displayString(it)?.takeIf { s -> s.isNotBlank() } }

    private fun firstNonBlank(vararg values: String?): String? =
        values.firstNotNullOfOrNull { nonBlank(it) }

    // ------------------------------------------------------------------
    // file.attach
    // ------------------------------------------------------------------

    /**
     * The `@file:` reference a `file.attach` reply names: its `ref_text`,
     * else one built from the staged path. iOS `fileAttachmentReference`
     * (`HermesClient.swift:5578-5596`).
     */
    fun fileAttachmentReference(result: JsonElement?): String? {
        val obj = result as? JsonObject ?: return null
        val reference = stringOf(obj["ref_text"])?.trim()
        if (reference != null && reference.startsWith("@file:") && reference.length > "@file:".length) {
            return reference
        }
        val path = listOf("ref_path", "path")
            .mapNotNull { stringOf(obj[it])?.trim()?.takeIf { value -> value.isNotEmpty() } }
            .firstOrNull()
            ?: return null
        return "@file:" + formatReferenceValue(path)
    }

    /**
     * Quotes a reference value that holds whitespace, brackets or quotes so
     * Hermes reads it back whole (its `format_reference_value`). iOS
     * `formatReferenceValue` (`HermesClient.swift:5600-5608`).
     */
    fun formatReferenceValue(value: String): String {
        val specials = " \t\r\n()[]{}<>\"'`"
        if (value.none { it in specials }) return value
        for (quote in listOf("`", "\"", "'")) {
            if (!value.contains(quote)) return "$quote$value$quote"
        }
        return value
    }

    private fun nonBlank(value: String?): String? = value?.takeIf { it.isNotBlank() }

    /** Profile names as Hermes tags them: trimmed, case-insensitively equal (iOS `profilesMatch`, AppState+SessionCatalog.swift:457-460). */
    private fun profilesMatch(lhs: String, rhs: String): Boolean =
        lhs.trim().equals(rhs.trim(), ignoreCase = true)

    /** String content, or a raw number/bool, or JSON for object/array; null otherwise. */
    private fun displayString(el: JsonElement?): String? = when (el) {
        null, JsonNull -> null
        is JsonPrimitive -> el.contentOrNull
        is JsonArray, is JsonObject -> el.toString()
    }

    private fun stringOf(el: JsonElement?): String? = when (el) {
        null, JsonNull -> null
        is JsonPrimitive -> el.contentOrNull
        else -> null
    }

    private fun numberOf(el: JsonElement?): Double? = (el as? JsonPrimitive)?.doubleOrNull

    private fun longOf(el: JsonElement?): Long? = when (el) {
        is JsonPrimitive -> el.contentOrNull?.trim()?.toLongOrNull()
            ?: el.doubleOrNull?.toLong()
        else -> null
    }

    private fun boolOf(el: JsonElement?): Boolean? = (el as? JsonPrimitive)?.booleanOrNull
}
