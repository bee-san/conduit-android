package app.conduit.android.voice.history

import app.conduit.android.data.OutboxStorage
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.DashboardHttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * A saved call and the chat it was made in (iOS `VoiceCallChatLink`): the
 * chat shows a "Voice call" card where the call started. Times in epoch
 * milliseconds.
 */
@Serializable
data class VoiceCallLink(
    val callId: String,
    val dashboard: String,
    val profile: String,
    /** The ids the chat has had, newest last. */
    val chatIds: List<String>,
    val startedAt: Long,
    val endedAt: Long,
    /** The call's own row; null when it is kept with the chat. */
    val rowId: String? = null,
)

/** A call waiting for its host to take it (iOS `VoiceTranscriptOutbox.Entry`). */
@Serializable
data class QueuedVoiceCall(
    val dashboard: String,
    val profile: String,
    val save: VoiceTranscriptSave,
    val queuedAt: Long,
    /** The chat's card, added once the call is saved. */
    val link: VoiceCallLink? = null,
)

/** One answer from Hermes' model outside any chat (`llm.oneshot`); null when it couldn't give one. */
fun interface VoiceOneshot {
    suspend fun ask(task: String, instructions: String, input: String, profile: String, maxTokens: Int): String?
}

/** What Settings > Voice says about calls not saved yet. */
data class VoiceSavesState(
    val pending: Int = 0,
    /** The host said it can't store calls. */
    val blocked: Boolean = false,
    val saving: Boolean = false,
    /** What Save Now did, when a call is still waiting. */
    val result: String? = null,
)

/**
 * Saves live calls on the Hermes host and remembers which chats have them
 * (iOS `VoiceTranscriptOutbox`, `VoiceCallChatLinks` and
 * `AppState+Voice.swift`). A call is queued on the device while it runs and
 * sent once it ends, since a save during a call stalls it; what the host
 * doesn't take stays queued for 7 days and is retried with the chat list.
 */
class VoiceCallStore(
    private val storage: OutboxStorage,
    private val api: () -> VoiceHistoryApi?,
    /** The dashboard signed in to now; a call is only ever saved to its own. */
    private val dashboard: () -> String?,
    private val profile: () -> String,
    private val oneshot: VoiceOneshot = VoiceOneshot { _, _, _, _, _ -> null },
    /** Settings > Voice > Save calls to Sessions. While it is off, a queued call leaves the phone only by Save Now. */
    private val savesByItself: () -> Boolean = { true },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val saving = Mutex()
    private var queue: List<QueuedVoiceCall> = load(OUTBOX_KEY)
    private val _links = MutableStateFlow(load<VoiceCallLink>(LINKS_KEY))

    /** Every known call, oldest first. */
    val links: StateFlow<List<VoiceCallLink>> = _links.asStateFlow()

    private val _callRows = MutableStateFlow<Set<RowKey>>(emptySet())

    /** Changes when [savedCall] may answer differently. */
    val callRows: StateFlow<*> = _callRows.asStateFlow()

    private val _rowSaved = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** A call was saved as a chat of its own, or added to one: the chat list has news. */
    val rowSaved: SharedFlow<Unit> = _rowSaved.asSharedFlow()

    /** The call running now: its queued copy waits for it to end. */
    @Volatile private var running: String? = null
    private val _saves = MutableStateFlow(VoiceSavesState())
    val saves: StateFlow<VoiceSavesState> = _saves.asStateFlow()

    /** The dashboards and profiles whose calls were read. */
    private val read: MutableSet<Pair<String?, String>> = ConcurrentHashMap.newKeySet()

    private data class RowKey(val dashboard: String, val profile: String, val id: String)

    init {
        prune()
    }

    /** The saved call among a chat's [ids]: voice started in it resumes that call. */
    fun savedCall(ids: Set<String>, profile: String): String? {
        val dashboard = dashboard() ?: return null
        return ids.firstOrNull { RowKey(dashboard, profile, it) in _callRows.value }
    }

    /** The cards of the chat known by [ids]. */
    fun linksFor(ids: Set<String>, profile: String): List<VoiceCallLink> {
        val dashboard = dashboard() ?: return emptyList()
        return _links.value.filter { link ->
            link.dashboard == dashboard && link.profile == profile && link.chatIds.any { it in ids }
        }
    }

    // --- a call's life ---

    /** A call started: nothing is sent to the host until it ends. */
    fun begin(callId: String) {
        running = callId
    }

    /** Keeps a running call's turns on the device, so a call the app loses is saved later. */
    fun checkpoint(call: QueuedVoiceCall) = put(call)

    /** The call [callId] ended: [call] is what it said, null when there is nothing to save. */
    suspend fun finish(callId: String, call: QueuedVoiceCall?) {
        // Queued first, so a retry running right now can't send the shorter checkpoint in its place.
        if (call == null) change { queue -> queue.filterNot { it.save.callId == callId } } else put(call)
        if (running == callId) running = null
        publish()
        drain()
    }

    /** A dashboard was removed: nothing said on its calls stays on the phone. */
    fun forgetDashboard(id: String) {
        change { queue -> queue.filterNot { it.dashboard == id } }
        editLinks { links -> links.filterNot { it.dashboard == id } }
        _callRows.update { rows -> rows.filterNot { it.dashboard == id }.toSet() }
    }

    private fun put(call: QueuedVoiceCall) = change { queue ->
        (queue.filterNot { it.save.callId == call.save.callId } + call).takeLast(MAXIMUM_QUEUED)
    }

    /**
     * Retries what is queued for the open dashboard, oldest first. [asked] by the user, it goes on with saving off
     * too, for the open profile's calls: those are the ones Settings counts. Returns the last reason a call didn't save.
     */
    suspend fun drain(asked: Boolean = false): Throwable? = saving.withLock {
        prune()
        var failure: Throwable? = null
        val here = dashboard() ?: return@withLock null
        val client = api() ?: return@withLock null
        val mayGo = { asked || savesByItself() }
        for (entry in waiting(here).filter { !asked || it.profile == profile() }) {
            if (running != null || !mayGo()) break
            // Switched meanwhile: the rest stay queued for this dashboard.
            if (dashboard() != here) break
            val error = settle(entry, client, mayGo) ?: continue
            failure = error
            // The host refused this call alone: those behind it still save.
            val refused = error is VoiceHistoryException.RowUnavailable || (error as? DashboardHttpException)?.status in setOf(400, 413)
            if (error is VoiceHistoryException.CannotSave) _saves.update { it.copy(blocked = true) }
            if (!refused) break
        }
        if (failure == null) _saves.update { it.copy(blocked = false) }
        publish()
        failure
    }

    /** Saves one queued call and files it; the reason when the host didn't take it. */
    private suspend fun settle(queued: QueuedVoiceCall, client: VoiceHistoryApi, mayGo: () -> Boolean): Throwable? {
        var entry = queued
        repeat(2) {
            // Saving may be turned off at any step, and the title is made from the call's words too.
            if (!mayGo()) return null
            val save = entry.save
            if (save.sessionId == null && save.chatId == null && save.title == null) {
                // Kept with the queued call, so a retry doesn't ask for another.
                val title = title(save.turns, entry.profile) ?: fallbackTitle(entry.queuedAt)
                entry = entry.copy(save = save.copy(title = title))
                replace(entry, entry)
            }
            try {
                val result = client.save(entry.save, entry.profile, mayGo) ?: return null
                replace(entry, null)
                file(entry, result)
                return null
            } catch (e: CancellationException) {
                throw e
            } catch (e: VoiceHistoryException.RowUnavailable) {
                // The chat or the row is gone: the call becomes a row of its own.
                if (save.sessionId == null && save.chatId == null) return e
                val alone = entry.copy(
                    save = save.copy(callId = UUID.randomUUID().toString(), sessionId = null, chatId = null, ringId = null, title = null),
                    link = null,
                )
                replace(entry, alone)
                entry = alone
            } catch (e: Exception) {
                return e
            }
        }
        return null
    }

    private fun file(entry: QueuedVoiceCall, result: VoiceSaveResult) {
        result.sessionId?.let { row ->
            _callRows.update { it + RowKey(entry.dashboard, entry.profile, row) }
            _rowSaved.tryEmit(Unit)
        }
        val link = entry.link ?: return
        val ids = (link.chatIds - setOfNotNull(result.chatId)) + listOfNotNull(result.chatId)
        addLinks(listOf(link.copy(rowId = result.sessionId, chatIds = ids)))
    }

    /** Hermes' title for a call that gets a row of its own; null when it couldn't make one. */
    private suspend fun title(turns: List<VoiceTranscriptTurn>, profile: String): String? {
        val opening = VoiceResumePlan.lines(turns.take(6).map { VoiceResumeTurn(it.isUser, it.text.take(300)) })
        return oneshot.ask("title_generation", TITLE_INSTRUCTIONS, opening, profile, 60)
            ?.trim { it.isWhitespace() || it in "\"'“”‘’" }?.take(80)?.takeIf { it.isNotEmpty() }
    }

    /**
     * What a call that goes on with the saved call [rowId] is told of it
     * (iOS `voiceResumeContext`). A long call's older turns are summarized
     * once and the summary kept on the host.
     */
    suspend fun resumeContext(rowId: String, profile: String, turns: List<VoiceResumeTurn>): VoiceResumeContext {
        val client = api()
        // A failed read isn't "no summary": one made now mustn't replace it.
        var readFailed = client == null
        val stored = try {
            client?.summary(rowId, profile)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            readFailed = true
            null
        }
        return when (val plan = VoiceResumePlan.plan(turns, stored)) {
            is VoiceResumePlan.Ready -> plan.context
            is VoiceResumePlan.NeedsSummary -> {
                val text = oneshot.ask(
                    "compression", VoiceResumePlan.SUMMARY_INSTRUCTIONS, VoiceResumePlan.summaryInput(plan.older), profile, 600,
                )
                if (text != null && !readFailed) {
                    try {
                        client?.storeSummary(VoiceResumeSummary(text, plan.older.size), rowId, profile)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Made again for the next resume.
                    }
                }
                VoiceResumeContext(text, plan.recent)
            }
        }
    }

    /** Settings > Voice > Save Now. */
    suspend fun saveNow() {
        if (_saves.value.saving) return
        _saves.update { it.copy(saving = true, result = null) }
        try {
            val before = _saves.value.pending
            val failure = drain(asked = true)
            val left = _saves.value.pending
            _saves.update { it.copy(result = if (left > 0) resultLine(before - left, left, failure) else null) }
        } finally {
            _saves.update { it.copy(saving = false) }
        }
    }

    private fun resultLine(saved: Int, waiting: Int, failure: Throwable?): String {
        if (running != null) return tr("Calls save once the live call ends.")
        val reason = when (failure) {
            is VoiceHistoryException.CannotSave -> tr("Your Hermes server can't save these calls yet.")
            is VoiceHistoryException.Busy -> tr("Hermes is busy with that conversation. Try again in a moment.")
            is DashboardHttpException -> failure.userMessage
            is VoiceHistoryException -> tr("The dashboard answered unexpectedly. Try again.")
            else -> tr("Conduit couldn't reach your Hermes server.")
        }
        return if (saved > 0) trf("Saved %s. Still waiting: %s. %s", saved, waiting, reason) else trf("Nothing saved. %s", reason)
    }

    // --- what the host has ---

    /**
     * Reads which rows of [profile] are saved calls and which chats have
     * calls, those other devices made included, then retries the queue.
     */
    suspend fun refresh(profile: String) {
        prune()
        val here = dashboard() ?: return
        val client = api() ?: return
        val tags = try {
            client.tags(profile)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (tags != null && dashboard() == here) {
            read += here to profile
            _callRows.update { rows ->
                rows.filterNot { it.dashboard == here && it.profile == profile }.toSet() + tags.callRows.map { RowKey(here, profile, it) }
            }
            adopt(tags, here, profile)
        }
        drain()
    }

    /** [refresh], unless [profile]'s calls were already read since Conduit started. */
    suspend fun refreshOnce(profile: String) {
        if (dashboard() to profile !in read) refresh(profile)
    }

    /** Links the calls the host keeps with chats; a compressed chat's known calls move to its newest id. */
    private fun adopt(tags: VoiceTags, dashboard: String, profile: String) {
        val known = _links.value.associateBy { it.callId }
        addLinks(
            tags.chatCalls.map { call ->
                val ids = tags.chatChains[call.chatId].orEmpty() + call.chatId
                val link = known[call.callId] ?: VoiceCallLink(
                    callId = call.callId,
                    dashboard = dashboard,
                    profile = profile,
                    chatIds = emptyList(),
                    startedAt = (call.startedAt * 1000).toLong(),
                    endedAt = (call.endedAt * 1000).toLong(),
                )
                link.copy(chatIds = (link.chatIds.filterNot { it in ids } + ids.distinct()).takeLast(MAXIMUM_CHAT_IDS))
            },
        )
    }

    /** One kept call's transcript; null when the host no longer has it. */
    suspend fun transcript(link: VoiceCallLink): VoiceChatCall? {
        val chat = link.chatIds.lastOrNull() ?: return null
        return api()?.chatCall(chat, link.callId, link.profile)
    }

    // --- storage ---

    private fun addLinks(added: List<VoiceCallLink>) = editLinks { links ->
        val ids = added.map { it.callId }.toSet()
        (links.filterNot { it.callId in ids } + added).sortedBy { it.startedAt }.takeLast(MAXIMUM_LINKS)
    }

    private fun editLinks(edit: (List<VoiceCallLink>) -> List<VoiceCallLink>) = synchronized(lock) {
        val next = edit(_links.value)
        if (next != _links.value) {
            _links.value = next
            storage.putSync(LINKS_KEY, json.encodeToString(next))
        }
    }

    private fun replace(old: QueuedVoiceCall, new: QueuedVoiceCall?) = change { queue ->
        queue.mapNotNull { if (it.save.callId == old.save.callId) new else it }
    }

    private fun change(edit: (List<QueuedVoiceCall>) -> List<QueuedVoiceCall>) {
        synchronized(lock) {
            queue = edit(queue).filterNot(::isTooOld)
            if (queue.isEmpty()) storage.removeSync(OUTBOX_KEY) else storage.putSync(OUTBOX_KEY, json.encodeToString(queue))
        }
        publish()
    }

    private fun isTooOld(call: QueuedVoiceCall) = now() - call.queuedAt > MAXIMUM_AGE_MS

    /** Drops what waited too long, also when no host is there to ask. */
    fun prune() {
        if (synchronized(lock) { queue.any(::isTooOld) }) change { it }
    }

    private fun waiting(dashboard: String) = synchronized(lock) {
        queue.filter { it.dashboard == dashboard && it.save.callId != running }
    }

    /** Counts the open profile's unsaved calls again (after a switch too). */
    fun publish() {
        val profile = profile()
        val pending = dashboard()?.let { here -> waiting(here).count { it.profile == profile } } ?: 0
        _saves.update {
            if (pending == 0) it.copy(pending = 0, blocked = false, result = null) else it.copy(pending = pending)
        }
    }

    private inline fun <reified T> load(key: String): List<T> =
        storage.get(key)?.let { runCatching { json.decodeFromString<List<T>>(it) }.getOrNull() }.orEmpty()

    companion object {
        const val MAXIMUM_QUEUED = 20
        const val MAXIMUM_AGE_MS = 7L * 24 * 60 * 60 * 1000
        const val MAXIMUM_LINKS = 300
        const val MAXIMUM_CHAT_IDS = 9
        private const val OUTBOX_KEY = "outbox"
        private const val LINKS_KEY = "links"
        private val json = Json { ignoreUnknownKeys = true }

        /** iOS `generatedVoiceCallTitle`; written for the model, so not localized. */
        private const val TITLE_INSTRUCTIONS = "Generate a short, descriptive title (3-7 words) for a voice conversation that starts with the following exchange. Write it in the language the user speaks. Return ONLY the title text, nothing else. No quotes, no punctuation at the end, no prefixes."

        fun fallbackTitle(at: Long): String =
            trf("Voice call · %s", DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(at)))
    }
}
