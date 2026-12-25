package app.conduit.android.ui

import app.conduit.android.data.FakeApps
import app.conduit.android.net.RpcSocketClosedException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HostedAppsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val hermes = FakeApps()
    private val page = "https://portal.example.com/c/1"

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        hermes.answers["connectors.connect"] = { FakeApps.operation("initiated", page) }
        hermes.answers["connectors.operation.status"] = { FakeApps.operation("initiated", page, account = "new") }
        slackAccount("pending")
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun test(body: suspend TestScope.(HostedAppsViewModel) -> Unit) = runTest(dispatcher) {
        val signIns = CoroutineScope(dispatcher)
        val model = HostedAppsViewModel(hermes.api, signIns, now = { currentTime })
        model.reload()
        advanceUntilIdle()
        try {
            body(model)
        } finally {
            // One still asking Hermes would keep the test clock busy for good.
            signIns.cancel()
        }
    }

    /** Hermes lists the account a Slack sign-in made, beside Gmail's; the page has read only Gmail's until it asks again. */
    private fun slackAccount(status: String) {
        val gmail = FakeApps.account("a1", alias = "work")
        val slack = FakeApps.account("new", app = "slack", status = status)
        hermes.answers["connectors.accounts"] = { if (hermes.asked("connectors.connect").isEmpty()) """{"accounts":[$gmail]}""" else """{"accounts":[$gmail,$slack]}""" }
    }

    private fun slackConnected() = slackAccount("active")

    private fun TestScope.wait(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun `a sign-in opens its page once and ends when Hermes has the account`() = test { model ->
        model.signIn("slack")
        runCurrent()
        assertEquals(page, model.state.value.page)
        model.pageOpened(true)
        wait(4_100)
        assertEquals("slack", model.state.value.signingIn)
        assertNull(model.state.value.page)
        hermes.answers["connectors.operation.status"] = { FakeApps.operation("connected", account = "new", settled = true) }
        slackConnected()
        advanceUntilIdle()
        assertNull(model.state.value.signingIn)
        assertEquals("Connected. Hermes can use it in new chats.", model.state.value.notes["slack"])
        assertTrue(model.state.value.snapshot!!.app("slack").connected)
        // Nothing to give up.
        assertTrue(hermes.asked("connection.respond").isEmpty())
        assertTrue(hermes.asked("connectors.accounts.remove").isEmpty())
    }

    @Test
    fun `leaving gives the sign-in up with the account it started`() = test { model ->
        model.signIn("slack")
        wait(2_100)
        model.stopSignIn()
        advanceUntilIdle()
        assertNull(model.state.value.signingIn)
        assertEquals(
            """[{"owner":{"type":"account"},"op_id":"op1","result":{"targets":[],"settled_by":"continue"}}]""",
            hermes.asked("connection.respond").toString(),
        )
        assertEquals("""[{"connection_id":"new"}]""", hermes.asked("connectors.accounts.remove").toString())
    }

    @Test
    fun `giving up never removes the account being signed in again, nor one that just finished`() = test { model ->
        hermes.answers["connectors.connect"] = { FakeApps.operation("initiated", page, account = "a1", app = "gmail") }
        hermes.answers["connectors.operation.status"] = { FakeApps.operation("initiated", page, account = "a1", app = "gmail") }
        model.signIn("gmail", repairing = "a1")
        wait(2_100)
        model.stopSignIn()
        advanceUntilIdle()
        hermes.answers["connectors.connect"] = { FakeApps.operation("initiated", page, account = "new") }
        hermes.answers["connectors.operation.status"] = { FakeApps.operation("initiated", page, account = "new") }
        model.signIn("slack")
        wait(2_100)
        slackConnected()
        model.stopSignIn()
        advanceUntilIdle()
        assertEquals(2, hermes.asked("connection.respond").size)
        assertTrue(hermes.asked("connectors.accounts.remove").isEmpty())
    }

    @Test
    fun `a new try waits until the last one was given up`() = test { model ->
        model.signIn("slack")
        wait(2_100)
        model.stopSignIn()
        model.signIn("slack")
        runCurrent()
        val order = hermes.calls.map { it.first }.filter { it in setOf("connectors.connect", "connection.respond", "connectors.accounts.remove") }
        assertEquals(listOf("connectors.connect", "connection.respond", "connectors.accounts.remove", "connectors.connect"), order)
    }

    @Test
    fun `closing the browser has Hermes look at once, and ends the wait soon after`() = test { model ->
        model.signIn("slack")
        runCurrent()
        model.pageOpened(true)
        model.setVisible(false)
        wait(60_000)
        assertEquals("slack", model.state.value.signingIn)
        assertTrue(hermes.asked("connectors.operation.wake").isEmpty())
        model.setVisible(true)
        advanceUntilIdle()
        assertEquals(1, hermes.asked("connectors.operation.wake").size)
        assertEquals("The sign-in wasn't finished.", model.state.value.notes["slack"])
        assertEquals(1, hermes.asked("connectors.accounts.remove").size)
    }

    @Test
    fun `a sign-in Hermes already forgot is settled by the accounts`() = test { model ->
        model.signIn("slack")
        wait(100)
        hermes.answers["connectors.operation.status"] = { throw FakeApps.refusal("UNKNOWN_OPERATION", code = 4004) }
        slackConnected()
        advanceUntilIdle()
        assertEquals("Connected. Hermes can use it in new chats.", model.state.value.notes["slack"])
        assertTrue(hermes.asked("connection.respond").isEmpty())
    }

    @Test
    fun `a connection dropped behind the browser doesn't end the sign-in`() = test { model ->
        model.signIn("slack")
        runCurrent()
        model.pageOpened(true)
        model.setVisible(false)
        hermes.answers["connectors.operation.status"] = { throw RpcSocketClosedException("closed") }
        wait(500_000)
        assertEquals("slack", model.state.value.signingIn)
        hermes.answers["connectors.operation.status"] = { FakeApps.operation("connected", account = "new", settled = true) }
        slackConnected()
        model.setVisible(true)
        advanceUntilIdle()
        assertEquals("Connected. Hermes can use it in new chats.", model.state.value.notes["slack"])
    }

    @Test
    fun `without a browser the sign-in stops and says why`() = test { model ->
        model.signIn("slack")
        runCurrent()
        model.pageOpened(false)
        advanceUntilIdle()
        assertNull(model.state.value.signingIn)
        assertEquals("No browser is available to sign in with.", model.state.value.notes["slack"])
        assertEquals(1, hermes.asked("connection.respond").size)
    }

    @Test
    fun `a read begun before a switch doesn't bring the old rules back`() = test { model ->
        val old = CompletableDeferred<Unit>()
        hermes.hold = { method -> if (method == "connectors.accounts") old.await() }
        model.reload()
        runCurrent()
        model.setDisabledTools("gmail", setOf("GMAIL_SEND"))
        hermes.answers["connectors.policy.get"] = { FakeApps.policy(member = """"mode":"unrestricted","tools":{"gmail":["GMAIL_SEND"]}""") }
        advanceUntilIdle()
        assertEquals(listOf("GMAIL_SEND"), model.state.value.snapshot!!.app("gmail").disabledTools)
        old.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("GMAIL_SEND"), model.state.value.snapshot!!.app("gmail").disabledTools)
        assertFalse(model.state.value.loading)
    }

    @Test
    fun `a chat's sign-in for several apps is read for the app asked for`() = test { model ->
        val gmail = """{"name":"gmail","state":"initiated","connect_url":"https://portal.example.com/gmail","connection_id":"g1"},"""
        hermes.answers["connectors.connect"] = { FakeApps.operation("initiated", page, account = "new", others = gmail) }
        hermes.answers["connectors.operation.status"] = { FakeApps.operation("initiated", page, account = "new", others = gmail) }
        model.signIn("slack")
        runCurrent()
        assertEquals(page, model.state.value.page)
        model.stopSignIn()
        advanceUntilIdle()
        assertEquals("""[{"connection_id":"new"}]""", hermes.asked("connectors.accounts.remove").toString())
    }

    @Test
    fun `a stopped sign-in that fails late leaves the next one alone`() = test { model ->
        val slow = CompletableDeferred<Unit>()
        hermes.hold = { method -> if (method == "connectors.connect" && hermes.asked(method).size == 1) slow.await() }
        hermes.answers["connectors.connect"] = { params ->
            if ("slack" in params.toString()) throw FakeApps.refusal("CONNECTOR_REQUEST_FAILED")
            FakeApps.operation("initiated", page, app = "gmail")
        }
        hermes.answers["connectors.operation.status"] = { FakeApps.operation("initiated", page, app = "gmail") }
        model.signIn("slack")
        runCurrent()
        model.stopSignIn()
        model.signIn("gmail", alias = "home")
        runCurrent()
        slow.complete(Unit)
        wait(2_100)
        assertEquals("gmail", model.state.value.signingIn)
        assertEquals(page, model.state.value.page)
    }

    @Test
    fun `a try stopped while it waits for the last one never starts`() = test { model ->
        model.signIn("slack")
        wait(2_100)
        repeat(2) {
            model.stopSignIn()
            model.signIn("slack")
        }
        model.stopSignIn()
        advanceUntilIdle()
        assertEquals(1, hermes.asked("connectors.connect").size)
    }

    @Test
    fun `leaving during the last read still shows the new account`() = test { model ->
        model.signIn("slack")
        runCurrent()
        val slow = CompletableDeferred<Unit>()
        hermes.hold = { method -> if (method == "connectors.list") slow.await() }
        hermes.answers["connectors.operation.status"] = { FakeApps.operation("connected", account = "new", settled = true) }
        slackConnected()
        wait(2_100)
        model.stopSignIn()
        slow.complete(Unit)
        advanceUntilIdle()
        assertTrue(model.state.value.snapshot!!.app("slack").connected)
        assertFalse(model.state.value.loading)
    }

    @Test
    fun `a connection that drops while giving up still takes the started account away`() = test { model ->
        model.signIn("slack")
        wait(2_100)
        var dropped = false
        hermes.answers["connectors.accounts.remove"] = {
            if (!dropped) {
                dropped = true
                throw RpcSocketClosedException("closed")
            }
            "{}"
        }
        // Hermes forgets a sign-in it was told to stop.
        hermes.answers["connection.respond"] = {
            hermes.answers["connectors.operation.status"] = { throw FakeApps.refusal("UNKNOWN_OPERATION", code = 4004) }
            "{}"
        }
        model.stopSignIn()
        advanceUntilIdle()
        assertEquals(2, hermes.asked("connectors.accounts.remove").size)
    }

    @Test
    fun `a connection lost after the browser closed doesn't use up the last wait`() = test { model ->
        model.signIn("slack")
        runCurrent()
        model.pageOpened(true)
        model.setVisible(false)
        hermes.answers["connectors.operation.status"] = { throw RpcSocketClosedException("closed") }
        model.setVisible(true)
        wait(30_000)
        assertEquals("slack", model.state.value.signingIn)
        hermes.answers["connectors.operation.status"] = { FakeApps.operation("connected", account = "new", settled = true) }
        slackConnected()
        advanceUntilIdle()
        assertEquals("Connected. Hermes can use it in new chats.", model.state.value.notes["slack"])
    }

    @Test
    fun `a new name isn't undone by a read begun before it`() = test { model ->
        val old = CompletableDeferred<Unit>()
        hermes.hold = { method -> if (method == "connectors.policy.get" && !old.isCompleted) old.await() }
        model.reload()
        runCurrent()
        val renamed = FakeApps.account("a1", alias = "home")
        hermes.answers["connectors.accounts.rename"] = { renamed }
        hermes.answers["connectors.accounts"] = { """{"accounts":[$renamed]}""" }
        assertNull(model.rename(model.state.value.snapshot!!.accounts.single(), "home"))
        old.complete(Unit)
        advanceUntilIdle()
        assertEquals("home", model.state.value.snapshot!!.accounts.single().name)
    }

    @Test
    fun `a switch changed somewhere else first is read again`() = test { model ->
        hermes.answers["connectors.policy.set"] = { throw FakeApps.refusal("POLICY_CONFLICT") }
        hermes.answers["connectors.policy.get"] = { FakeApps.policy(member = """"mode":"unrestricted","tools":{"gmail":["GMAIL_READ"]}""") }
        model.setDisabledTools("gmail", setOf("GMAIL_SEND"))
        assertEquals(setOf("GMAIL_SEND"), model.state.value.switchedOff)
        advanceUntilIdle()
        assertNull(model.state.value.switchedOff)
        assertEquals(listOf("GMAIL_READ"), model.state.value.snapshot!!.app("gmail").disabledTools)
        assertTrue(model.state.value.notes.getValue("gmail").startsWith("The switches changed somewhere else."))
    }
}
