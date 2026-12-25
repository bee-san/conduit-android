package app.conduit.android.data

import app.conduit.android.proto.Parse
import app.conduit.android.proto.SessionSummary
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which source a chat is filed under, and what the Chats list does with it. */
class SessionSourceTest {

    @Test
    fun `gateway platforms are named by their Hermes source`() {
        // iOS `testGatewayPlatformsAreNamedByTheirHermesSource`.
        mapOf(
            "slack" to SessionSource.Slack, "whatsapp" to SessionSource.WhatsApp, "whatsapp_cloud" to SessionSource.WhatsApp,
            "signal" to SessionSource.Signal, "bluebubbles" to SessionSource.IMessage, "photon" to SessionSource.IMessage,
            "matrix" to SessionSource.Matrix, "mattermost" to SessionSource.Mattermost, "teams" to SessionSource.Teams,
            "google_chat" to SessionSource.GoogleChat, "email" to SessionSource.Email, "sms" to SessionSource.Sms,
            "irc" to SessionSource.Irc, "line" to SessionSource.Line, "simplex" to SessionSource.SimpleX,
            "weixin" to SessionSource.WeChat, "wecom" to SessionSource.WeCom, "wecom_callback" to SessionSource.WeCom,
            "feishu" to SessionSource.Feishu, "dingtalk" to SessionSource.DingTalk, "qqbot" to SessionSource.QQ,
            "yuanbao" to SessionSource.Yuanbao, "buzz" to SessionSource.Buzz, "raft" to SessionSource.Raft,
            "ntfy" to SessionSource.Ntfy, "a2a" to SessionSource.A2A, "msgraph_webhook" to SessionSource.Webhook,
            "api_server" to SessionSource.Api, "Slack" to SessionSource.Slack, "discord" to SessionSource.Discord,
            "telegram" to SessionSource.Telegram, "cron" to SessionSource.Cron, "voice" to SessionSource.Voice,
        ).forEach { (name, source) -> assertEquals(name, source, SessionSource.of(name)) }
        // The person's own chats (Conduit starts its own as "gui"), and a platform this app doesn't know yet.
        listOf(null, "", "gui", "desktop", "cli", "local", "tui").forEach { assertEquals(SessionSource.Chat, SessionSource.of(it)) }
        listOf("relay", "voice_job").forEach { assertEquals(SessionSource.Other, SessionSource.of(it)) }
    }

    @Test
    fun `a chat handed off to a platform is filed there once that is done`() {
        fun source(cells: String): SessionSource {
            val row = """{"id":"a","message_count":2,"profile":"default",$cells}"""
            val listed = Parse.dashboardSessions(Json.parseToJsonElement("""{"sessions":[$row]}""").jsonObject, "default")
            return listed.single().chatSource
        }
        assertEquals(SessionSource.Slack, source(""""source":"desktop","handoff_platform":"slack","handoff_state":"completed""""))
        assertEquals(SessionSource.Slack, source(""""source":"cli","handoff_platform":"slack""""))
        assertEquals(SessionSource.Slack, source(""""source":"relay","handoff_platform":"slack","handoff_state":"completed""""))
        assertEquals(SessionSource.Chat, source(""""source":"desktop","handoff_platform":"slack","handoff_state":"pending""""))
        assertEquals(SessionSource.Chat, source(""""source":"desktop","handoff_platform":"slack","handoff_state":"failed""""))
        assertEquals(SessionSource.Chat, source(""""source":"desktop","handoff_platform":null,"handoff_state":null"""))
        assertEquals(SessionSource.Chat, source(""""source":"desktop","handoff_platform":"relay","handoff_state":"completed""""))
        assertEquals(SessionSource.Telegram, source(""""source":"telegram","handoff_platform":"slack","handoff_state":"completed""""))
    }

    @Test
    fun `only other apps' sources can be hidden`() {
        assertEquals(setOf(SessionSource.Chat, SessionSource.Voice, SessionSource.Cron), SessionSource.entries.filterNot { it.canBeHidden }.toSet())
    }

    private fun row(id: String, source: String, at: Double, pinned: Boolean = false) =
        SessionSummary(id, id, preview = null, updatedAt = at, profile = "default", archived = false, pinned = pinned, source = source)

    private val chats = listOf(row("own", "desktop", 9.0), row("tele", "telegram", 7.0), row("disc", "discord", 5.0))
    private val runs = listOf(row("run", "cron", 8.0), row("pinnedRun", "cron", 1.0, pinned = true))

    private fun listed(filter: SessionsFilter, vararg sources: SessionSource) =
        SessionManagement.filter(chats, runs, doneIds = setOf("tele", "run"), filter, sources.toSet()).map { it.id }

    @Test
    fun `chosen sources list their chats alone, beside the other filter`() {
        assertEquals(listOf("tele"), listed(SessionsFilter.All, SessionSource.Telegram))
        assertEquals(listOf("tele", "disc"), listed(SessionsFilter.All, SessionSource.Discord, SessionSource.Telegram))
        assertEquals(listOf("disc"), listed(SessionsFilter.InProgress, SessionSource.Telegram, SessionSource.Discord))
        assertEquals(listOf("tele"), listed(SessionsFilter.Done, SessionSource.Telegram, SessionSource.Discord))
        // Scheduled is one more source.
        assertEquals(listOf("run", "tele", "pinnedRun"), listed(SessionsFilter.Scheduled, SessionSource.Telegram))
        assertTrue(listed(SessionsFilter.All, SessionSource.Slack).isEmpty())
    }

    @Test
    fun `no chosen source lists what the other filter does`() {
        assertEquals(listOf("pinnedRun", "own", "tele", "disc"), listed(SessionsFilter.All))
        assertEquals(listOf("run", "pinnedRun"), listed(SessionsFilter.Scheduled))
        assertEquals(listOf("own", "disc", "pinnedRun"), listed(SessionsFilter.InProgress))
        assertEquals(listOf("run", "tele"), listed(SessionsFilter.Done))
    }

    @Test
    fun `a hidden source's chats leave the list unless they are pinned`() {
        val hidden = setOf(SessionSource.Telegram, SessionSource.Discord)
        assertEquals(listOf("own", "disc"), SessionManagement.withoutSources(chats, hidden, pinnedIds = listOf("disc")).map { it.id })
        assertEquals(chats, SessionManagement.withoutSources(chats, emptySet(), pinnedIds = emptyList()))
    }
}
