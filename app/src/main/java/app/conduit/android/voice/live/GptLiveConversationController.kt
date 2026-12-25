package app.conduit.android.voice.live

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.launch.SharedPictureKind
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.voice.CallTranscript
import app.conduit.android.voice.VoiceCall
import app.conduit.android.voice.VoiceChatPort
import app.conduit.android.voice.VoicePrefs
import app.conduit.android.voice.VoiceSpokenCommands
import app.conduit.android.voice.VoiceState
import app.conduit.android.voice.VoiceTurnWatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/**
 * The GPT-Live voice conversation (iOS `GPTLiveConversationController`): the phone talks to GPT-Live over WebRTC, on a
 * session the Hermes host starts on its ChatGPT sign-in or API key. What needs Hermes comes back as a delegation,
 * which goes to the chat this call is attached to; Hermes' reply is handed to the model, which tells the user.
 *
 * A lost connection is replaced by a new session with the conversation so far as its history.
 */
class GptLiveConversationController(
    private val prefs: VoicePrefs,
    private val client: GptLiveClient,
    private val chat: VoiceChatPort,
    /** Whether the user lets OpenAI hear them: asked before every call (iOS `missingConsent`). */
    private val hasConsent: () -> Boolean,
    private val makePeer: (GptLivePeer.Listener) -> GptLivePeer,
    /** The profile's persona, asked for only when the user allowed sending it to OpenAI. */
    private val personality: suspend () -> String? = { null },
    private val languageTag: () -> String? = { null },
    /** The user answered a call Hermes placed: it is billed to the API key only if they allowed that too. */
    private val isCallFromHermes: Boolean = false,
    private val pendingPictureKind: () -> SharedPictureKind? = { null },
    /** What a resumed call is told of the saved one; empty for a new call. */
    private val earlierConversation: suspend () -> String = { "" },
    /** Conduit is on screen, or Android's call system shows this call. */
    private val isAttended: () -> Boolean = { true },
    /** The call ended by voice or at its time limit, and the goodbye has played. */
    private val onEnded: () -> Unit = {},
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) : VoiceCall, GptLiveSession.Listener {
    override var state: VoiceState by mutableStateOf(VoiceState.Idle)
        private set
    override var isMicrophonePaused by mutableStateOf(false)
        private set
    override var isOutputMuted by mutableStateOf(false)
        private set
    override var isActive by mutableStateOf(false)
        private set
    override var isConnecting by mutableStateOf(false)
        private set
    override var level by mutableFloatStateOf(0f)
        private set
    override var lastHeard by mutableStateOf("")
        private set
    override var lastReply by mutableStateOf("")
        private set
    override var note by mutableStateOf("")
        private set

    /** GPT-Live has no event that stops its voice: talking over it does. */
    override val interruptAvailable: Boolean get() = false
    override val outputLevel: Float get() = session?.outputLevel ?: 0f
    override val transcript = CallTranscript()

    /** One side's turn. [handled]: its words went to Hermes already. */
    private inner class Line(val isUser: Boolean, text: String, var handled: Boolean = false) {
        private val id = transcript.hold(isUser, text)
        var text = text
            set(value) {
                field = value
                transcript.revise(id, value)
            }

        fun finish() = transcript.close(id, keep = hasWords(text))
    }

    /** A delegation is only known to the session that made it. */
    private class Delegation(val id: String, val session: GptLiveSession?)
    private class Notice(
        val text: String,
        val channel: GptLiveProtocol.Channel,
        val answers: Delegation? = null,
        val isResult: Boolean = false,
    )

    private var session: GptLiveSession? = null
    private var billing = GptLiveBilling.Subscription
    private var persona: String? = null
    private var earlier: String? = null
    private var briefing = ""
    private var startJob: Job? = null
    private var tickJob: Job? = null
    private var askJob: Job? = null
    private var limitJob: Job? = null

    private val lines = mutableListOf<Line>()
    private var userLine: Line? = null
        set(value) {
            if (value !== field) field?.finish()
            field = value
        }
    private var modelLine: Line? = null
        set(value) {
            if (value !== field) field?.finish()
            field = value
        }

    /** The captions run on while the same side has the floor, over several of its turns. */
    private var heardOpen = false
    private var repliedOpen = false

    /** The ids seen on this call: one that comes again must not take new words with it. */
    private val delegations = mutableSetOf<String>()

    /**
     * A delegation that came before the words it is about, which must begin by [until]. Only the speech that had begun
     * by then may say it in [anyWords]; any other turn has to say the same [words] (iOS `waitForWords`).
     */
    private class Early(val delegation: Delegation, val words: String, var anyWords: Boolean, val until: Long)
    private var early: Early? = null

    private var speechStartedAt = NEVER
    private var lastUserSpeechAt = NEVER
    private var lastModelSpeechAt = NEVER
    private var lastModelTurnEndedAt = NEVER
    private var handledUntil = NEVER
    private var lastAttendedAt = NEVER

    /** What waits until nobody speaks: Hermes' replies, and quiet notes. */
    private val notices = ArrayDeque<Notice>()
    private var awaitingSpeechUntil = NEVER

    /** The results handed to the model since it last finished speaking: a lost connection takes them along. */
    private val untold = mutableListOf<Notice>()

    /** A request is taken, and its last words may still come. */
    private var isSettling = false

    /** Hermes can't go on with the request before the user answers in the chat. */
    private var waitsForUser = false

    /** The number of the reconnect under way; null while the call is up or starting. */
    private var rejoinAttempt: Int? = null
    private var endRequestedAt: Long? = null

    // --- starting ---

    override fun start() {
        // Nothing reaches OpenAI, and the host starts no session, until the user has allowed it.
        if (isActive || !hasConsent()) return
        isActive = true
        isConnecting = true
        state = VoiceState.Thinking
        lastAttendedAt = now()
        billing = if (isCallFromHermes && !prefs.gptLiveApiHermesCalls) GptLiveBilling.Subscription else prefs.gptLiveBilling
        startJob = scope.launch {
            try {
                client.availability(billing).userFacingReason?.let { return@launch fail(it) }
                persona = if (prefs.gptLivePersonality) personality() else null
                earlier = earlier ?: earlierConversation()
                openSession()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(dashboardErrorMessage(e))
            }
        }
        tickJob = scope.launch {
            while (true) {
                delay(TICK_MS)
                tick()
            }
        }
    }

    private fun openSession() {
        // Anew for each session: a picture may have come or gone since the last one. That makes a note about it old.
        notices.removeAll { it.channel == GptLiveProtocol.Channel.Commentary }
        val rules = GptLiveInstructions.briefing(
            personality = persona,
            answerLength = LiveAnswerLength.of(prefs.liveAnswerLength),
            languageName = GeminiLiveInstructions.languageName(languageTag()),
            pendingPictureKind = pendingPictureKind(),
        )
        briefing = GptLiveInstructions.withBlock(rules, earlier)
        val live = GptLiveSession(
            scope = scope,
            client = client,
            billing = billing,
            history = history(),
            voice = if (billing == GptLiveBilling.Api) prefs.gptLiveApiVoice else prefs.gptLiveVoice,
            briefing = briefing,
            listener = this,
            now = now,
            makePeer = makePeer,
        )
        session = live
        live.setMicrophoneEnabled(!isMicrophonePaused)
        live.setSpeakerEnabled(!isOutputMuted)
        live.start()
    }

    /** The newest turns of this call that fit in what the host makes room for, oldest first. */
    private fun history(): List<JsonObject> {
        var size = 0
        return lines.filter { it.text.isNotBlank() }.asReversed()
            .takeWhile { size += it.text.length; size <= HISTORY_CHARS }
            .asReversed()
            .map { GptLiveProtocol.historyItem(it.isUser, it.text.trim()) }
    }

    override fun onStateChange(session: GptLiveSession, state: GptLiveSession.State) {
        if (session !== this.session || !isActive) return
        when (state) {
            GptLiveSession.State.Connecting -> Unit
            GptLiveSession.State.Ready -> ready(session)
            GptLiveSession.State.Dropped -> if (endRequestedAt != null) finishEnding() else rejoin(attempt = 0)
            GptLiveSession.State.Ended -> stopped(tr("GPT-Live ended the conversation."), isTerminal = false)
            is GptLiveSession.State.Failed -> stopped(state.message, state.isTerminal)
        }
    }

    private fun ready(live: GptLiveSession) {
        isConnecting = false
        val answer = live.answer
        if (answer?.briefingApplied != true) {
            val text = GptLiveInstructions.withBlock(briefing, answer?.voiceInstructions)
            live.append(text, GptLiveProtocol.Channel.Instructions)
        } else if (answer.briefingRest != null) {
            live.append(answer.briefingRest, GptLiveProtocol.Channel.Instructions)
        }
        note = listOfNotNull(
            billing.badge,
            answer?.voice?.let { used ->
                val asked = if (billing == GptLiveBilling.Api) prefs.gptLiveApiVoice else prefs.gptLiveVoice
                if (asked == null || used.equals(asked, ignoreCase = true)) null
                else trf("Your Hermes server used the voice %s instead of %s.", used, asked)
            },
        ).joinToString("\n")
        if (rejoinAttempt != null) {
            rejoinAttempt = null
            live.append(GptLiveInstructions.REJOIN_NOTE, GptLiveProtocol.Channel.Speakable)
            awaitingSpeechUntil = now() + SPEECH_GRACE_MS
        }
        startTimeLimit()
        rest()
    }

    /** Opens a new session for the same call: at once the first time, then after 1, 2 and 4 seconds. */
    private fun rejoin(attempt: Int) {
        rejoinAttempt = attempt
        isConnecting = true
        notices.addAll(0, untold)
        untold.clear()
        userLine = null
        modelLine = null
        early = null
        speechStartedAt = NEVER
        awaitingSpeechUntil = NEVER
        startJob = scope.launch {
            if (attempt > 0) delay(1_000L shl (attempt - 1))
            // A call that began to end meanwhile needs no new session, which would listen again.
            if (endRequestedAt == null) openSession()
        }
    }

    /** The session is gone and wasn't asked to be. */
    private fun stopped(message: String, isTerminal: Boolean) {
        val attempt = rejoinAttempt
        when {
            endRequestedAt != null -> finishEnding()
            attempt != null && !isTerminal && attempt < MAX_REJOIN_ATTEMPTS -> rejoin(attempt + 1)
            else -> fail(message)
        }
    }

    private fun startTimeLimit() {
        val minutes = prefs.gptLiveApiMaxMinutes
        if (billing != GptLiveBilling.Api || minutes == 0 || limitJob != null) return
        // Runs on through a reconnect: it is the call's limit, not the session's.
        limitJob = scope.launch {
            delay(minutes * 60_000L)
            note = tr("This call reached its time limit on the API key.")
            session?.append(GptLiveInstructions.TIME_LIMIT_GOODBYE, GptLiveProtocol.Channel.Speakable)
            requestEnd()
            // Waits for the goodbye to begin, or it would be cut off.
            awaitingSpeechUntil = now() + SPEECH_GRACE_MS
        }
    }

    // --- what is said ---

    override fun onEvent(event: GptLiveProtocol.ServerEvent) {
        if (!isActive) return
        when (event) {
            GptLiveProtocol.ServerEvent.SpeechStarted -> {
                early?.anyWords = false
                speechStartedAt = now()
                lastUserSpeechAt = now()
                handledUntil = NEVER
            }
            is GptLiveProtocol.ServerEvent.InputTranscript -> hear(event.text)
            is GptLiveProtocol.ServerEvent.OutputTranscript -> say(event.text)
            is GptLiveProtocol.ServerEvent.TurnDone -> if (event.isUser) userFinished(event.transcript.trim()) else modelFinished(event.transcript.trim())
            is GptLiveProtocol.ServerEvent.Delegation -> if (delegations.add(event.id)) take(Delegation(event.id, session), event.text)
            else -> Unit
        }
    }

    private fun hear(text: String) {
        lastUserSpeechAt = now()
        val open = userLine
        if (open != null) {
            open.text += text
        } else {
            if (text.isBlank()) return
            early = early?.takeIf { now() <= it.until }
            // The last words of a request can come just after the delegation that took it.
            userLine = Line(isUser = true, text, handled = now() <= handledUntil).also { lines += it }
            handledUntil = NEVER
        }
        if (!heardOpen) { lastHeard = ""; heardOpen = true }
        lastHeard += if (open == null && lastHeard.isNotEmpty()) " ${text.trimStart()}" else text
        repliedOpen = false
    }

    private fun say(text: String) {
        lastModelSpeechAt = now()
        handledUntil = NEVER
        val open = modelLine
        if (open != null) open.text += text
        else modelLine = Line(isUser = false, text).also { lines += it }
        if (!repliedOpen) { lastReply = ""; repliedOpen = true }
        lastReply += if (open == null && lastReply.isNotEmpty()) " ${text.trimStart()}" else text
        heardOpen = false
        state = VoiceState.Speaking
    }

    private fun userFinished(transcript: String) {
        // The empty turn of a noise ends the speech and the wait, too.
        speechStartedAt = NEVER
        // A turn can arrive whole, with no pieces before it.
        if (userLine == null && transcript.isNotEmpty()) hear(transcript)
        val waiting = early
        // One that names its words may find them in the next turn: "Hermes, please." can come first.
        early = waiting?.takeIf { !it.anyWords }
        val line = userLine ?: return
        if (hasWords(transcript)) line.text = transcript
        userLine = null
        if (endRequestedAt != null || line.handled || !hasWords(line.text)) return
        if (VoiceSpokenCommands.asksToEndCall(line.text)) {
            requestEnd()
            return
        }
        if (waiting != null && (waiting.anyWords || waiting.words == wordsOf(line.text))) take(waiting.delegation, "")
    }

    private fun modelFinished(transcript: String) {
        if (modelLine == null && transcript.isNotEmpty()) say(transcript)
        modelLine?.let {
            if (transcript.isNotEmpty()) it.text = transcript
            untold.clear()
        }
        modelLine = null
        awaitingSpeechUntil = NEVER
        lastModelTurnEndedAt = now()
        rest()
    }

    private fun rest() {
        state = if (askJob?.isActive == true) VoiceState.Thinking else VoiceState.Listening
    }

    // --- work for Hermes ---

    private fun freshLines() = lines.filter { it.isUser && !it.handled && hasWords(it.text) }

    private fun freshWords() = freshLines().joinToString(" ") { it.text.trim() }

    /** A noise can be written down as punctuation alone. */
    private fun hasWords(text: String) = wordsOf(text).isNotBlank()

    private fun wordsOf(text: String) = text.lowercase().split(NOT_IN_WORDS).filter { it.isNotEmpty() }.joinToString(" ", " ", " ")

    /**
     * Passes a delegation on. The request is what the user said since the last one: the GA events carry no text, and
     * the frameless ones may carry only its last piece. Without new words there is no request, whatever the model
     * wrote. iOS lets it open a call with one of its own (`opening`); here nothing goes out before the user has spoken,
     * because a picture waiting in the chat would go along.
     */
    private fun take(delegation: Delegation, text: String) {
        if (endRequestedAt != null) return
        val words = freshWords()
        if (VoiceSpokenCommands.isEndCallMarker(text) || VoiceSpokenCommands.asksToEndCall(words)) {
            requestEnd()
            return
        }
        if (words.isEmpty() || isSettling) {
            val hasBegun = now() - speechStartedAt <= EARLY_WINDOW_MS
            // One that still looks for its own words, such as the model's opening, makes way for the next.
            val isFree = early.let { it == null || !it.anyWords || now() > it.until }
            val isWaiting = !isSettling && (hasBegun || text.isNotBlank()) && isFree
            if (isWaiting) early = Early(delegation, wordsOf(text), anyWords = hasBegun, now() + EARLY_WINDOW_MS)
            val hasSpoken = lines.any { it.isUser && hasWords(it.text) }
            val answer = when {
                isWaiting && (hasSpoken || speechStartedAt != NEVER) -> GptLiveInstructions.WAITING_FOR_INPUT
                hasSpoken -> GptLiveInstructions.NO_NEW_INPUT
                else -> GptLiveInstructions.NOTHING_SAID_YET
            }
            session?.append(answer, GptLiveProtocol.Channel.Commentary, delegation.id)
            return
        }
        early = null
        if (askJob?.isActive == true) {
            refuse(delegation)
            return
        }
        askJob = scope.launch { ask(delegation) }
        if (state != VoiceState.Speaking) rest()
    }

    /** The GA events hand a request over before its last words have come: waits until no more do. */
    private suspend fun settle() {
        if (session?.dialect != GptLiveProtocol.Dialect.Ga) return
        isSettling = true
        try {
            val until = now() + GptLiveProtocol.TAIL_WINDOW_MS
            do delay(TAIL_QUIET_MS) while (now() - lastUserSpeechAt < TAIL_QUIET_MS && now() < until)
        } finally {
            isSettling = false
        }
    }

    private suspend fun ask(delegation: Delegation) {
        settle()
        if (endRequestedAt != null) return
        if (chat.updates.first().second) {
            refuse(delegation)
            return
        }
        val request = freshWords()
        val recent = recentConversation()
        lines.forEach { if (it.isUser) it.handled = true }
        speechStartedAt = NEVER
        if (session?.dialect == GptLiveProtocol.Dialect.Ga) handledUntil = now() + GptLiveProtocol.TAIL_WINDOW_MS

        val waiting = scope.launch {
            val notice = Notice(GptLiveInstructions.relay(GptLiveInstructions.WAITING_FOR_USER), GptLiveProtocol.Channel.Speakable, delegation)
            chat.waitsForUser.distinctUntilChanged().collect {
                waitsForUser = it
                // Not said any more when the user answered first.
                if (it) notices += notice else notices -= notice
            }
        }
        try {
            // What was said is never a slash command.
            answer(delegation, request.trimStart { it == '/' || it.isWhitespace() } + recent)
        } finally {
            waiting.cancel()
            waitsForUser = false
        }
    }

    private suspend fun answer(delegation: Delegation, message: String) {
        val watcher = VoiceTurnWatcher(chat.updates.first().first.size)
        chat.send(message)
        // The chat turns busy when it sends a message, but not for one it keeps until it is online or couldn't send.
        val started = withTimeoutOrNull(START_WAIT_MS) {
            chat.updates.first { (messages, busy) -> watcher.observe(messages, busy) != null || busy }
        }
        if (started == null) {
            notices += Notice(GptLiveInstructions.relay(GptLiveInstructions.NOT_STARTED), GptLiveProtocol.Channel.Speakable, delegation)
            return
        }
        delegation.session?.append(GptLiveInstructions.WORKING_IN_CHAT, GptLiveProtocol.Channel.Commentary, delegation.id)
        val reply = chat.updates.mapNotNull { (messages, busy) ->
            (watcher.observe(messages, busy) as? VoiceTurnWatcher.Result.Reply)?.text
        }.first()
        val answer = if (reply.isBlank()) {
            GptLiveInstructions.relay("The request ended without a reply. The chat in Conduit shows what happened.")
        } else {
            GptLiveInstructions.reply(reply)
        }
        notices += Notice(answer, GptLiveProtocol.Channel.Speakable, delegation, isResult = true)
    }

    /** One request at a time. Its words are settled, or they would go along with the next, unrelated one. */
    private fun refuse(delegation: Delegation) {
        lines.forEach { if (it.isUser) it.handled = true }
        val reason = if (waitsForUser) GptLiveInstructions.WAITING_FOR_USER
        else tr("Hermes is still working on your earlier requests in this chat. Ask again once they finish.")
        notices += Notice(GptLiveInstructions.relay(reason), GptLiveProtocol.Channel.Speakable, delegation)
    }

    /** The last few lines before the request, for what it refers to; empty when it opened the conversation. */
    private fun recentConversation(): String {
        val fresh = freshLines()
        val earlier = lines.takeWhile { it !== fresh.lastOrNull() }.filter { it !in fresh && hasWords(it.text) }
        val picked = ArrayDeque<String>()
        var size = 0
        for (line in earlier.takeLast(CONTEXT_LINES).asReversed()) {
            val speaker = if (!line.isUser) "Assistant: " else if (line.handled) "User (handled separately): " else "User: "
            val entry = speaker + line.text.trim() + "\n"
            size += entry.length
            if (size > CONTEXT_CHARS) break
            picked.addFirst(entry)
        }
        return if (picked.isEmpty()) "" else GptLiveInstructions.CONTEXT_MARKER + picked.joinToString("")
    }

    override fun notePendingPicture(notice: String) {
        if (isActive && endRequestedAt == null) notices += Notice(notice, GptLiveProtocol.Channel.Commentary)
    }

    private fun tick() {
        level = if (state == VoiceState.Listening && !isMicrophonePaused) session?.inputLevel ?: 0f else 0f
        if (isAttended()) lastAttendedAt = now()
        if (now() - maxOf(lastAttendedAt, lastUserSpeechAt, lastModelSpeechAt) >= UNATTENDED_MS) return finishEnding()
        if (endRequestedAt != null) return finishEndingIfQuiet()
        flushNotices()
        // The model had time to tell the result and said nothing.
        if (state == VoiceState.Thinking && !isConnecting && notices.isEmpty() && now() >= awaitingSpeechUntil) rest()
    }

    private fun flushNotices() {
        while (notices.isNotEmpty() && isQuiet()) {
            val live = session ?: return
            val notice = notices.first()
            val lead = if (notice.isResult && freshLines().isNotEmpty()) RESULT_AFTER_USER_NOTE else ""
            val delegation = notice.answers?.takeIf { it.session === live }?.id
            if (!live.append(lead + notice.text, notice.channel, delegation)) return
            notices.removeFirst()
            if (notice.isResult) untold += notice
            if (notice.channel == GptLiveProtocol.Channel.Speakable) awaitingSpeechUntil = now() + SPEECH_GRACE_MS
        }
    }

    /** Whether Conduit may add a turn of its own: the model is silent, audible, and the user isn't talking. */
    private fun isQuiet(): Boolean {
        val time = now()
        val sinceUser = time - lastUserSpeechAt
        return session?.state == GptLiveSession.State.Ready && !isOutputMuted && modelLine == null &&
            time >= awaitingSpeechUntil &&
            time - lastModelTurnEndedAt >= MODEL_QUIET_MS &&
            sinceUser >= if (userLine == null && speechStartedAt == NEVER) USER_QUIET_MS else USER_TURN_STALE_MS
    }

    // --- controls ---

    override fun listen() {
        isMicrophonePaused = false
        if (state is VoiceState.Failed) {
            close()
            start()
        } else if (endRequestedAt == null) {
            session?.setMicrophoneEnabled(true)
        }
    }

    override fun interrupt() = Unit

    override fun pauseMicrophone() {
        isMicrophonePaused = true
        session?.setMicrophoneEnabled(false)
    }

    override fun muteOutput(muted: Boolean) {
        isOutputMuted = muted
        session?.setSpeakerEnabled(!muted)
    }

    /** Ends the call hands-free: the microphone closes now, the call once the goodbye has played. */
    private fun requestEnd() {
        if (endRequestedAt != null) return
        endRequestedAt = now()
        awaitingSpeechUntil = NEVER
        session?.setMicrophoneEnabled(false)
    }

    private fun finishEndingIfQuiet() {
        val requested = endRequestedAt ?: return
        val quietFor = now() - maxOf(requested, lastModelSpeechAt)
        val isDone = modelLine == null && quietFor >= END_GRACE_MS && now() >= awaitingSpeechUntil
        if (isDone || now() - requested >= END_TIMEOUT_MS) finishEnding()
    }

    private fun finishEnding() {
        close()
        onEnded()
    }

    override fun close() {
        if (!isActive) return
        isActive = false
        hangUp()
        lines.clear()
        delegations.clear()
        handledUntil = NEVER
        notices.clear()
        note = ""
        state = VoiceState.Idle
    }

    private fun fail(message: String) {
        hangUp()
        state = VoiceState.Failed(message)
    }

    private fun hangUp() {
        val live = session
        session = null
        live?.stop()
        listOf(startJob, tickJob, askJob, limitJob).forEach { it?.cancel() }
        limitJob = null
        userLine = null
        modelLine = null
        early = null
        speechStartedAt = NEVER
        untold.clear()
        rejoinAttempt = null
        endRequestedAt = null
        isConnecting = false
        level = 0f
    }

    override fun release() {
        close()
        scope.cancel()
    }

    private companion object {
        /** Before any time [now] gives, with room to subtract it. */
        const val NEVER = Long.MIN_VALUE / 2
        const val TICK_MS = 100L

        /** iOS `maximumReconnectAttempts`, after the first new session. */
        const val MAX_REJOIN_ATTEMPTS = 3

        /** iOS `LiveDelegationAdmission`: how long a delegation waits for its words. */
        const val EARLY_WINDOW_MS = 5_000L

        /** The last words of a request have come when none did for this long. */
        const val TAIL_QUIET_MS = 500L

        /** How long the chat has to begin a request, a picture's upload included. */
        const val START_WAIT_MS = 30_000L

        /** iOS `userQuietInterval`, `userTurnStaleInterval`, `modelQuietInterval` and `outcomeSpeechGrace`. */
        const val USER_QUIET_MS = 2_000L
        const val USER_TURN_STALE_MS = 6_000L
        const val MODEL_QUIET_MS = 1_000L
        const val SPEECH_GRACE_MS = 6_000L

        /** iOS `BackgroundVoiceInactivityWatchdog`: a forgotten call mustn't listen, or be billed, on and on. */
        const val UNATTENDED_MS = 300_000L

        /** iOS `endGrace` and `endTimeout`. */
        const val END_GRACE_MS = 1_500L
        const val END_TIMEOUT_MS = 8_000L

        /** The host keeps room for about this much (`CODEX_HISTORY_MAX_TOKENS` in `gpt_live.py`). */
        const val HISTORY_CHARS = 6_000

        val NOT_IN_WORDS = Regex("""[^\p{L}\p{M}\p{N}]+""")
        const val CONTEXT_LINES = 8
        const val CONTEXT_CHARS = 4_000

        const val RESULT_AFTER_USER_NOTE = "[The user kept talking after asking for this, so this result waited until they finished. If anything they said since hasn't been answered or passed on yet, deal with that first (delegate it if it needs work done). Then say that you have the answer to the earlier request and give what follows, as it asks.]\n\n"
    }
}

/** Says on the call screen and in Settings who pays (iOS `GPTLiveBilling.badge`). */
val GptLiveBilling.badge: String
    get() = when (this) {
        GptLiveBilling.Subscription -> tr("ChatGPT plan")
        GptLiveBilling.Api -> tr("API key · billed per minute")
    }
