package app.conduit.android.voice.live

import app.conduit.android.voice.live.GptLiveProtocol.Channel
import app.conduit.android.voice.live.GptLiveProtocol.Dialect
import app.conduit.android.voice.live.GptLiveProtocol.ServerEvent
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GptLiveProtocolTest {
    private fun json(text: String) = Json.parseToJsonElement(text)

    @Test fun decodesTheGaEvents() {
        assertEquals(ServerEvent.SessionStarted("s1"), GptLiveProtocol.decode("""{"type":"session.started","session":{"id":"s1"}}"""))
        assertEquals(ServerEvent.InputTranscript(" what"), GptLiveProtocol.decode("""{"type":"session.input_transcript.delta","delta":" what"}"""))
        assertEquals(ServerEvent.OutputTranscript("Sure"), GptLiveProtocol.decode("""{"type":"session.output_transcript.delta","delta":"Sure"}"""))
        assertEquals(ServerEvent.Delegation("d1", ""), GptLiveProtocol.decode("""{"type":"session.delegation.created","delegation":{"id":"d1"}}"""))
        assertNull(GptLiveProtocol.decode("""{"type":"session.delegation.created","delegation":{"id":"d1","target":"server"}}"""))
    }

    @Test fun decodesTheFramelessEvents() {
        assertEquals(ServerEvent.InputTranscript("hi"), GptLiveProtocol.decode("""{"type":"input_transcript.added","item":{"text":"hi"}}"""))
        assertEquals(ServerEvent.OutputTranscript("yo"), GptLiveProtocol.decode("""{"type":"output_transcript.added","item":{"text":"yo"}}"""))
        assertEquals(ServerEvent.TurnDone(true, "hi"), GptLiveProtocol.decode("""{"type":"turn.done","turn":{"role":"user","transcript":"hi"}}"""))
        assertEquals(
            ServerEvent.Delegation("d1", "check it"),
            GptLiveProtocol.decode(
                """{"type":"delegation.created","item":{"type":"delegation","target":"client","id":"d1",
                   "content":[{"type":"input_text","text":"check "},{"type":"image"},{"type":"input_text","text":"it"}]}}""",
            ),
        )
    }

    @Test fun decodesErrorsAndSkipsWhatItDoesNotKnow() {
        assertEquals(ServerEvent.Error("bad_voice", "No such voice"), GptLiveProtocol.decode("""{"type":"error","error":{"code":"bad_voice","message":"No such voice"}}"""))
        assertEquals(ServerEvent.SessionClosed("idle"), GptLiveProtocol.decode("""{"type":"session.closed","reason":"idle"}"""))
        listOf("", "[]", "{}", """{"type":"rate_limits.updated"}""", """{"type":"turn.done","turn":{"role":"tool","transcript":"x"}}""")
            .forEach { assertNull(it, GptLiveProtocol.decode(it)) }
    }

    @Test fun gaAppendsNameTheDelegationOrNull() {
        assertEquals(
            listOf(json("""{"type":"session.commentary.append","content":"Done","delegation_id":"d1"}""")),
            GptLiveProtocol.appendMessages("Done", Channel.Speakable, "d1", Dialect.Ga),
        )
        assertEquals(
            listOf(json("""{"type":"session.thinking.append","content":"Working","delegation_id":null}""")),
            GptLiveProtocol.appendMessages("Working", Channel.Commentary, null, Dialect.Ga),
        )
        assertEquals(
            listOf(json("""{"type":"session.instructions.append","content":"Rules"}""")),
            GptLiveProtocol.appendMessages("Rules", Channel.Instructions, "d1", Dialect.Ga),
        )
    }

    @Test fun framelessAppendsUseTheirOwnShapes() {
        assertEquals(
            listOf(json("""{"type":"delegation.context.append","channel":"speakable","content":[{"type":"input_text","text":"Done"}],"delegation_item_id":"d1"}""")),
            GptLiveProtocol.appendMessages("Done", Channel.Speakable, "d1", Dialect.Frameless),
        )
        assertEquals(
            listOf(json("""{"type":"session.context.append","channel":"commentary","content":[{"type":"input_text","text":"${GptLiveProtocol.BRIEFING_CHUNK_PREFIX}Rules"}]}""")),
            GptLiveProtocol.appendMessages("Rules", Channel.Instructions, "d1", Dialect.Frameless),
        )
    }

    @Test fun chunksStayUnderTheLimitAndNeverSplitACodePoint() {
        val text = "aé漢🙂".repeat(200)
        val chunks = GptLiveProtocol.chunks("  $text\n")
        assertEquals(text, chunks.joinToString(""))
        assertTrue(chunks.all { it.toByteArray().size <= GptLiveProtocol.APPEND_MAX_BYTES })
        assertTrue(chunks.none { it.last().isHighSurrogate() || it.first().isLowSurrogate() })
        assertEquals(emptyList<String>(), GptLiveProtocol.chunks("  \n"))
        assertEquals(listOf("abc", "de"), GptLiveProtocol.chunks("abcde", limit = 3))
    }

    @Test fun aLongBriefingFitsWithItsPrefix() {
        val messages = GptLiveProtocol.appendMessages("é".repeat(1_000), Channel.Instructions, null, Dialect.Frameless)
        val texts = messages.map { Regex(""""text":"([^"]*)"""").find(it.toString())!!.groupValues[1] }
        assertTrue(texts.all { it.startsWith(GptLiveProtocol.BRIEFING_CHUNK_PREFIX) && it.toByteArray().size <= GptLiveProtocol.APPEND_MAX_BYTES })
    }

    // --- the turns the GA events don't end ---

    private val turns = GptLiveProtocol.TurnAssembler()
    private fun user(text: String) = ServerEvent.InputTranscript(text)
    private fun model(text: String) = ServerEvent.OutputTranscript(text)

    @Test fun aDelegationEndsTheUsersTurnOnce() {
        turns.receive(user("check"), 0)
        turns.receive(user(" my mail"), 0)
        val delegation = ServerEvent.Delegation("d1", "")
        assertEquals(listOf(ServerEvent.TurnDone(true, "check my mail"), delegation), turns.receive(delegation, 0))
        assertEquals(emptyList<ServerEvent>(), turns.receive(delegation, 0))
    }

    @Test fun theUsersTurnSurvivesTheModelTalkingOverIt() {
        turns.receive(user("what is"), 0)
        assertEquals(listOf(model("Hm")), turns.receive(model("Hm"), 0))
        assertEquals(listOf(ServerEvent.TurnDone(false, "Hm"), user(" the time")), turns.receive(user(" the time"), 0))
        assertEquals(ServerEvent.TurnDone(true, "what is the time"), turns.flushUserTurn())
        assertNull(turns.flushUserTurn())
    }

    @Test fun theEndOfADelegatedRequestDoesNotJoinTheNextOne() {
        turns.receive(user("book a"), 0)
        turns.receive(ServerEvent.Delegation("d1", ""), 0)
        turns.receive(user(" table"), 1_000)
        assertEquals(listOf(ServerEvent.TurnDone(true, " table"), model("On it")), turns.receive(model("On it"), 1_500))

        turns.receive(user("and a"), 10_000)
        assertEquals(listOf(model("Yes")), turns.receive(model("Yes"), 10_000))
    }

    @Test fun closingTheSessionEndsBothTurns() {
        turns.receive(user("a"), 0)
        turns.receive(model("b"), 0)
        val closed = ServerEvent.SessionClosed(null)
        assertEquals(listOf(ServerEvent.TurnDone(true, "a"), ServerEvent.TurnDone(false, "b"), closed), turns.receive(closed, 0))
    }
}
