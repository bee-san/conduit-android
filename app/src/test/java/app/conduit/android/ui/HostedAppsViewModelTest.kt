package app.conduit.android.ui

import app.conduit.android.data.FakeApps
import app.conduit.android.net.RpcSocketClosedException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun test(body: suspend TestScope.(HostedAppsViewModel) -> Unit) = runTest(dispatcher) {
        val model = HostedAppsViewModel(hermes.api, CoroutineScope(dispatcher), now = { currentTime })
        model.reload()
        advanceUntilIdle()
        body(model)
    }

    private fun slackConnected() {
        hermes.answers["connectors.accounts"] = { """{"accounts":[${FakeApps.account("new", app = "slack")}]}""" }
    }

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
        hermes.answers["connectors.operation.status"] = { FakeApps.operation("initiated", page, account = "a1") }
        model.signIn("gmail", repairing = "a1")
        wait(2_100)
        model.stopSignIn()
        advanceUntilIdle()
        model.signIn("slack")
        wait(2_100)
        hermes.answers["connectors.operation.status"] = { FakeApps.operation("connected", account = "new", settled = true) }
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
        model.stopSignIn()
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
