package app.conduit.android.voice.live

import android.app.Application
import app.conduit.android.launch.SharedPictureKind
import app.conduit.android.proto.ChatMessage
import app.conduit.android.proto.Role
import app.conduit.android.voice.VoiceChatPort
import app.conduit.android.voice.VoicePrefs
import app.conduit.android.voice.VoiceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class GptLiveConversationControllerTest {
    private class Chat : VoiceChatPort {
        override val updates = MutableStateFlow<Pair<List<ChatMessage>, Boolean>>(emptyList<ChatMessage>() to false)
        val sent = mutableListOf<String>()
        /** False: the message waits for the connection, or couldn't be saved. */
        var takes = true
        override val waitsForUser = MutableStateFlow(false)
        override fun send(text: String) {
            sent += text
            updates.value = updates.value.first + ChatMessage(id = "u${sent.size}", role = Role.User, text = text, pending = !takes) to takes
        }
        override fun stop() = Unit
        fun reply(text: String) {
            updates.value = updates.value.first + ChatMessage(id = "a${sent.size}", role = Role.Assistant, text = text) to false
        }
    }

    private val prefs = VoicePrefs(RuntimeEnvironment.getApplication())
    private val host = FakeGptLiveHost()
    private val chat = Chat()
    private val peers = mutableListOf<FakeGptLivePeer>()
    private val peer get() = peers.last()
    private var ended = 0
    private var attended = true
    private var consent = true
    private var picture: SharedPictureKind? = null
    private var earlier = ""
    private var language: String? = null
    private lateinit var call: GptLiveConversationController

    private fun call(isCallFromHermes: Boolean = false, test: suspend TestScope.() -> Unit) = runTest {
        call = GptLiveConversationController(
            prefs, GptLiveClient(host) { "default" }, chat,
            hasConsent = { consent },
            makePeer = { listener -> FakeGptLivePeer(listener).also { peers += it } },
            personality = { "A pirate." },
            isCallFromHermes = isCallFromHermes,
            pendingPictureKind = { picture },
            earlierConversation = { earlier },
            languageTag = { language },
            isAttended = { attended },
            onEnded = { ended++ },
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob()),
            now = { currentTime },
        )
        try {
            call.start()
            test()
        } finally {
            call.release()
        }
    }

    private fun spoken() = peer.appended("session.commentary.append").joinToString("")
    private fun billed() = host.sessions.last()["billing"]!!.jsonPrimitive.content

    @Test fun nothingIsAskedForBeforeTheUserAllowsIt() {
        consent = false
        call {
            advanceTimeBy(60_000)
            assertFalse(call.isActive)
            assertEquals(VoiceState.Idle, call.state)
            assertEquals(0, host.requests)
            assertEquals(0, peers.size)

            consent = true
            call.start()
            assertEquals(1, host.sessions.size)
            peer.started()
            assertEquals(VoiceState.Listening, call.state)

            // Taken back: the screen closes the call, and it doesn't start again.
            consent = false
            call.close()
            assertTrue(peer.closed)
            call.start()
            assertFalse(call.isActive)
            assertEquals(1, host.sessions.size)
        }
    }

    @Test fun connectsThenListens() = call {
        assertTrue(call.isConnecting)
        peer.started()
        assertFalse(call.isConnecting)
        assertEquals(VoiceState.Listening, call.state)
        assertEquals("ChatGPT plan", call.note)
        peer.user("hello")
        peer.model("Hi")
        peer.model(" there")
        assertEquals("hello", call.lastHeard)
        assertEquals("Hi there", call.lastReply)
        assertEquals(VoiceState.Speaking, call.state)
        advanceTimeBy(5_000)
        assertEquals(VoiceState.Listening, call.state)
    }

    @Test fun aDelegationGoesToTheChatOnceAndItsReplyComesBackOnIt() = call {
        peer.started()
        peer.user("check my")
        peer.user(" mail")
        peer.delegation("d1")
        assertEquals(VoiceState.Thinking, call.state)
        assertFalse(GptLiveInstructions.WORKING_IN_CHAT in peer.appended("session.thinking.append"))
        advanceTimeBy(1_000)
        assertEquals(listOf("check my mail"), chat.sent)
        assertTrue(GptLiveInstructions.WORKING_IN_CHAT in peer.appended("session.thinking.append"))

        // The same words are never sent again.
        peer.delegation("d2")
        assertEquals(1, chat.sent.size)
        assertTrue(GptLiveInstructions.NO_NEW_INPUT in peer.appended("session.thinking.append"))

        advanceTimeBy(5_000)
        assertEquals("", spoken())
        chat.reply("Two new messages.")
        advanceTimeBy(5_000)
        assertTrue(spoken().contains("<latest_reply>\nTwo new messages.\n</latest_reply>"))
        assertFalse(spoken().contains("kept talking"))
        assertEquals("d1", peer.sent.last()["delegation_id"]!!.jsonPrimitive.content)
    }

    @Test fun aReplyWaitsUntilNobodySpeaks() = call {
        peer.started()
        peer.user("check my mail")
        peer.delegation("d1")
        advanceTimeBy(5_000)
        peer.model("One moment")
        chat.reply("Nothing new.")
        advanceTimeBy(500)
        assertEquals("", spoken())
        advanceTimeBy(5_000)
        assertTrue(spoken().contains("Nothing new."))
    }

    @Test fun aRequestWaitsForItsLastWords() = call {
        peer.started()
        peer.user("book a table")
        peer.delegation("d1")
        // The same request again, while its words still come, neither sends nor drops them.
        peer.delegation("d2")
        advanceTimeBy(300)
        peer.user(" for eight")
        advanceTimeBy(400)
        assertEquals(emptyList<String>(), chat.sent)
        advanceTimeBy(1_000)
        assertEquals(listOf("book a table for eight"), chat.sent)
    }

    @Test fun aRequestTheChatDoesNotTakeIsSaidAndBlocksNothing() = call {
        peer.started()
        chat.takes = false
        peer.user("check my mail")
        peer.delegation("d1")
        advanceTimeBy(40_000)
        assertEquals(1, chat.sent.size)
        assertTrue(spoken().contains("hasn't started"))
        assertFalse(GptLiveInstructions.WORKING_IN_CHAT in peer.appended("session.thinking.append"))

        chat.takes = true
        peer.user("what is the time")
        peer.delegation("d2")
        advanceTimeBy(1_000)
        assertEquals(2, chat.sent.size)
    }

    @Test fun aResultTheModelHadNotToldSurvivesALostConnection() = call {
        peer.started()
        peer.user("check my mail")
        peer.delegation("d1")
        advanceTimeBy(5_000)
        chat.reply("Two new messages.")
        advanceTimeBy(1_000)
        assertTrue(spoken().contains("Two new messages."))
        peer.listener.onDisconnected()
        peer.started()
        advanceTimeBy(10_000)
        assertTrue(spoken().contains("Two new messages."))

        // Cut off while it was being told.
        peer.model("You have")
        peer.listener.onDisconnected()
        peer.started()
        advanceTimeBy(10_000)
        assertTrue(spoken().contains("Two new messages."))

        // Told now, so another lost connection doesn't bring it back.
        peer.model("You have two new messages.")
        advanceTimeBy(5_000)
        peer.listener.onDisconnected()
        peer.started()
        advanceTimeBy(10_000)
        assertFalse(spoken().contains("Two new messages."))
    }

    @Test fun everyResultTheModelHadNotToldSurvivesALostConnection() = call {
        peer.started()
        peer.user("check my mail")
        peer.delegation("d1")
        advanceTimeBy(5_000)
        chat.reply("Two new messages.")
        advanceTimeBy(1_000)
        peer.user("and my calendar")
        peer.delegation("d2")
        advanceTimeBy(5_000)
        chat.reply("Lunch at noon.")
        advanceTimeBy(10_000)
        assertTrue(spoken().contains("Lunch at noon."))
        peer.listener.onDisconnected()
        peer.started()
        advanceTimeBy(20_000)
        assertTrue(spoken().contains("Two new messages."))
        assertTrue(spoken().contains("Lunch at noon."))
    }

    @Test fun listensAgainWhenTheModelSaysNothingAboutAResult() = call {
        peer.started()
        peer.user("check my mail")
        peer.delegation("d1")
        advanceTimeBy(5_000)
        chat.reply("Two new messages.")
        advanceTimeBy(1_000)
        assertTrue(spoken().contains("Two new messages."))
        assertEquals(VoiceState.Thinking, call.state)
        advanceTimeBy(6_000)
        assertEquals(VoiceState.Listening, call.state)
    }

    @Test fun aLateReplySaysThatTheUserKeptTalking() = call {
        peer.started()
        peer.user("check my mail")
        peer.delegation("d1")
        advanceTimeBy(5_000)
        peer.user("oh and it's cold today")
        chat.reply("Nothing new.")
        advanceTimeBy(10_000)
        assertTrue(spoken().startsWith("[The user kept talking"))
        assertTrue(spoken().contains("Nothing new."))
    }

    @Test fun aSecondRequestWaitsForTheFirst() = call {
        peer.started()
        peer.user("check my mail")
        peer.delegation("d1")
        advanceTimeBy(5_000)
        peer.user("and my calendar")
        peer.delegation("d2")
        assertEquals(1, chat.sent.size)
        advanceTimeBy(5_000)
        assertTrue(spoken().contains("still working"))

        // The refused words don't ride along with the next request: it may have nothing to do with them.
        chat.reply("Done.")
        advanceTimeBy(20_000)
        peer.user("what is the time")
        peer.delegation("d3")
        advanceTimeBy(1_000)
        assertTrue(chat.sent.last().startsWith("what is the time" + GptLiveInstructions.CONTEXT_MARKER))
        assertTrue(chat.sent.last().contains("User (handled separately): and my calendar"))
    }

    @Test fun saysWhenHermesNeedsTheUser() = call {
        peer.started()
        peer.user("delete the backups")
        peer.delegation("d1")
        advanceTimeBy(5_000)
        chat.waitsForUser.value = true
        advanceTimeBy(5_000)
        assertTrue(spoken().contains("approval or an answer"))

        // Another request is told the same, not that Hermes is working.
        peer.user("and now")
        peer.delegation("d2")
        advanceTimeBy(10_000)
        assertFalse(spoken().contains("still working"))
        assertEquals("d2", peer.sent.last()["delegation_id"]!!.jsonPrimitive.content)

        chat.waitsForUser.value = false
        chat.reply("Deleted.")
        advanceTimeBy(10_000)
        assertTrue(spoken().contains("Deleted."))
    }

    @Test fun anApprovalGivenInTimeIsNotAskedFor() = call {
        peer.started()
        peer.user("delete the backups")
        peer.delegation("d1")
        advanceTimeBy(600)
        chat.waitsForUser.value = true
        advanceTimeBy(500)
        chat.waitsForUser.value = false
        advanceTimeBy(10_000)
        assertEquals("", spoken())
    }

    @Test fun aForgottenCallEndsButNotWhileSomeoneTalks() = call {
        peer.started()
        advanceTimeBy(3_600_000)
        assertEquals(0, ended)
        attended = false
        advanceTimeBy(299_000)
        peer.user("still here")
        advanceTimeBy(299_000)
        assertEquals(0, ended)
        advanceTimeBy(2_000)
        assertEquals(1, ended)
        assertTrue(peer.closed)
    }

    @Test fun theCaptionKeepsAllTurnsOfOneSide() = call {
        peer.started()
        peer.model("Let me check.")
        advanceTimeBy(5_000)
        peer.model("Two messages.")
        assertEquals("Let me check. Two messages.", call.lastReply)
        peer.user("thanks")
        peer.model("Sure.")
        assertEquals("Sure.", call.lastReply)
    }

    // --- Codex's earlier events, whose delegations carry text and which end their own turns ---

    private fun frameless(message: String) = peer.listener.onMessage(message)
    private fun framelessDelegation(id: String, text: String) = frameless(
        """{"type":"delegation.created","item":{"type":"delegation","target":"client","id":"$id","content":[{"type":"input_text","text":"$text"}]}}""",
    )

    @Test fun aFramelessRequestIsTheUsersWholeTurn() {
        host.answerFrameless()
        call {
            peer.started()
            assertEquals(emptyList<Any>(), peer.sent)
            frameless("""{"type":"turn.done","turn":{"role":"user","transcript":"Check my mail and my calendar"}}""")
            framelessDelegation("d1", "my calendar")
            assertEquals(listOf("Check my mail and my calendar"), chat.sent)
            assertEquals("delegation.context.append", peer.sent.last()["type"]!!.jsonPrimitive.content)
            assertEquals("d1", peer.sent.last()["delegation_item_id"]!!.jsonPrimitive.content)
        }
    }

    /** iOS sends such an opening (`LiveDelegationAdmission.take(opening:)`). */
    @Test fun aRequestBeforeTheUserHasSpokenIsNotSent() {
        host.answerFrameless()
        for (waiting in listOf(null, SharedPictureKind.PHOTO, SharedPictureKind.SCREENSHOT)) call {
            picture = waiting
            peer.started()
            framelessDelegation("d1", "describe the photo")
            assertTrue(toldThatNothingWasSaid())
            // Neither when the model tries again, nor after its own words.
            frameless("""{"type":"turn.done","turn":{"role":"assistant","transcript":"I'll look at it."}}""")
            framelessDelegation("d2", "describe the photo")
            advanceTimeBy(20_000)
            framelessDelegation("d3", "")
            assertTrue(toldThatNothingWasSaid())
            assertEquals(emptyList<String>(), chat.sent)
            assertEquals(VoiceState.Listening, call.state)
        }
    }

    @Test fun aGaRequestBeforeTheUserHasSpokenIsNotSent() = call {
        peer.started()
        peer.delegation("d1")
        advanceTimeBy(10_000)
        assertTrue(GptLiveInstructions.NOTHING_SAID_YET in peer.appended("session.thinking.append"))
        assertEquals(emptyList<String>(), chat.sent)
        peer.user("check my mail")
        peer.delegation("d2")
        advanceTimeBy(1_000)
        assertEquals(listOf("check my mail"), requests())
    }

    private fun toldThatNothingWasSaid() = GptLiveInstructions.NOTHING_SAID_YET in peer.sent.last().toString()

    private fun framelessTurn(words: String) = frameless("""{"type":"turn.done","turn":{"role":"user","transcript":"$words"}}""")

    /** What the chat got, without the conversation around it. */
    private fun requests() = chat.sent.map { it.substringBefore(GptLiveInstructions.CONTEXT_MARKER) }

    @Test fun aFramelessRequestAheadOfItsTranscriptIsSentOnce() {
        host.answerFrameless()
        for (hasSpeechEvent in listOf(true, false)) for (gap in listOf(0L, 1_500L, 4_000L)) for (greets in setOf(!hasSpeechEvent, false)) call {
            chat.sent.clear()
            chat.updates.value = emptyList<ChatMessage>() to false
            peer.started()
            if (hasSpeechEvent) frameless("""{"type":"input_audio_buffer.speech_started"}""")
            framelessDelegation("d1", "send Bob the report")
            // The words themselves are on their way.
            assertEquals(0, chat.sent.size)
            advanceTimeBy(gap)
            val greeting = if (greets) "Hermes, please. " else ""
            if (greeting.isNotEmpty()) framelessTurn(greeting)
            framelessTurn("Send Bob the report.")
            assertEquals(listOf(greeting + "Send Bob the report."), requests())
            // The model was told to wait for the user, and may delegate it again.
            framelessDelegation("again", "send Bob the report")
            advanceTimeBy(1_000)
            assertEquals(1, chat.sent.size)
            chat.reply("Sent.")
            advanceTimeBy(20_000)

            framelessTurn("What is the weather?")
            framelessDelegation("d2", "weather")
            assertEquals(2, chat.sent.size)
            assertEquals("What is the weather?", requests().last())
            chat.reply("Sunny.")
            advanceTimeBy(20_000)

            // Asked for again later, it is a new request.
            framelessTurn("Send Bob the report.")
            framelessDelegation("d3", "send Bob the report")
            assertEquals("Send Bob the report.", requests().last())
            assertEquals(3, chat.sent.size)
        }
    }

    private fun speechStarted() = frameless("""{"type":"input_audio_buffer.speech_started"}""")

    /** iOS `testExpiredSpeechBlipDoesNotConsumeExactEcho`: the first sentence took longer than the wait for its words. */
    @Test fun aLongFirstSentenceIsSentOnceItsWordsSayTheSame() {
        host.answerFrameless()
        for (late in listOf(0L, 4_000L)) call {
            chat.sent.clear()
            chat.updates.value = emptyList<ChatMessage>() to false
            peer.started()
            speechStarted()
            advanceTimeBy(8_000)
            framelessDelegation("d1", "Check the route")
            assertTrue(GptLiveInstructions.WAITING_FOR_INPUT in peer.sent.last().toString())
            advanceTimeBy(late)
            framelessTurn("Check the route,")
            assertEquals(listOf("Check the route,"), chat.sent)
        }
    }

    @Test fun aRequestNobodyWasHeardToBeginTakesNoOtherWords() {
        host.answerFrameless()
        call {
            peer.started()
            speechStarted()
            advanceTimeBy(8_000)
            framelessDelegation("d1", "Check the route")
            framelessTurn("Don't check the route.")
            assertEquals(emptyList<String>(), chat.sent)

            // A wait that ran out doesn't stand in the way of the next one.
            framelessDelegation("d2", "Don't check the route.")
            chat.reply("Fine.")
            advanceTimeBy(20_000)
            framelessDelegation("d3", "Check the mail")
            advanceTimeBy(6_000)
            speechStarted()
            framelessDelegation("d4", "mail")
            framelessTurn("Check the mail, please.")
            assertEquals(listOf("Don't check the route.", "Check the mail, please."), requests())
        }
    }

    @Test fun aLaterRequestWithTheOpeningsWordsIsANewOne() {
        host.answerFrameless()
        for (hasSpeechEvent in listOf(true, false)) call {
            chat.sent.clear()
            chat.updates.value = emptyList<ChatMessage>() to false
            peer.started()
            framelessDelegation("d1", "check the weather")
            advanceTimeBy(10_000)
            if (hasSpeechEvent) speechStarted()
            framelessTurn("Check the weather in Paris for tomorrow, please.")
            framelessDelegation("d2", "check the weather in Paris for tomorrow")
            assertEquals(listOf("Check the weather in Paris for tomorrow, please."), requests())
        }
    }

    /** iOS `testGPTLivePhoneAndWatchEarlyEvidenceExpiresWithItsTurn`: a request waits for one speech, not for the next. */
    @Test fun aRequestThatWaitsTakesNoLaterTurn() {
        host.answerFrameless()
        // Somebody else begins, a noise ends the turn, or another delegation takes the words.
        val between = listOf<(TestScope) -> Unit>(
            { speechStarted() },
            { framelessTurn("") },
            {
                frameless("""{"type":"input_transcript.added","item":{"text":"Check the mail"}}""")
                framelessDelegation("d2", "")
                chat.reply("Nothing new.")
                it.advanceTimeBy(500)
                framelessTurn("Check the mail")
            },
        )
        for ((order, event) in between.withIndex()) call {
            chat.sent.clear()
            chat.updates.value = emptyList<ChatMessage>() to false
            peer.started()
            speechStarted()
            framelessDelegation("d1", "")
            event(this)
            advanceTimeBy(1_000)
            framelessTurn("Room talk.")
            assertEquals("$order", if (order == 2) listOf("Check the mail") else emptyList<String>(), requests())
        }
    }

    @Test fun aRequestStillWaitsForItsOwnWordsWhenTheUserBeginsAgain() {
        host.answerFrameless()
        call {
            peer.started()
            speechStarted()
            framelessDelegation("d1", "send Bob the report")
            speechStarted()
            framelessTurn("Send Bob the report.")
            assertEquals(listOf("Send Bob the report."), chat.sent)
        }
    }

    @Test fun aRequestThatComesAgainTakesNoNewWords() {
        host.answerFrameless()
        call {
            peer.started()
            framelessTurn("Check the mail.")
            framelessDelegation("d1", "check the mail")
            chat.reply("Nothing new.")
            advanceTimeBy(20_000)
            framelessTurn("Nice weather today.")
            framelessDelegation("d1", "check the mail")
            assertEquals(listOf("Check the mail."), requests())
        }
    }

    @Test fun tryingAgainForgetsTheSpeechOfTheOldCall() {
        host.answerFrameless()
        call {
            peer.started()
            speechStarted()
            peer.listener.onMicrophoneFailed()
            call.listen()
            peer.started()
            advanceTimeBy(6_000)
            framelessDelegation("d1", "check the mail")
            assertTrue(toldThatNothingWasSaid())
            framelessTurn("Check the mail.")
            assertEquals(listOf("Check the mail."), chat.sent)
        }
    }

    @Test fun aNewCallStartsFromNothing() {
        host.answerFrameless()
        call {
            peer.started()
            framelessTurn("Nice weather today.")
            call.close()
            call.start()
            peer.started()
            framelessDelegation("d1", "check the mail")
            assertTrue(toldThatNothingWasSaid())
            advanceTimeBy(10_000)
            assertEquals(emptyList<String>(), chat.sent)
        }
    }

    /** The wait for a request's last words, which are no request of their own, ends with its call. */
    @Test fun aNewCallTakesItsFirstWordsForItself() = call {
        peer.started()
        peer.user("check my mail")
        peer.delegation("d1")
        advanceTimeBy(1_000)
        chat.reply("Nothing new.")
        call.close()
        call.start()
        peer.started()
        peer.user("what is the time")
        peer.delegation("d1")
        advanceTimeBy(1_000)
        assertEquals(listOf("check my mail", "what is the time"), requests())
    }

    @Test fun wordsSaidBeforeALostConnectionStillCount() {
        host.answerFrameless()
        for (saidBefore in listOf(true, false)) call {
            chat.sent.clear()
            chat.updates.value = emptyList<ChatMessage>() to false
            peer.started()
            if (saidBefore) framelessTurn("Check the mail.") else framelessDelegation("d1", "check the mail")
            peer.listener.onDisconnected()
            peer.started()
            framelessDelegation("d2", "check the mail")
            advanceTimeBy(10_000)
            assertEquals(if (saidBefore) listOf("Check the mail.") else emptyList<String>(), requests())
            assertEquals(!saidBefore, toldThatNothingWasSaid())
        }
    }

    @Test fun aNoiseIsNotTheUserSpeaking() {
        host.answerFrameless()
        // Speech that never got words, an empty turn, and one written down as punctuation; before the request and after.
        for (noise in listOf(null, "", "...")) for (isFirst in listOf(true, false)) call {
            chat.sent.clear()
            chat.updates.value = emptyList<ChatMessage>() to false
            peer.started()
            speechStarted()
            if (isFirst) noise?.let(::framelessTurn)
            framelessDelegation("d1", "check the mail")
            if (!isFirst) noise?.let(::framelessTurn)
            advanceTimeBy(10_000)
            framelessDelegation("d2", "")
            assertTrue("$noise", toldThatNothingWasSaid())
            assertEquals("$noise", emptyList<String>(), chat.sent)

            framelessTurn("Check the mail.")
            framelessDelegation("d3", "check the mail")
            assertEquals("$noise", listOf("Check the mail."), chat.sent)
        }
    }

    @Test fun aCallFromHermesOpensAndWaitsForTheUser() {
        host.answerFrameless()
        call(isCallFromHermes = true) {
            peer.started()
            assertEquals(VoiceState.Listening, call.state)
            frameless("""{"type":"turn.done","turn":{"role":"assistant","transcript":"Hi, it's Hermes."}}""")
            assertEquals("Hi, it's Hermes.", call.lastReply)
            framelessDelegation("d1", "check the deploy")
            advanceTimeBy(10_000)
            assertEquals(emptyList<String>(), chat.sent)
            framelessTurn("Did the deploy finish?")
            framelessDelegation("d2", "did the deploy finish")
            assertEquals(listOf("Did the deploy finish?"), requests())
            assertTrue(chat.sent.single().contains("Assistant: Hi, it's Hermes."))
        }
    }

    @Test fun anOpeningDoesNotStandInTheWayOfTheFirstRequest() {
        host.answerFrameless()
        for (hasSpeechEvent in listOf(true, false)) for (opening in listOf("describe the photo", "")) call {
            chat.sent.clear()
            chat.updates.value = emptyList<ChatMessage>() to false
            peer.started()
            // Somebody coughs while the model opens the call.
            if (opening.isEmpty()) speechStarted()
            framelessDelegation("d1", opening)
            speechStarted()
            framelessTurn("")
            advanceTimeBy(1_000)
            if (hasSpeechEvent) speechStarted()
            framelessDelegation("d2", "check my mail")
            framelessTurn("Check my mail.")
            assertEquals(listOf("Check my mail."), chat.sent)
        }
    }

    @Test fun aRequestInOtherWordsThanTheOpeningsIsSentOnce() {
        host.answerFrameless()
        call {
            peer.started()
            framelessDelegation("d1", "send Bob the report")
            advanceTimeBy(1_000)
            framelessTurn("Could Bob get the report?")
            framelessDelegation("d2", "send Bob the report")
            chat.reply("Sent.")
            advanceTimeBy(20_000)
            framelessDelegation("d3", "send Bob the report")
            assertEquals(1, chat.sent.size)
            framelessTurn("What is the weather?")
            framelessDelegation("d4", "weather")
            assertEquals(listOf("Could Bob get the report?", "What is the weather?"), requests())
        }
    }

    @Test fun nothingSaidRunsASlashCommand() {
        host.answerFrameless()
        call {
            peer.started()
            framelessTurn(" //reset now")
            framelessDelegation("d1", "reset now")
            assertEquals(listOf("reset now"), chat.sent)
        }
    }

    @Test fun theModelsEndMarkerEndsAFramelessCall() {
        host.answerFrameless()
        call {
            peer.started()
            frameless("""{"type":"turn.done","turn":{"role":"user","transcript":"That was all I needed, talk tomorrow, bye"}}""")
            framelessDelegation("d1", "End call:")
            advanceTimeBy(5_000)
            assertEquals(1, ended)
            assertEquals(emptyList<String>(), chat.sent)
        }
    }

    @Test fun aGoodbyeEndsTheCallAfterTheModelsOwn() = call {
        peer.started()
        peer.user("Goodbye.")
        advanceTimeBy(GptLiveProtocol.USER_QUIET_MS + 1)
        assertFalse(peer.microphone)
        peer.model("Bye!")
        advanceTimeBy(1_000)
        assertEquals(0, ended)
        advanceTimeBy(5_000)
        assertEquals(1, ended)
        assertFalse(call.isActive)
        assertTrue(peer.closed)
        assertEquals(emptyList<String>(), chat.sent)
    }

    @Test fun aLostConnectionIsReplacedWithTheConversationSoFar() = call {
        peer.started()
        call.pauseMicrophone()
        peer.user("hello")
        peer.model("Hi")
        peer.listener.onDisconnected()
        assertTrue(call.isConnecting)
        assertEquals(2, peers.size)
        assertTrue(peers.first().closed)
        assertFalse(peer.microphone)
        assertEquals(2, host.sessions.last()["history"]!!.jsonArray.size)
        peer.started()
        assertFalse(call.isConnecting)
        assertTrue(spoken().contains("this is a new session for the same call"))
    }

    @Test fun aNewSessionKnowsWhichPictureWaitsNow() = call {
        fun briefing() = host.sessions.last()["briefing"]!!.jsonPrimitive.content
        assertFalse(briefing().contains("screenshot"))
        peer.started()
        picture = SharedPictureKind.SCREENSHOT
        peer.listener.onDisconnected()
        assertTrue(briefing().contains("shared a screenshot"))

        // A note that waited for silence is in the new briefing already.
        peer.started()
        peer.user("look at this")
        picture = SharedPictureKind.PHOTO
        call.notePendingPicture(GptLiveInstructions.pictureNotice(SharedPictureKind.PHOTO))
        peer.listener.onDisconnected()
        peer.started()
        advanceTimeBy(20_000)
        assertTrue(briefing().contains("took a photo"))
        assertFalse(peer.appended("session.thinking.append").any { "took a photo" in it })
    }

    @Test fun aLongCallRejoinsWithOnlyItsNewestTurns() = call {
        peer.started()
        repeat(10) {
            peer.user("x".repeat(1_000))
            advanceTimeBy(GptLiveProtocol.USER_QUIET_MS + 1)
        }
        peer.listener.onDisconnected()
        assertEquals(6, host.sessions.last()["history"]!!.jsonArray.size)
    }

    @Test fun givesUpAfterAFewNewSessions() = call {
        peer.started()
        host.onSession = { host.obj("""{"ok":false,"detail":"Busy"}""") }
        peer.listener.onDisconnected()
        advanceTimeBy(60_000)
        // The call itself, one new session at once and three more tries.
        assertEquals(5, host.sessions.size)
        assertEquals(VoiceState.Failed("Busy"), call.state)
        assertTrue(peers.all { it.closed })
    }

    @Test fun aCallThatCannotHearSaysSo() = call {
        peer.started()
        peer.listener.onMicrophoneFailed()
        advanceTimeBy(60_000)
        assertEquals(VoiceState.Failed("The microphone is not available right now."), call.state)
        assertEquals(1, peers.size)

        // Trying again starts a new call.
        call.listen()
        peer.started()
        assertEquals(VoiceState.Listening, call.state)
    }

    @Test fun theApiKeyIsUsedOnlyWhereItWasAllowed() {
        call { assertEquals("subscription", billed()) }
        prefs.gptLiveBilling = GptLiveBilling.Api
        call { assertEquals("api", billed()) }
        call(isCallFromHermes = true) { assertEquals("subscription", billed()) }
        prefs.gptLiveApiHermesCalls = true
        call(isCallFromHermes = true) { assertEquals("api", billed()) }
    }

    @Test fun anApiKeyCallEndsAtItsTimeLimit() {
        prefs.gptLiveBilling = GptLiveBilling.Api
        prefs.gptLiveApiMaxMinutes = 5
        call {
            peer.started()
            advanceTimeBy(5 * 60_000L - 1)
            assertEquals("", spoken())
            advanceTimeBy(2)
            assertTrue(spoken().contains("time limit"))
            // The model may take a moment to begin its goodbye, which must not be cut off.
            advanceTimeBy(4_000)
            assertEquals(0, ended)
            peer.model("Goodbye!")
            advanceTimeBy(10_000)
            assertEquals(1, ended)
        }
    }

    @Test fun aCallAtItsTimeLimitOpensNoNewSession() {
        prefs.gptLiveBilling = GptLiveBilling.Api
        prefs.gptLiveApiMaxMinutes = 5
        call {
            peer.started()
            advanceTimeBy(5 * 60_000L - 500)
            // The limit comes in the second before the next try.
            host.onSession = { host.obj("""{"ok":false,"detail":"Busy"}""") }
            peer.listener.onDisconnected()
            assertEquals(2, host.sessions.size)
            advanceTimeBy(20_000)
            assertEquals(2, host.sessions.size)
            assertEquals(1, ended)
        }
    }

    @Test fun thePersonaIsSentOnlyWhenAllowed() {
        fun briefing() = host.sessions.last()["briefing"]!!.jsonPrimitive.content
        call { assertFalse(briefing().contains("A pirate.")) }
        prefs.gptLivePersonality = true
        call { assertTrue(briefing().contains("A pirate.")) }
    }

    @Test fun aBriefingTheHostDidNotTakeIsAppended() = call {
        peer.started()
        assertTrue(peer.appended("session.instructions.append").joinToString("").contains("Conduit voice app rules"))
    }

    @Test fun aResumedCallIsToldOfTheSavedOneBeforeTheLanguage() {
        earlier = "\n<previous_conversation>\nUser: Soup?\n</previous_conversation>"
        language = "en-GB"
        call {
            val briefing = host.sessions.single()["briefing"]!!.jsonPrimitive.content
            val rule = briefing.lastIndexOf("\nLanguage: ")
            assertTrue(briefing, rule > 0 && briefing.indexOf("User: Soup?") in 1 until rule)
            peer.started()
            assertTrue("User: Soup?" in peer.appended("session.instructions.append").joinToString(""))
            // A new session after a lost connection starts from nothing.
            peer.listener.onDisconnected()
            advanceTimeBy(1_000)
            assertEquals(2, host.sessions.size)
            assertTrue("User: Soup?" in host.sessions.last()["briefing"]!!.jsonPrimitive.content)
        }
    }

    @Test fun theCallKeepsWhatWasSaidAfterItEnds() = call {
        peer.started()
        peer.user("turn on")
        peer.model("Sure")
        assertEquals("both may still change", 0, call.transcript.settled.size)
        peer.user(" the light")
        advanceTimeBy(5_000)
        peer.user("...")
        advanceTimeBy(5_000)
        call.close()
        assertEquals(
            listOf(true to "turn on the light", false to "Sure"),
            call.transcript.entries.map { it.isUser to it.text },
        )
        assertEquals(2, call.transcript.settled.size)
    }

    @Test fun aPictureIsMentionedQuietly() = call {
        peer.started()
        call.notePendingPicture(GptLiveInstructions.pictureNotice(SharedPictureKind.SCREENSHOT))
        advanceTimeBy(1_000)
        assertTrue(peer.appended("session.thinking.append").joinToString("").contains("shared a screenshot"))
        assertEquals("", spoken())
    }

    @Test fun closingStopsEverything() = call {
        peer.started()
        call.close()
        assertTrue(peer.closed)
        assertEquals(VoiceState.Idle, call.state)
        assertEquals(0, ended)
        advanceTimeBy(60_000)
        assertEquals(1, peers.size)
    }

    @Test fun picksAHeadsetBeforeTheLoudspeaker() {
        val speaker = android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        val earpiece = android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
        val bluetooth = android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        assertEquals(speaker, GptLiveAudioRoute.preferred(listOf(earpiece, speaker)))
        assertEquals(bluetooth, GptLiveAudioRoute.preferred(listOf(earpiece, speaker, bluetooth)))
        assertNull(GptLiveAudioRoute.preferred(listOf(earpiece)))
    }
}
