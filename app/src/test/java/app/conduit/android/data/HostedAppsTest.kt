package app.conduit.android.data

import app.conduit.android.net.RpcError
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Stands in for Hermes' `connectors.*` methods: each answers from [answers], and [calls] keeps what was asked. */
internal class FakeApps {
    val answers = mutableMapOf<String, (JsonObject) -> String>()
    val calls = mutableListOf<Pair<String, JsonObject>>()

    /** Runs before an answer, to keep it back. */
    var hold: suspend (method: String) -> Unit = {}
    val api = HostedAppsApi("https://hermes.example|default", ::rpc)

    init {
        answers["connectors.list"] = {
            """{"available":true,"connectors":[{"connector":"gmail","enabled":true,"connected":true,"connection_status":"active"},
                {"connector":"slack","enabled":true,"connected":false}]}"""
        }
        answers["connectors.catalog"] = {
            """{"connectors":[{"slug":"gmail","name":"Gmail","description":"Email","category":"productivity"},
                {"slug":"slack","name":"Slack","description":"Team chat","category":"communication"}]}"""
        }
        answers["connectors.accounts"] = { """{"accounts":[${account("a1", alias = "work")}]}""" }
        answers["connectors.policy.get"] = { policy() }
        answers["connectors.policy.set"] = { "{}" }
        answers["connection.respond"] = { "{}" }
        answers["connectors.operation.wake"] = { "{}" }
        answers["connectors.accounts.remove"] = { "{}" }
    }

    fun asked(method: String) = calls.filter { it.first == method }.map { it.second }

    private suspend fun rpc(method: String, params: JsonObject): JsonElement {
        calls += method to params
        hold(method)
        return Json.parseToJsonElement((answers[method] ?: throw RpcError(-32601, "unknown method", null))(params))
    }

    companion object {
        fun account(id: String, app: String = "gmail", alias: String? = null, status: String = "active", extra: String = "") =
            """{"connection_id":"$id","connector":"$app","status":"$status","label":"me@example.com","alias":${alias?.let { "\"$it\"" }},
                "active":true,"created_at":"2026-01-01"$extra}"""

        fun policy(member: String = """"mode":"unrestricted"""", others: String = "") =
            """{"layers":[$others{"kind":"member","revision":"r1","body":{$member}}]}"""

        fun operation(state: String, url: String? = null, account: String? = null, settled: Boolean = false, app: String = "slack", others: String = "") =
            """{"op_id":"op1","settled":$settled,"targets":[$others{"name":"$app","state":"$state","connect_url":${url?.let { "\"$it\"" }},
                "connection_id":${account?.let { "\"$it\"" }}}]}"""

        fun refusal(reason: String, code: Int = 4000) = RpcError(code, reason, buildJsonObject { put("reason", reason) })
    }
}

class HostedAppsTest {
    private val hermes = FakeApps()

    @Test
    fun `the catalog, the accounts and the rules make one list`() = runTest {
        val apps = hermes.api.snapshot(null).apps.associateBy { it.slug }
        val gmail = apps.getValue("gmail")
        assertEquals("work", gmail.accounts.single().name)
        assertEquals(HostedAppState.Connected, gmail.state)
        assertTrue(gmail.isYours)
        assertEquals(HostedAppState.Available, apps.getValue("slack").state)
        assertFalse(apps.getValue("slack").isYours)
    }

    @Test
    fun `an account replaced by a later sign-in no longer speaks for the app`() = runTest {
        hermes.answers["connectors.accounts"] = {
            """{"accounts":[${FakeApps.account("old", status = "revoked", extra = ""","disabled":true""")},${FakeApps.account("new")}]}"""
        }
        val gmail = hermes.api.snapshot(null).app("gmail")
        assertEquals(listOf("new"), gmail.accounts.map { it.id })
        assertEquals(HostedAppState.Connected, gmail.state)
    }

    @Test
    fun `an app or a tool the organization turned off is off for good`() = runTest {
        val org = """{"kind":"org","revision":"o1","body":{"mode":"deny","disabled_connectors":["slack"],
            "tools":{"gmail":["GMAIL_SEND"]},"tags":{"disable":["destructive"]}}},"""
        hermes.answers["connectors.policy.get"] = { FakeApps.policy(others = org) }
        val snapshot = hermes.api.snapshot(null)
        assertEquals(HostedAppState.OffByOrganization, snapshot.app("slack").state)
        assertEquals(HostedAppState.Connected, snapshot.app("gmail").state)
        val tools = listOf(HostedAppTool("GMAIL_SEND", "Send"), HostedAppTool("GMAIL_READ", "Read"), HostedAppTool("GMAIL_DROP", "Drop", hints = listOf("destructive")))
        assertEquals(setOf("GMAIL_SEND", "GMAIL_DROP"), snapshot.policy!!.lockedTools("gmail", tools))
    }

    @Test
    fun `rules that can't be read keep the last ones and say so`() = runTest {
        val org = """{"kind":"org","revision":"o1","body":{"mode":"allow","connectors":["gmail"]}},"""
        hermes.answers["connectors.policy.get"] = { FakeApps.policy(others = org) }
        val before = hermes.api.snapshot(null)
        // A mode this version doesn't know.
        hermes.answers["connectors.policy.get"] = { FakeApps.policy(member = """"mode":"later"""") }
        val after = hermes.api.snapshot(before.policy)
        assertTrue(after.rulesFailed)
        assertEquals(HostedAppState.OffByOrganization, after.app("slack").state)
    }

    @Test
    fun `without a Nous account there are no rules, and that is no failure`() = runTest {
        hermes.answers["connectors.policy.get"] = { throw FakeApps.refusal("NEEDS_NOUS_AUTH") }
        val snapshot = hermes.api.snapshot(null)
        assertFalse(snapshot.rulesFailed)
        assertNull(snapshot.policy)
    }

    @Test
    fun `an older Hermes or one without hosted apps has none`() = runTest {
        hermes.answers["connectors.list"] = { """{"available":false,"connectors":[]}""" }
        assertFalse(hermes.api.snapshot(null).available)
        hermes.answers.remove("connectors.list")
        assertFalse(hermes.api.snapshot(null).available)
        hermes.answers["connectors.list"] = { throw FakeApps.refusal("CONNECTORS_UNAVAILABLE") }
        assertFalse(hermes.api.snapshot(null).available)
    }

    @Test
    fun `switches name the rules they were read from`() = runTest {
        hermes.api.setEnabled("gmail", false, "r1")
        hermes.api.setDisabledTools("gmail", listOf("GMAIL_SEND"), "r2")
        assertEquals(
            listOf(
                """{"change":{"type":"connector","connector":"gmail","enabled":false},"expected_revision":"r1"}""",
                """{"change":{"type":"tools","connector":"gmail","disabled_tools":["GMAIL_SEND"]},"expected_revision":"r2"}""",
            ),
            hermes.asked("connectors.policy.set").map { it.toString() },
        )
    }

    @Test
    fun `account names follow Hermes' rule and stay apart`() {
        val accounts = listOf(HostedApps.account(Json.parseToJsonElement(FakeApps.account("a1", alias = "work")).jsonObject)!!)
        assertNull(HostedApps.accountNameProblem("home-2", accounts))
        assertNotNull(HostedApps.accountNameProblem("my work", accounts))
        assertNotNull(HostedApps.accountNameProblem("-work", accounts))
        assertNotNull(HostedApps.accountNameProblem("work", accounts))
        assertNull(HostedApps.accountNameProblem("work", accounts, renaming = "a1"))
    }

    @Test
    fun `a logo comes from the catalog over https only, else from the app's name`() {
        assertEquals("https://cdn.example.com/g.svg", HostedApps.logoUrl("gmail", "https://cdn.example.com/g.svg"))
        assertEquals("https://logos.composio.dev/api/gmail", HostedApps.logoUrl("gmail", "http://cdn.example.com/g.svg"))
        assertEquals("https://logos.composio.dev/api/a%2Fb%3Fc", HostedApps.logoUrl("a/b?c"))
    }

    @Test
    fun `only a web address is a sign-in page`() {
        fun url(value: String) = HostedApps.operation(Json.parseToJsonElement(FakeApps.operation("initiated", value)).jsonObject, "slack")!!.connectUrl
        assertEquals("https://portal.example.com/c", url("https://portal.example.com/c"))
        assertNull(url("intent://scan/#Intent;end"))
    }
}
