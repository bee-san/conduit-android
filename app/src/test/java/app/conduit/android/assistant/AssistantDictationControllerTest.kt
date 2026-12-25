package app.conduit.android.assistant

import app.conduit.android.proto.ChatMessage
import app.conduit.android.proto.Role
import app.conduit.android.voice.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class AssistantDictationControllerTest {
    private class FakeListener : AssistantDictationListener {
        override var onLevel: ((Float) -> Unit)? = null
        override var onPartial: ((String) -> Unit)? = null
        override var onTranscribing: (() -> Unit)? = null
        override var onReady: (() -> Unit)? = null
        var mediaMuted = false; var listenCount = 0; var cancelCount = 0; var restoreCount = 0; var destroyCount = 0
        var callback: ((VoiceListener.Result) -> Unit)? = null

        override fun listen(engine: DictationEngine, words: List<String>, onResult: (VoiceListener.Result) -> Unit) {
            listenCount++; mediaMuted = true; callback = onResult
        }
        override fun restoreAudioNow() { restoreCount++; mediaMuted = false }
        override fun cancel() { cancelCount++; callback = null }
        override fun destroy() { destroyCount++; callback = null }
        fun emit(result: VoiceListener.Result) { val cb = callback; callback = null; cb?.invoke(result) }
    }

    private class FakeChatPort : VoiceChatPort {
        val state = MutableStateFlow(emptyList<ChatMessage>() to false)
        override val updates = state
        val sent = mutableListOf<String>(); var onSend: () -> Unit = {}
        override fun send(text: String) { sent += text; onSend() }
        override fun stop() = Unit
    }

    private fun buildController(
        chat: FakeChatPort = FakeChatPort(),
        listener: FakeListener = FakeListener(),
        speaker: FakeSpeaker = FakeSpeaker(),
        speaksWithHermes: Boolean = true,
        speechRate: Float = 1.25f,
        onConfirmationWords: (Any?, String) -> AssistantConfirmationOutcome = { _, _ -> AssistantConfirmationOutcome.NotMatched },
        onBusyChatWords: (String) -> Unit = {},
        speech: AssistantSpeech = AssistantSpeech(speaker),
        onBeforeSpeak: () -> Unit = {},
    ) = AssistantDictationController(
        chat, listener, speech, { DictationEngine.Android }, { speaksWithHermes }, { speechRate },
        onBeforeSpeak = onBeforeSpeak,
        onConfirmationWords = onConfirmationWords,
        onBusyChatWords = onBusyChatWords,
        dispatcher = Dispatchers.Unconfined,
    )

    private fun driveToSpeaking(chat: FakeChatPort, listener: FakeListener, controller: AssistantDictationController, prompt: String = "Tell me a story", reply: String = "Once upon a time...") {
        controller.start()
        listener.emit(VoiceListener.Result.Words(prompt))
        val userMsg = ChatMessage(id = "u1", role = Role.User, text = prompt)
        chat.state.value = listOf(userMsg) to true
        chat.state.value = listOf(userMsg, ChatMessage(id = "a1", role = Role.Assistant, text = reply)) to false
        assertEquals(AssistantDictationPhase.Speaking, controller.phase)
        assertTrue(controller.isAutoMuted)
    }

    @Test fun `full dictation loop streams partials sends turn auto-mutes while speaking and auto-unmutes after`() {
        val chat = FakeChatPort(); val listener = FakeListener(); val speaker = FakeSpeaker(); var beforeSpeak = 0
        val controller = buildController(chat, listener, speaker, speaksWithHermes = true, speechRate = 1.5f) { beforeSpeak++ }

        controller.start()
        assertEquals(AssistantDictationPhase.Listening, controller.phase)
        assertFalse(controller.isListeningReady); assertFalse(controller.isMicMuted); assertFalse(controller.isAutoMuted)
        assertEquals(1, listener.listenCount)

        listener.onReady?.invoke(); assertTrue(controller.isListeningReady)
        listener.onLevel?.invoke(0.7f); assertEquals(0.7f, controller.level, 0.001f)
        listener.onPartial?.invoke("What is on"); assertEquals("What is on", controller.liveTranscript)

        listener.emit(VoiceListener.Result.Words("What is on my calendar?"))
        assertEquals(AssistantDictationPhase.Thinking, controller.phase); assertTrue(controller.isMicMuted)
        assertEquals("", controller.liveTranscript); assertEquals("What is on my calendar?", controller.pendingUserText)
        assertEquals(listOf("What is on my calendar?"), chat.sent)

        val userMsg = ChatMessage(id = "u1", role = Role.User, text = "What is on my calendar?")
        chat.state.value = listOf(userMsg) to true
        assertEquals("", controller.pendingUserText)

        chat.state.value = listOf(userMsg, ChatMessage(id = "a1", role = Role.Assistant, text = "You have a design review at 2 PM.")) to false
        assertEquals(AssistantDictationPhase.Speaking, controller.phase); assertTrue(controller.isAutoMuted); assertTrue(controller.isMicMuted)
        assertEquals(1, listener.restoreCount); assertEquals(1, beforeSpeak)
        assertEquals(listOf(FakeSpeaker.Call("You have a design review at 2 PM.", true, 1.5f)), speaker.calls)

        speaker.finish(ReplySpeaker.Outcome.Finished)
        assertEquals(AssistantDictationPhase.Listening, controller.phase); assertFalse(controller.isAutoMuted); assertFalse(controller.isMicMuted)
        assertEquals(2, listener.listenCount)
        controller.release()
    }

    @Test fun `manual mute pauses mic and unmute resumes listening`() {
        val listener = FakeListener(); val controller = buildController(listener = listener)
        controller.start(); listener.onPartial?.invoke("Halfway through"); controller.toggleMic()
        assertTrue(controller.isManuallyMuted); assertTrue(controller.isMicMuted); assertEquals(AssistantDictationPhase.Idle, controller.phase)
        assertEquals("", controller.liveTranscript); assertEquals(1, listener.cancelCount)

        controller.toggleMic()
        assertFalse(controller.isManuallyMuted); assertFalse(controller.isMicMuted); assertEquals(AssistantDictationPhase.Listening, controller.phase)
        assertEquals(2, listener.listenCount)
        controller.release()
    }

    /** A voice loop that has just started reading its first reply aloud. */
    private inner class Speaking(
        onConfirmationWords: (Any?, String) -> AssistantConfirmationOutcome = { _, _ -> AssistantConfirmationOutcome.NotMatched },
    ) {
        val chat = FakeChatPort(); val listener = FakeListener(); val speaker = FakeSpeaker(); val speech = AssistantSpeech(speaker)
        val controller = buildController(chat, listener, speaker, onConfirmationWords = onConfirmationWords, speech = speech)
        init { driveToSpeaking(chat, listener, controller) }

        fun assertPaused() {
            assertEquals(AssistantDictationPhase.Speaking, controller.phase); assertEquals(AssistantSpeech.State.Paused, speech.state)
            assertEquals(0, speaker.stopCount)
        }
        fun assertListeningWithReplyHeld() {
            assertEquals(AssistantDictationPhase.Listening, controller.phase); assertEquals(AssistantSpeech.State.Paused, speech.state)
        }
    }

    @Test fun `orb pauses and resumes without opening the mic then listens once the reply finishes`() = with(Speaking()) {
        controller.toggleSpeech(); assertPaused(); assertEquals(1, speaker.pauseCount)
        controller.toggleSpeech(); assertEquals(AssistantSpeech.State.Playing, speech.state); assertEquals(1, speaker.resumeCount)
        assertEquals(1, listener.listenCount)
        speaker.finish()
        assertEquals(AssistantDictationPhase.Listening, controller.phase); assertEquals(2, listener.listenCount)
        controller.release()
    }

    @Test fun `Talk pauses the reply to listen and a second tap goes back to paused`() = with(Speaking()) {
        controller.toggleMic(); assertListeningWithReplyHeld(); assertEquals(2, listener.listenCount)
        controller.toggleMic(); assertPaused(); assertFalse(controller.isManuallyMuted)
        controller.toggleMic(); assertListeningWithReplyHeld()
        controller.release()
    }

    @Test fun `silence noise and mic errors go back to paused`() = with(Speaking()) {
        listOf(VoiceListener.Result.Silence, VoiceListener.Result.Words("  "), VoiceListener.Result.Failed("Microphone busy")).forEach {
            controller.toggleMic(); val listens = listener.listenCount
            listener.emit(it)
            assertPaused(); assertEquals(listens, listener.listenCount)
        }
        controller.release()
    }

    @Test fun `orb resumes while listening after unmuting media`() = with(Speaking()) {
        controller.toggleMic(); listener.onPartial?.invoke("And what"); val late = listener.callback
        speaker.onResume = { assertTrue(listener.cancelCount > 0); assertFalse(listener.mediaMuted) }
        controller.toggleSpeech()
        assertEquals(AssistantDictationPhase.Speaking, controller.phase); assertEquals(AssistantSpeech.State.Playing, speech.state)
        assertEquals("", controller.liveTranscript)
        late?.invoke(VoiceListener.Result.Words("And what about shoes?")); assertEquals(1, chat.sent.size)
        controller.release()
    }

    @Test fun `new words end the reply only once they are sent`() = with(Speaking()) {
        chat.onSend = { assertTrue(speech.isHeld); speech.stop() }
        controller.toggleMic(); listener.emit(VoiceListener.Result.Words("And what about shoes?"))
        assertEquals(AssistantDictationPhase.Thinking, controller.phase); assertFalse(speech.isHeld); assertEquals(1, speaker.stopCount)
        controller.release()
    }

    @Test fun `a send that fails at once keeps the reply paused and the next words still go`() = with(Speaking()) {
        chat.onSend = { controller.onSendFailed() }
        controller.toggleMic(); listener.emit(VoiceListener.Result.Words("With a screenshot")); assertPaused()
        controller.toggleMic(); listener.emit(VoiceListener.Result.Words("Again"))
        assertEquals(listOf("Tell me a story", "With a screenshot", "Again"), chat.sent)
        controller.release()
    }

    @Test fun `a late send failure leaves a newer capture alone and a late send success returns to Thinking`() {
        with(Speaking { _, _ -> AssistantConfirmationOutcome.Handled }) {
            controller.toggleMic(); listener.emit(VoiceListener.Result.Words("With a screenshot"))
            controller.setConfirmationKey("a:req-1"); assertListeningWithReplyHeld()
            controller.onSendFailed(); listener.emit(VoiceListener.Result.Words("Yes")); assertPaused()
            controller.release()
        }
        with(Speaking { _, _ -> AssistantConfirmationOutcome.Handled }) {
            controller.toggleMic(); listener.emit(VoiceListener.Result.Words("With a screenshot"))
            controller.setConfirmationKey("a:req-1"); listener.emit(VoiceListener.Result.Words("Yes")); assertPaused()
            speech.stop(); assertEquals(AssistantDictationPhase.Thinking, controller.phase)
            controller.release()
        }
    }

    @Test fun `answering a card keeps the reply paused`() = with(Speaking { _, _ -> AssistantConfirmationOutcome.Handled }) {
        controller.setConfirmationKey("a:req-1"); assertEquals(1, listener.listenCount)
        controller.toggleMic(); listener.emit(VoiceListener.Result.Words("Yes"))
        assertPaused(); assertEquals(1, chat.sent.size)
        controller.release()
    }

    @Test fun `a reply that fails while the mic is on leaves it listening`() = with(Speaking()) {
        controller.toggleMic(); speaker.finish(ReplySpeaker.Outcome.Failed("Connection lost"))
        assertEquals(AssistantDictationPhase.Listening, controller.phase); assertFalse(speech.isHeld)
        controller.release()
    }

    @Test fun `opening the keyboard keeps the reply and coming back to voice keeps the mic off`() = with(Speaking()) {
        controller.release()
        assertEquals(AssistantSpeech.State.Playing, speech.state); assertEquals(0, speaker.stopCount); assertFalse(listener.mediaMuted)

        val voice = FakeListener(); val back = buildController(listener = voice, speech = speech)
        back.start(); assertEquals(AssistantDictationPhase.Speaking, back.phase); assertEquals(0, voice.listenCount)
        back.toggleMic(); assertEquals(1, voice.listenCount); back.release()
        assertEquals(AssistantSpeech.State.Paused, speech.state); assertFalse(voice.mediaMuted)

        val again = buildController(listener = voice, speech = speech)
        again.start(); assertEquals(AssistantDictationPhase.Speaking, again.phase); assertEquals(1, voice.listenCount)
        again.toggleSpeech(); speaker.finish()
        assertEquals(AssistantDictationPhase.Listening, again.phase); assertEquals(2, voice.listenCount)
        again.release()
    }

    @Test fun `pre-muting while Hermes is thinking prevents auto-unmute after reply finishes`() {
        val chat = FakeChatPort(); val listener = FakeListener(); val speaker = FakeSpeaker()
        val controller = buildController(chat, listener, speaker)
        controller.start(); listener.emit(VoiceListener.Result.Words("Check status"))
        assertEquals(AssistantDictationPhase.Thinking, controller.phase)
        controller.toggleMic(); assertTrue(controller.isManuallyMuted)

        val userMsg = ChatMessage(id = "u1", role = Role.User, text = "Check status")
        chat.state.value = listOf(userMsg) to true
        chat.state.value = listOf(userMsg, ChatMessage(id = "a1", role = Role.Assistant, text = "All systems green.")) to false
        assertEquals(AssistantDictationPhase.Speaking, controller.phase)

        speaker.finish(ReplySpeaker.Outcome.Finished)
        assertEquals(AssistantDictationPhase.Idle, controller.phase); assertTrue(controller.isManuallyMuted); assertEquals(1, listener.listenCount)
        controller.release()
    }

    @Test fun `silences settle into Idle after retries and errors recover cleanly on mic tap`() {
        val listener = FakeListener(); val controller = buildController(listener = listener)
        controller.start()
        repeat(AssistantDictationController.MAXIMUM_SILENCES) { listener.emit(VoiceListener.Result.Silence) }
        assertEquals(AssistantDictationPhase.Idle, controller.phase)
        assertEquals(AssistantDictationController.MAXIMUM_SILENCES, listener.listenCount)

        controller.toggleMic(); assertEquals(AssistantDictationPhase.Listening, controller.phase)
        listener.emit(VoiceListener.Result.Failed("Microphone busy"))
        assertEquals(AssistantDictationPhase.Failed("Microphone busy"), controller.phase)
        controller.toggleMic(); assertEquals(AssistantDictationPhase.Listening, controller.phase)
        controller.release()
    }

    @Test fun `onSendFailed cancels watcher and returns to Idle without duplicate sends`() {
        val chat = FakeChatPort(); val listener = FakeListener(); val speaker = FakeSpeaker()
        val controller = buildController(chat, listener, speaker)
        controller.start(); listener.emit(VoiceListener.Result.Words("Send with shot"))
        assertEquals(AssistantDictationPhase.Thinking, controller.phase); assertEquals(1, chat.sent.size)

        controller.onSendFailed()
        assertEquals(AssistantDictationPhase.Idle, controller.phase); assertEquals("", controller.pendingUserText)
        chat.state.value = listOf(ChatMessage(id = "a1", role = Role.Assistant, text = "Stale")) to false
        assertTrue(speaker.calls.isEmpty())
        controller.release()
    }

    @Test fun `close stops listening and ignores late callbacks`() {
        val chat = FakeChatPort(); val listener = FakeListener()
        val controller = buildController(chat, listener)
        controller.start()
        val pendingCallback = listener.callback
        controller.close()
        assertFalse(controller.isActive); assertEquals(AssistantDictationPhase.Idle, controller.phase)
        assertTrue(listener.cancelCount >= 1)

        pendingCallback?.invoke(VoiceListener.Result.Words("Late words"))
        assertTrue(chat.sent.isEmpty()); assertEquals(AssistantDictationPhase.Idle, controller.phase)
        controller.release()
        assertEquals(1, listener.destroyCount)
    }

    @Test fun `blocking confirmation during Thinking wakes mic confirms without sending chat and speaks final reply`() {
        val chat = FakeChatPort(); val listener = FakeListener(); val speaker = FakeSpeaker()
        val confirmed = mutableListOf<Pair<Any?, String>>()
        val busyRouted = mutableListOf<String>()
        val controller = buildController(
            chat, listener, speaker,
            onConfirmationWords = { key, words ->
                if (words.equals("Yes.", ignoreCase = true)) { confirmed += key to words; AssistantConfirmationOutcome.Handled }
                else AssistantConfirmationOutcome.NotMatched
            },
            onBusyChatWords = { busyRouted += it },
        )

        controller.start()
        listener.emit(VoiceListener.Result.Words("Set a 5 minute timer"))
        assertEquals(AssistantDictationPhase.Thinking, controller.phase)
        val userMsg = ChatMessage(id = "u1", role = Role.User, text = "Set a 5 minute timer")
        chat.state.value = listOf(userMsg) to true

        controller.setConfirmationKey("p:timer-1")
        assertEquals(AssistantDictationPhase.Listening, controller.phase)
        assertEquals(2, listener.listenCount)

        // Repeated unrelated speech while Hermes is blocked routes to chat without burning silence retries.
        val unrelated = listOf("Make it 10 minutes instead", "Call it tea", "Actually 12 minutes", "And remind me to check")
        unrelated.forEach { utterance ->
            listener.emit(VoiceListener.Result.Words(utterance))
            assertEquals(AssistantDictationPhase.Listening, controller.phase)
        }
        assertEquals(unrelated, busyRouted)
        assertEquals(1, chat.sent.size)
        assertEquals(2 + unrelated.size, listener.listenCount)

        // Spoken confirmation resolves card, does not send to chat, and returns to Thinking for Hermes's reply.
        listener.emit(VoiceListener.Result.Words("Yes."))
        assertEquals(listOf("p:timer-1" to "Yes."), confirmed)
        assertEquals(1, chat.sent.size)
        assertEquals(AssistantDictationPhase.Thinking, controller.phase)

        // A chained second confirmation card wakes the mic again without passing through null.
        controller.setConfirmationKey("p:timer-2")
        assertEquals(AssistantDictationPhase.Listening, controller.phase)
        listener.emit(VoiceListener.Result.Words("Yes."))
        assertEquals(listOf("p:timer-1" to "Yes.", "p:timer-2" to "Yes."), confirmed)
        assertEquals(AssistantDictationPhase.Thinking, controller.phase)

        controller.setConfirmationKey(null)
        chat.state.value = listOf(userMsg, ChatMessage(id = "a1", role = Role.Assistant, text = "Timer started for 5 minutes.")) to false
        assertEquals(AssistantDictationPhase.Speaking, controller.phase)
        assertEquals(listOf(FakeSpeaker.Call("Timer started for 5 minutes.", true, 1.25f)), speaker.calls)
        controller.release()
    }

    @Test fun `clearing confirmation by tap during turn cancels mic and resumes Thinking`() {
        val chat = FakeChatPort(); val listener = FakeListener(); val speaker = FakeSpeaker()
        val controller = buildController(chat, listener, speaker)
        controller.start()
        listener.emit(VoiceListener.Result.Words("Run tests"))
        assertEquals(AssistantDictationPhase.Thinking, controller.phase)

        controller.setConfirmationKey("a:req-1")
        assertEquals(AssistantDictationPhase.Listening, controller.phase)

        controller.setConfirmationKey(null)
        assertEquals(AssistantDictationPhase.Thinking, controller.phase)
        assertTrue(listener.cancelCount >= 1)
        controller.release()
    }

    @Test fun `Hermes reply arriving while listening for confirmation cancels mic before speaking then listens again`() {
        val chat = FakeChatPort(); val listener = FakeListener(); val speaker = FakeSpeaker()
        val confirmed = mutableListOf<String>()
        val controller = buildController(chat, listener, speaker, onConfirmationWords = { _, words ->
            if (words.equals("Start", ignoreCase = true)) { confirmed += words; AssistantConfirmationOutcome.Handled }
            else AssistantConfirmationOutcome.NotMatched
        })
        controller.start()
        listener.emit(VoiceListener.Result.Words("Set a 5 minute timer"))
        val userMsg = ChatMessage(id = "u1", role = Role.User, text = "Set a 5 minute timer")
        chat.state.value = listOf(userMsg) to true

        controller.setConfirmationKey("p:timer-1")
        assertEquals(AssistantDictationPhase.Listening, controller.phase)
        val cancelsBefore = listener.cancelCount

        chat.state.value = listOf(userMsg, ChatMessage(id = "a1", role = Role.Assistant, text = "Confirm the 5-minute timer.")) to false
        assertEquals(AssistantDictationPhase.Speaking, controller.phase)
        assertEquals(cancelsBefore + 1, listener.cancelCount)

        speaker.finish(ReplySpeaker.Outcome.Finished)
        assertEquals(AssistantDictationPhase.Listening, controller.phase)

        listener.emit(VoiceListener.Result.Words("Start"))
        assertEquals(listOf("Start"), confirmed)
        assertEquals(1, chat.sent.size)
        assertEquals(AssistantDictationPhase.Listening, controller.phase)

        // Unrelated follow-up after turn completion still submits to Hermes.
        listener.emit(VoiceListener.Result.Words("Make it 10 minutes instead"))
        assertEquals(listOf("Set a 5 minute timer", "Make it 10 minutes instead"), chat.sent)
        controller.release()
    }

    @Test fun `manual mute during Thinking is respected until unmuted when confirmation arrives`() {
        val chat = FakeChatPort(); val listener = FakeListener(); val speaker = FakeSpeaker()
        val controller = buildController(chat, listener, speaker)
        controller.start()
        listener.emit(VoiceListener.Result.Words("Set a timer"))
        controller.toggleMic()
        assertTrue(controller.isManuallyMuted)

        controller.setConfirmationKey("p:timer-1")
        assertEquals(AssistantDictationPhase.Thinking, controller.phase)
        assertEquals(1, listener.listenCount)

        controller.toggleMic()
        assertFalse(controller.isManuallyMuted)
        assertEquals(AssistantDictationPhase.Listening, controller.phase)
        assertEquals(2, listener.listenCount)
        controller.release()
    }

    @Test fun `blank reply preserves in-flight confirmation transcription`() {
        val chat = FakeChatPort(); val listener = FakeListener(); val speaker = FakeSpeaker()
        val confirmed = mutableListOf<Pair<Any?, String>>()
        val controller = buildController(chat, listener, speaker, onConfirmationWords = { key, words ->
            confirmed += key to words
            AssistantConfirmationOutcome.Handled
        })

        controller.start()
        listener.emit(VoiceListener.Result.Words("Set a timer"))
        val userMsg = ChatMessage(id = "u1", role = Role.User, text = "Set a timer")
        chat.state.value = listOf(userMsg) to true

        controller.setConfirmationKey("p:timer-1")
        assertEquals(AssistantDictationPhase.Listening, controller.phase)
        listener.onTranscribing?.invoke()
        assertEquals(AssistantDictationPhase.Transcribing, controller.phase)
        val listensBefore = listener.listenCount
        val cancelsBefore = listener.cancelCount

        // Blank turn completion must not restart the listener and drop the pending transcription.
        chat.state.value = listOf(userMsg) to false
        assertEquals(AssistantDictationPhase.Transcribing, controller.phase)
        assertEquals(listensBefore, listener.listenCount)
        assertEquals(cancelsBefore, listener.cancelCount)

        listener.emit(VoiceListener.Result.Words("Yes."))
        assertEquals(listOf("p:timer-1" to "Yes."), confirmed)
        assertEquals(AssistantDictationPhase.Listening, controller.phase)
        controller.release()
    }

    @Test fun `card transition during capture restarts listening and discards stale utterances`() {
        val chat = FakeChatPort(); val listener = FakeListener(); val speaker = FakeSpeaker()
        val confirmed = mutableListOf<Pair<Any?, String>>()
        val busyRouted = mutableListOf<String>()
        val controller = buildController(
            chat, listener, speaker,
            onConfirmationWords = { key, words -> confirmed += key to words; AssistantConfirmationOutcome.Handled },
            onBusyChatWords = { busyRouted += it },
        )

        controller.start()
        listener.emit(VoiceListener.Result.Words("Run two actions"))
        val userMsg = ChatMessage(id = "u1", role = Role.User, text = "Run two actions")
        chat.state.value = listOf(userMsg) to true

        controller.setConfirmationKey("p:timer-1")
        val staleCallback = listener.callback
        val cancelsBefore = listener.cancelCount
        val listensBefore = listener.listenCount

        // Replacing card 1 with card 2 mid-capture must cancel and open a fresh listen session.
        controller.setConfirmationKey("p:timer-2")
        assertEquals(cancelsBefore + 1, listener.cancelCount)
        assertEquals(listensBefore + 1, listener.listenCount)
        assertEquals(AssistantDictationPhase.Listening, controller.phase)

        // Even if the stale callback fires anyway, it must not confirm card 2 or leak into chat.
        staleCallback?.invoke(VoiceListener.Result.Words("Yes."))
        assertTrue(confirmed.isEmpty())
        assertTrue(busyRouted.isEmpty())

        listener.emit(VoiceListener.Result.Words("Yes."))
        assertEquals(listOf("p:timer-2" to "Yes."), confirmed)
        assertEquals(AssistantDictationPhase.Thinking, controller.phase)
        controller.release()
    }

    @Test fun `stale confirmation answer does not leak into chat and re-listens`() {
        val chat = FakeChatPort(); val listener = FakeListener(); val speaker = FakeSpeaker()
        val busyRouted = mutableListOf<String>()
        val controller = buildController(
            chat, listener, speaker,
            onConfirmationWords = { _, _ -> AssistantConfirmationOutcome.Stale },
            onBusyChatWords = { busyRouted += it },
        )

        controller.start()
        listener.emit(VoiceListener.Result.Words("Run command"))
        val userMsg = ChatMessage(id = "u1", role = Role.User, text = "Run command")
        chat.state.value = listOf(userMsg) to true

        controller.setConfirmationKey("a:req-1")
        val listensBefore = listener.listenCount
        listener.emit(VoiceListener.Result.Words("Yes."))
        assertTrue(busyRouted.isEmpty())
        assertEquals(1, chat.sent.size)
        assertEquals(AssistantDictationPhase.Listening, controller.phase)
        assertEquals(listensBefore + 1, listener.listenCount)
        controller.release()
    }

    @Test fun `card arriving during pre-card transcription preserves user prompt`() {
        val chat = FakeChatPort(); val listener = FakeListener(); val speaker = FakeSpeaker()
        val confirmed = mutableListOf<String>()
        val controller = buildController(
            chat, listener, speaker,
            onConfirmationWords = { _, words -> confirmed += words; AssistantConfirmationOutcome.Handled },
        )

        controller.start()
        listener.onTranscribing?.invoke()
        assertEquals(AssistantDictationPhase.Transcribing, controller.phase)
        val cancelsBefore = listener.cancelCount

        controller.setConfirmationKey("p:timer-1")
        assertEquals(cancelsBefore, listener.cancelCount)
        assertEquals(AssistantDictationPhase.Transcribing, controller.phase)

        listener.emit(VoiceListener.Result.Words("Yes."))
        assertTrue(confirmed.isEmpty())
        assertEquals(listOf("Yes."), chat.sent)
        controller.release()
    }

    @Test fun `clearing confirmation after silence timeout restores Thinking during active turn`() {
        val chat = FakeChatPort(); val listener = FakeListener(); val speaker = FakeSpeaker()
        val controller = buildController(chat, listener, speaker)

        controller.start()
        listener.emit(VoiceListener.Result.Words("Run tests"))
        controller.setConfirmationKey("a:req-1")
        repeat(AssistantDictationController.MAXIMUM_SILENCES) { listener.emit(VoiceListener.Result.Silence) }
        assertEquals(AssistantDictationPhase.Idle, controller.phase)

        controller.setConfirmationKey(null)
        assertEquals(AssistantDictationPhase.Thinking, controller.phase)
        controller.release()
    }
}
