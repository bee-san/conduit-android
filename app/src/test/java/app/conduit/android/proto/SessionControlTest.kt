package app.conduit.android.proto

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionControlTest {

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    // The shape of `tui_gateway/methods_session_control.py:_snapshot_control`, fields Conduit doesn't draw included.
    private val control = """
        {"goal":{"title":"Ship it","status":"paused","turns_used":3,"max_turns":20,"contract":{"outcome":""},
                 "subgoals":["tests pass","docs updated"],"gates":[],"paused_reason":"waiting on you"},
         "loop":{"prompt":"check CI","status":"active","mode":"interval","interval_seconds":300.0,"current_delay":300.0,
                 "times":0,"until":"CI is green","max_ticks":10,"ticks_fired":2,"created_at":1.5,"last_fired_at":2.0,
                 "next_due_at":3.0,"awaiting_response":false,"deferred_by_goal":true},
         "heartbeat":{"prompt":"anything new?","status":"active","interval_seconds":1800,"created_at":1.0,
                      "last_fired_at":2.0,"fire_count":4},
         "revision":"abc","updated_at":2.0}
    """

    @Test
    fun `an update carries the goal, the loop and the heartbeat`() {
        val event = Parse.event(json("""{"type":"session.control.update","session_id":"s1","payload":{"control":$control}}"""))
        assertEquals(
            StreamEvent.SessionControl(
                "s1",
                SessionControlSnapshot(
                    goal = SessionControlSnapshot.Goal("Ship it", "paused", 3, 20, listOf("tests pass", "docs updated")),
                    loop = SessionControlSnapshot.Loop(
                        "check CI", "active", 300.0, 300.0, runs = 2, maxTicks = 10, until = "CI is green", deferredByGoal = true,
                    ),
                    heartbeat = SessionControlSnapshot.Heartbeat("anything new?", "active", 1800.0),
                ),
            ),
            event,
        )
    }

    @Test
    fun `what ended is gone, and a payload without controls says nothing`() {
        val ended = """
            {"goal":{"title":"Old","status":"cleared"},"loop":{"prompt":"over","status":"done"},"heartbeat":null,"revision":""}
        """
        assertTrue(SessionControlSnapshot.from(json("""{"control":$ended}"""))!!.isEmpty)
        assertNull(SessionControlSnapshot.from(json("""{"error":"nope"}""")))
        assertNull(SessionControlSnapshot.from(json("""{"control":{"goal":{"status":"active"}}}""")))
        // The runtime form of the same event has no controls in it.
        assertNull(Parse.event(json("""{"type":"session.control.update","session_id":"s1","payload":{"reasoning_effort":"low"}}""")))
    }

    @Test
    fun `an answer has Hermes' words, and a resumed goal the turn to send`() {
        val paused = SessionControlAnswer.from(
            json("""{"control":$control,"dispatch":{"type":"exec","output":" ⏸ Goal paused: Ship it ","notice":null,"message":null,"display":null}}"""),
        )
        assertEquals("⏸ Goal paused: Ship it", paused.note)
        assertNull(paused.prompt)
        assertEquals("Ship it", paused.snapshot?.goal?.title)

        val resumed = SessionControlAnswer.from(
            json("""{"dispatch":{"type":"send","output":null,"notice":"▶ Goal resumed: Ship it","message":"Keep going.","display":"/goal resume"}}"""),
        )
        assertEquals(SessionControlAnswer(null, "▶ Goal resumed: Ship it", "Keep going."), resumed)
    }
}
