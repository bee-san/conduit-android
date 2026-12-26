package app.conduit.android.data

import app.conduit.android.net.RpcError
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.GroupDecoders
import app.conduit.android.proto.GroupEvent
import app.conduit.android.proto.GroupLogPage
import app.conduit.android.proto.GroupMember
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Group Chats' pure logic, after iOS GroupChatModelsTests. */
class GroupRoomTest {

    private fun json(s: String): JsonElement = Json.parseToJsonElement(s)

    private fun event(seq: Int, kind: String = "message.user", room: String = "r1", text: String = "hi",
                      actorKind: String = "user", actorId: String = "u", extra: String = ""): GroupEvent =
        GroupDecoders.event(
            json("""{"room_id":"$room","seq":$seq,"event_id":"e$seq","kind":"$kind","actor":{"kind":"$actorKind","id":"$actorId"},"payload":{"text":"$text"$extra},"created_at":1.5}"""),
        )!!

    private fun page(vararg events: GroupEvent) =
        GroupLogPage(events.toList(), events.lastOrNull()?.seq ?: 0, events.lastOrNull()?.seq ?: 0, false, "g", 1)

    @Test
    fun `only an explicit peer target kind is a peer`() {
        fun member(s: String) = GroupDecoders.member(json(s))!!
        assertFalse(member("""{"member_id":"a","profile":"a"}""").isPeer)
        assertFalse(member("""{"member_id":"a","profile":"a","target":{"kind":"local"}}""").isPeer)
        assertTrue(member("""{"member_id":"a","profile":"a","target":{"kind":"peer"}}""").isPeer)
    }

    @Test
    fun `capabilities need methods and report the foundation`() {
        val caps = GroupDecoders.capabilities(
            json("""{"protocol_version":2,"methods":["groups.list","groups.create","groups.state","groups.send","groups.log","groups.disband","groups.stop"],"driver":true}"""),
        )!!
        assertTrue(caps.foundationSupported)
        assertTrue(caps.supports("groups.stop"))
        assertFalse(caps.supports("groups.approve"))
        assertNull(GroupDecoders.capabilities(json("""{"methods":[]}""")))
    }

    @Test
    fun `a room row without an id is dropped and a fraction is not a seq`() {
        assertNull(GroupDecoders.room(json("""{"name":"x"}""")))
        assertNull(GroupDecoders.event(json("""{"room_id":"r","seq":1.5,"kind":"message.user"}""")))
        val room = GroupDecoders.room(
            json("""{"room_id":"r1","name":"Crew","members":[{"member_id":"a","profile":"a","handle":"ann","display_name":"Ann","target":{"kind":"peer"}}],"disbanded_at":9.0}"""),
        )!!
        assertTrue(room.isDisbanded)
        assertTrue(room.isLinked)
        assertEquals("Ann", room.members[0].label)
    }

    @Test
    fun `replay drops duplicates, sorts, and flags a gap`() {
        val r = GroupRoomReplay("r1")
        r.adopt(page(event(2), event(1), event(2)))
        assertEquals(listOf(1, 2), r.events.map { it.seq })
        assertFalse(r.hasGap)
        r.adopt(page(event(5)))
        assertTrue(r.hasGap)
        assertEquals(5, r.sinceSeq)
        r.adopt(page(event(3, room = "other")))
        assertEquals(5, r.cursor)
    }

    @Test
    fun `an initial tail is not a gap and a skipping page is detected`() {
        val r = GroupRoomReplay("r1")
        r.adoptInitialTail(page(event(40), event(41)))
        assertFalse(r.hasGap)
        assertEquals(41, r.cursor)
        assertFalse(r.pageSkipsAhead(page(event(42), event(43))))
        assertTrue(r.pageSkipsAhead(page(event(44))))
    }

    @Test
    fun `replay trims to the tail window only past the retained limit`() {
        val r = GroupRoomReplay("r1")
        r.adopt(page(*(1..1_000).map { event(it) }.toTypedArray()))
        assertEquals(1_000, r.events.size)
        r.adopt(page(event(1_001)))
        assertEquals(500, r.events.size)
        assertEquals(1_001, r.cursor)
    }

    @Test
    fun `outbox keeps one id until accepted and refuses other text`() {
        val o = GroupRoomOutbox()
        var n = 0
        val first = o.beginSend("hello") { "id${++n}" }
        assertEquals(first, o.beginSend("hello") { "id${++n}" })
        assertEquals(1, n)
        assertFalse(o.accepts("other"))
        o.accept("nope")
        assertNotNull(o.pending)
        o.accept(first.eventId)
        assertNull(o.pending)
        assertTrue(o.accepts("other"))
    }

    @Test
    fun `the server event id is user colon sha256 of the trimmed client id`() {
        // sha256("abc")
        assertEquals(
            "user:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            GroupRoomOutbox.serverEventId("  abc "),
        )
    }

    private fun bot(name: String, title: String? = null, display: String = "") =
        BotProfile(name = name, botTitle = title, displayName = display)

    @Test
    fun `room handles prefer the friendly tag and refuse a clash`() {
        assertEquals(
            listOf("research-buddy", "writer"),
            GroupMentions.roomHandles(listOf(bot("rb", "Research Buddy"), bot("writer"))),
        )
        assertEquals(listOf("hermes", "x"), GroupMentions.roomHandles(listOf(bot("default"), bot("x"))))
        // two bots with the same friendly tag: the second falls back to its profile name
        assertEquals(listOf("sam", "bob"), GroupMentions.roomHandles(listOf(bot("a", "Sam"), bot("bob", "Sam"))))
        // the same profile twice cannot be told apart
        assertNull(GroupMentions.roomHandles(listOf(bot("a"), bot("a"))))
        // "all" is reserved even as a profile name
        assertNull(GroupMentions.roomHandles(listOf(bot("all"))))
    }

    @Test
    fun `name forms slug and collapse`() {
        assertEquals(listOf("research-buddy", "researchbuddy"), GroupMentions.nameForms("Research Buddy"))
        assertEquals(emptyList<String>(), GroupMentions.nameForms("All"))
        assertEquals(emptyList<String>(), GroupMentions.nameForms("   "))
    }

    private val members = listOf(
        GroupMember("ann", "ann", "ann", "Ann Lee"),
        GroupMember("bo", "bo", "bo", "Research Bo"),
    )

    @Test
    fun `mentions classify members, broadcast and humans, email and code stay plain`() {
        assertEquals(GroupMentions.Kind.Agent, GroupMentions.classify("ANN", members))
        assertEquals(GroupMentions.Kind.Agent, GroupMentions.classify("research", members))
        assertEquals(GroupMentions.Kind.Broadcast, GroupMentions.classify("all", members))
        assertEquals(GroupMentions.Kind.Human, GroupMentions.classify("user", members))
        assertNull(GroupMentions.classify("nobody", members))
        val spans = GroupMentions.spans("hi @ann and a@all, `@bo` @nobody\n```\n@ann\n```", members)
        assertEquals(1, spans.size)
        assertEquals(3..6, spans[0].first)
    }

    @Test
    fun `mentions after CJK prose and full-width punctuation are recognised`() {
        val local = members + listOf(
            GroupMember("mira", "mira", "mira", "Mira"),
            GroupMember("piko", "piko", "piko", "Piko"),
        )
        fun assertSpans(text: String, vararg ranges: IntRange) {
            val spans = GroupMentions.spans(text, local)
            assertEquals(ranges.size, spans.size)
            for ((i, range) in ranges.withIndex()) assertEquals(range, spans[i].first)
        }
        assertSpans("你好，@mira 你看", 3..7)
        assertSpans("所以@mira 是對的", 2..6)
        assertSpans("（@mira）", 1..5)
        assertSpans("@mira.", 0..4)
        assertSpans("@mira..", 0..4)
        assertSpans("@mira.你看", 0..4)
        assertSpans("@mira:")
        assertSpans("@mira:.")
        assertSpans("@mira-", 0..5)
        assertSpans("@mira_", 0..5)
        assertSpans("x.com/@mira")
        assertSpans("a@all")
        assertSpans("ok @mira、@piko", 3..7, 9..13)
        assertTrue(GroupMentions.suggestions("中文@m", local).contains("mira"))
        assertEquals("中文@mira ", GroupMentions.completing("中文@m", "mira"))
    }

    @Test
    fun `the composer offers member tags after a trailing at and completes them`() {
        assertEquals(listOf("ann", "all"), GroupMentions.suggestions("hey @a", members))
        assertEquals(emptyList<String>(), GroupMentions.suggestions("hey @ann", members))
        assertEquals(emptyList<String>(), GroupMentions.suggestions("hey", members))
        assertEquals("hey @ann ", GroupMentions.completing("hey @a", "ann"))
    }

    @Test
    fun `the transcript draws messages and failures, not bookkeeping`() {
        val events = listOf(
            event(1, text = "hello"),
            event(2, "message.member", text = "hi back", actorKind = "member", actorId = "ann"),
            event(3, "turn.started", extra = ""","member_id":"bo""""),
            event(4, "turn.failed", extra = ""","member_id":"bo""""),
            event(5, text = "later", actorId = "cron:job1"),
        )
        val rows = GroupTranscript.rows(events, members)
        assertEquals(4, rows.size)
        assertEquals("Ann Lee", (rows[1] as GroupRow.Member).author)
        assertEquals("Research Bo couldn't answer.", (rows[2] as GroupRow.Notice).text)
        assertTrue((rows[3] as GroupRow.User).scheduled)
    }

    @Test
    fun `member pills follow the last message's turns, then the driver`() {
        val events = listOf(
            event(1, text = "q", extra = ""),
            event(2, "turn.settled", extra = ""","member_id":"ann","discussion_event_id":"e1""""),
            event(3, "turn.failed", extra = ""","member_id":"bo","discussion_event_id":"e1""""),
        )
        val idle = GroupTranscript.memberStatuses(events, members, null)
        assertEquals(GroupMemberStatus.Replied, idle["ann"])
        assertEquals(GroupMemberStatus.Failed, idle["bo"])
        val driver = GroupDecoders.driverStatus(
            json("""{"working":true,"member_activity":[{"member_id":"bo","status":"running"}],"pending_actions":[{"kind":"approval","member_id":"ann","task_id":"t","execution_generation":2,"request_id":"q1","approval":{"command":"ls","choices":["once","deny","always"]}}]}"""),
        )!!
        val busy = GroupTranscript.memberStatuses(events, members, driver)
        assertEquals(GroupMemberStatus.Responding, busy["bo"])
        assertEquals(GroupMemberStatus.NeedsApproval, busy["ann"])
        assertEquals(listOf("once", "deny"), driver.pendingApprovals[0].choices)
    }

    @Test
    fun `a pending approval missing a part of its identity is skipped`() {
        val d = GroupDecoders.driverStatus(
            json("""{"pending_actions":[{"kind":"approval","member_id":"ann","task_id":"t","request_id":"q"},{"kind":"clarify","member_id":"x"}]}"""),
        )!!
        assertTrue(d.pendingApprovals.isEmpty())
    }

    // ---- session, against a scripted gateway -----------------------------------------------

    private class FakeGateway : GroupsRpc {
        val calls = mutableListOf<Pair<String, JsonObject?>>()
        val log = mutableListOf<String>()           // raw event JSON, ascending
        var disbanded = false
        var sendFails = 0
        var working = false
        /** Stands in for Hermes' 2 MB page budget. */
        var pageFits = Int.MAX_VALUE
        /** Runs before a page of the log is answered. */
        var onLog: suspend () -> Unit = {}

        private fun room() = """{"room_id":"r1","name":"Crew","members":[{"member_id":"ann","profile":"ann","handle":"ann","display_name":"Ann"}],"disbanded_at":${if (disbanded) "5.0" else "null"},"latest_seq":$latestSeq}"""

        private val latestSeq get() = log.maxOfOrNull { Json.parseToJsonElement(it).jsonObject["seq"]!!.jsonPrimitive.content.toInt() } ?: 0

        fun post(count: Int) = repeat(count) {
            val seq = log.size + 1
            log += """{"room_id":"r1","seq":$seq,"event_id":"e$seq","kind":"message.user","actor":{"kind":"user","id":"u"},"payload":{"text":"m$seq"}}"""
        }

        override suspend fun call(method: String, params: JsonObject?): JsonElement {
            calls += method to params
            if (method == "groups.log") onLog()
            return Json.parseToJsonElement(
                when (method) {
                    "groups.state" -> """{"room":${room()},"driver_status":{"working":$working},"context":{"purpose":"p"}}"""
                    "groups.log" -> {
                        val since = params!!["since_seq"]!!.jsonPrimitive.content.toInt()
                        // Hermes pages forward from since_seq, 100 events unless asked for more.
                        val limit = params["limit"]?.jsonPrimitive?.content?.toInt() ?: 100
                        val evs = log.filter { Json.parseToJsonElement(it).jsonObject["seq"]!!.jsonPrimitive.content.toInt() > since }.take(minOf(limit, pageFits))
                        val cursor = evs.lastOrNull()?.let { Json.parseToJsonElement(it).jsonObject["seq"]!!.jsonPrimitive.content.toInt() } ?: since
                        """{"events":[${evs.joinToString(",")}],"latest_seq":$latestSeq,"has_more":${cursor < latestSeq}}"""
                    }
                    "groups.send" -> {
                        if (sendFails > 0) { sendFails--; throw java.io.IOException("offline") }
                        val seq = log.size + 1
                        val id = params!!["event_id"]!!.jsonPrimitive.content
                        val text = params["payload"]!!.jsonObject["text"]!!.jsonPrimitive.content
                        // a retried id deduplicates, as the gateway does
                        if (log.none { it.contains("\"event_id\":\"$id\"") }) {
                            log += """{"room_id":"r1","seq":$seq,"event_id":"$id","kind":"message.user","actor":{"kind":"user","id":"u"},"payload":{"text":"$text"}}"""
                        }
                        """{"event":${log.last()},"accepted":true}"""
                    }
                    "groups.stop" -> { working = false; """{"cancelled":1}""" }
                    "groups.disband" -> { disbanded = true; "{}" }
                    else -> throw RpcError(-32601, "no such method", null)
                },
            )
        }
    }

    @Test
    fun `opening a room loads its tail and a send shows up`() = runBlocking {
        val gw = FakeGateway()
        gw.log += """{"room_id":"r1","seq":1,"event_id":"e1","kind":"message.user","actor":{"kind":"user","id":"u"},"payload":{"text":"first"}}"""
        val api = GroupsApi(gw)
        val session = GroupRoomSession(api, api.list0(), mintEventId = { "cid" })
        session.open()
        assertEquals(1, session.state.value.rows.size)
        assertTrue(session.send("  second "))
        assertEquals(listOf("first", "second"), session.state.value.rows.map { (it as GroupRow.User).text })
        assertNull(session.state.value.pendingText)
    }

    @Test
    fun `a long room opens on its newest events, not its oldest`() = runBlocking {
        val gw = FakeGateway().apply { post(700) }
        val api = GroupsApi(gw)
        val session = GroupRoomSession(api, api.list0())
        session.open()
        assertEquals((201..700).toList(), session.state.value.rows.map { it.seq })
        gw.post(1)
        session.poll()
        assertEquals((201..701).toList(), session.state.value.rows.map { it.seq })

        // A gap in the log rebuilds from the newest too.
        gw.post(2)
        gw.log.removeAt(701)
        session.poll()
        assertEquals(703, session.state.value.rows.last().seq)
        assertEquals(204, session.state.value.rows.first().seq)
    }

    @Test
    fun `a room whose events are too large for one page still opens on its newest`() = runBlocking {
        val gw = FakeGateway().apply { post(700); pageFits = 200 }
        val api = GroupsApi(gw)
        val session = GroupRoomSession(api, api.list0())
        session.open()
        assertEquals((201..700).toList(), session.state.value.rows.map { it.seq })
    }

    @Test
    fun `two polls at once don't lose events while a room is rebuilt`() = runTest {
        val gw = FakeGateway().apply { post(100); pageFits = 200 }
        val api = GroupsApi(gw)
        val session = GroupRoomSession(api, api.list0())
        session.open()
        gw.post(601)
        gw.log.removeAt(100) // the gap both polls see
        var asked = 0
        // One poll's first tail page lands between the other's second and third.
        gw.onLog = { delay(if (++asked == 4) 25 else 10) }
        listOf(launch { session.poll() }, launch { session.poll() }).joinAll()
        assertEquals((202..701).toList(), session.state.value.rows.map { it.seq })
    }

    @Test
    fun `opening a room doesn't chase the events that arrive meanwhile`() = runBlocking {
        val gw = FakeGateway().apply { post(300); pageFits = 200 }
        val api = GroupsApi(gw)
        val session = GroupRoomSession(api, api.list0())
        gw.onLog = { if (gw.calls.size < 20) gw.post(200) }
        session.open()
        assertEquals(2, gw.calls.count { it.first == "groups.log" })
    }

    @Test
    fun `a log that isn't answered in time is a failure, not the end of the polling`() = runTest {
        val gw = FakeGateway().apply { post(1) }
        val api = GroupsApi(gw)
        val session = GroupRoomSession(api, api.list0())
        gw.onLog = { withTimeout(1) { awaitCancellation() } }
        session.open()
        assertFalse(session.state.value.loading)
        assertNotNull(session.state.value.error)
        session.poll()
        gw.onLog = {}
        session.poll()
        assertEquals(1, session.state.value.rows.size)
        assertNull(session.state.value.error)
    }

    @Test
    fun `an outer timeout ends the open instead of showing an error`() = runTest {
        val gw = FakeGateway().apply { post(1) }
        val api = GroupsApi(gw)
        val session = GroupRoomSession(api, api.list0())
        gw.onLog = { awaitCancellation() }
        assertTrue(runCatching { withTimeout(1) { session.open() } }.exceptionOrNull() is kotlinx.coroutines.TimeoutCancellationException)
        assertNull(session.state.value.error)
    }

    @Test
    fun `a room asks for no more events than its host gives at once`() = runBlocking {
        val gw = FakeGateway().apply { post(300) }
        val api = GroupsApi(gw)
        val capabilities = GroupDecoders.capabilities(json("""{"protocol_version":2,"methods":["groups.log"],"max_log_limit":100}"""))
        val session = GroupRoomSession(api, api.list0(), capabilities)
        session.open()
        assertEquals((201..300).toList(), session.state.value.rows.map { it.seq })
    }

    @Test
    fun `a failed send keeps its id so the retry never posts a twin`() = runBlocking {
        val gw = FakeGateway().apply { sendFails = 1 }
        val api = GroupsApi(gw)
        val session = GroupRoomSession(api, api.list0(), mintEventId = { "cid" })
        session.open()
        session.send("hello")
        assertEquals("hello", session.state.value.pendingText)
        assertNotNull(session.state.value.error)
        assertFalse(session.send("different"))
        assertTrue(session.retry())
        assertEquals(1, gw.log.size)
        assertNull(session.state.value.pendingText)
    }

    @Test
    fun `stop and disband go through and a disbanded room closes`() = runBlocking {
        val gw = FakeGateway().apply { working = true }
        val api = GroupsApi(gw)
        val session = GroupRoomSession(api, api.list0())
        session.open()
        assertTrue(session.state.value.working)
        assertTrue(session.stop())
        assertFalse(session.state.value.working)
        assertTrue(session.disband())
        assertTrue(session.state.value.gone)
    }

    @Test
    fun `a missing groups capability reads as no Group Chat`() = runBlocking {
        val api = GroupsApi { _, _ -> throw RpcError(-32601, "method not found", null) }
        assertNull(api.capabilities())
    }

    private suspend fun GroupsApi.list0() = state("r1").first
}
