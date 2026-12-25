package app.conduit.android.proto

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The dashboard's profile-scoped session listing (`GET /api/profiles/sessions`,
 * `web_routers/profiles.py:570-664`), the route iOS reads its chat list from
 * (`AppState+SessionCatalog.swift:759-816`).
 */
class DashboardSessionsParseTest {

    private val json = Json { ignoreUnknownKeys = true }

    /** A row as the host's `_session_rows` + `_tag_rows` serve it, cut to the cells the list reads. */
    private val workRow = """
        {
          "id": "20261209_101500_ab12cd",
          "runtime_revision": 0,
          "source": "local",
          "created_source": "cli",
          "model": "anthropic/claude-sonnet-4.5",
          "title": "Fix the Chats tab",
          "started_at": 1765278900.25,
          "ended_at": null,
          "message_count": 12,
          "archived": false,
          "auto_archived": 0,
          "pinned": false,
          "hidden": 0,
          "unread": false,
          "preview": "Why does the list say No Sessions?",
          "last_active": 1765279900.5,
          "profile": "work",
          "is_default_profile": false,
          "is_active": true
        }
    """.trimIndent()

    @Test
    fun `a compacted chat's row keeps its lineage`() {
        val row = Parse.dashboardSessions(
            json.parseToJsonElement(
                """{"sessions":[{"id":"tip","profile":"work","message_count":3,"_lineage_root_id":"root","_lineage_ids":["root","mid","tip",null]}]}""",
            ).jsonObject,
            "work",
        ).single()

        assertEquals("root", row.pinId)
        assertEquals(setOf("root", "mid", "tip"), row.pinIds)
    }

    @Test
    fun `a profile listing row reads the fields the chat list draws`() {
        val row = Parse.dashboardSessions(
            json.parseToJsonElement("""{"sessions":[$workRow],"total":1,"limit":200,"offset":0,"errors":[]}""")
                .jsonObject,
            "work",
        ).single()

        assertEquals("20261209_101500_ab12cd", row.id)
        assertEquals("Fix the Chats tab", row.title)
        assertEquals("Why does the list say No Sessions?", row.preview)
        // Newest activity first, as the listing orders it (iOS `last_active`).
        assertEquals(1765279900.5, row.updatedAt!!, 0.001)
        assertEquals("work", row.profile)
        assertFalse(row.archived)
        assertFalse(row.pinned)
        assertEquals("anthropic/claude-sonnet-4.5", row.model)
        assertEquals("local", row.source)
        assertEquals(false, row.unread)
    }

    /** The plugin archives a saved call as it ends, so Hermes Desktop doesn't list it (iOS `isArchivedVoiceChat`). */
    @Test
    fun `a saved call archived by the plugin is listed as voice, one the user archived isn't`() {
        fun row(id: String, reason: String, autoArchived: Int) =
            """{"id":"$id","source":"cli","end_reason":"$reason","archived":true,"auto_archived":$autoArchived,"message_count":4,"profile":"work"}"""
        val rows = Parse.dashboardSessions(
            json.parseToJsonElement(
                """{"sessions":[${row("call", "conduit_voice", 1)},${row("mine", "conduit_voice", 0)},${row("swept", "idle", 1)}]}""",
            ).jsonObject,
            "work",
        )
        assertEquals(listOf("call" to false, "mine" to true, "swept" to true), rows.map { it.id to it.archived })
        assertEquals(listOf("voice", "cli", "cli"), rows.map { it.source })
    }

    @Test
    fun `a cron row keeps its source so the list can split the scheduled runs`() {
        val row = Parse.dashboardSessions(
            json.parseToJsonElement(
                """{"sessions":[{"id":"run-1","title":"Nightly","source":"cron","started_at":1765270000.0,"message_count":4,"profile":"work"}]}""",
            ).jsonObject,
            "work",
        ).single()

        assertEquals("cron", row.source)
        // No `last_active`: the start is the time the list orders by.
        assertEquals(1765270000.0, row.updatedAt!!, 0.001)
        assertFalse(row.pinned)
        assertNull(row.unread)
    }

    @Test
    fun `another profile's row and a row with no message are dropped`() {
        val rows = Parse.dashboardSessions(
            json.parseToJsonElement(
                """
                {"sessions":[
                  $workRow,
                  {"id":"home-1","title":"Not mine","source":"local","started_at":1765270000.0,
                   "message_count":3,"profile":"home"},
                  {"id":"empty-1","title":"Shadow row","source":"local","started_at":1765270000.0,
                   "message_count":0,"profile":"work"},
                  {"id":"unowned-1","title":"Nobody's","source":"local","started_at":1765270000.0,
                   "message_count":5}
                ],"total":4}
                """.trimIndent(),
            ).jsonObject,
            "work",
        )

        assertEquals(listOf("20261209_101500_ab12cd"), rows.map { it.id })
    }

    @Test
    fun `the owner compares trimmed and case-insensitively as iOS compares it`() {
        val rows = Parse.dashboardSessions(
            json.parseToJsonElement(
                """{"sessions":[{"id":"a","title":"T","message_count":1,"profile":" Work "}]}""",
            ).jsonObject,
            "work",
        )

        assertEquals(listOf("a"), rows.map { it.id })
    }

    @Test
    fun `a host newest-message preview is read beside the first-prompt preview`() {
        val row = Parse.dashboardSessions(
            json.parseToJsonElement(
                """{"sessions":[{"id":"a","title":"T","message_count":3,"profile":"work","preview":"the opening prompt","last_message_preview":"the newest words"}]}""",
            ).jsonObject,
            "work",
        ).single()

        assertEquals("the opening prompt", row.preview)
        assertEquals("the newest words", row.lastMessagePreview)
    }

    @Test
    fun `a blank newest-message preview reads as absent`() {
        val row = Parse.dashboardSessions(
            json.parseToJsonElement(
                """{"sessions":[{"id":"a","title":"T","message_count":3,"profile":"work","preview":"the opening prompt","last_message_preview":"  "}]}""",
            ).jsonObject,
            "work",
        ).single()

        assertNull(row.lastMessagePreview)
    }

    @Test
    fun `the gateway listing reads a newest-message preview too`() {
        val rows = Parse.sessions(
            json.parseToJsonElement(
                """[{"id":"a","title":"T","preview":"the opening prompt","last_message_preview":"the newest words"}]""",
            ),
        )

        assertEquals("the opening prompt", rows.single().preview)
        assertEquals("the newest words", rows.single().lastMessagePreview)
    }

    @Test
    fun `an answer without a sessions array is no rows`() {
        assertTrue(Parse.dashboardSessions(json.parseToJsonElement("""{"detail":"Not Found"}""").jsonObject, "work").isEmpty())
    }
}
