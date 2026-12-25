package app.conduit.android.ui

import android.app.Application
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import app.conduit.android.data.InMemoryRegistryStorage
import app.conduit.android.net.CustomHeader
import app.conduit.android.net.CustomHeaderStore
import app.conduit.android.net.SocketState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The Extra headers editor and the two places that open it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h640dp")
class CustomHeadersUiTest {
    @get:Rule val compose = createComposeRule()

    private val server = "https://hermes.example"
    private val saved get() = CustomHeaderStore.shared.headers(server)
    private var closed = false

    @Before @After fun reset() {
        CustomHeaderStore.shared = CustomHeaderStore { InMemoryRegistryStorage() }.apply { load() }
    }

    /** A store with one saved header whose file is opened by whoever asks first, on [openedOn], and only after [release]. */
    private inner class SlowStore {
        val release = CountDownLatch(1)
        @Volatile var openedOn: Thread? = null

        init {
            val file = InMemoryRegistryStorage()
            CustomHeaderStore { file }.setHeaders(server, listOf(CustomHeader("X-Saved", "1")))
            CustomHeaderStore.shared = CustomHeaderStore {
                openedOn = Thread.currentThread()
                // Never holds up the main thread, so that a wrong one fails the test and doesn't hang it.
                if (openedOn != Looper.getMainLooper().thread) release.await(5, TimeUnit.SECONDS)
                file
            }
        }

        fun assertOpensOffTheMainThread() {
            compose.waitUntil(5_000) { openedOn != null }
            assertNotEquals(Looper.getMainLooper().thread, openedOn)
        }
    }

    private fun editor(serverUrl: String = server) = compose.setContent {
        ConduitTheme { CustomHeadersScreen(serverUrl, onClose = { closed = true }) }
    }

    private fun type(field: String, text: String) =
        compose.onNode(hasSetTextAction() and hasText(field)).performScrollTo().performTextReplacement(text)

    /** What the field draws, dots included. */
    private fun shown(field: String) = compose.onNode(hasSetTextAction() and hasText(field))
        .fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun tap(label: String) = compose.onNodeWithText(label).performScrollTo().performClick()

    @Test
    fun `a typed header is saved for the server and its value stays hidden until shown`() {
        editor()
        tap("Add header")
        type("Header 1 name", " X-Pangolin-Key ")
        type("Header 1 value", "hunter2")

        assertEquals("•••••••", shown("Header 1 value"))
        compose.onNodeWithContentDescription("Show value").performScrollTo().performClick()
        assertEquals("hunter2", shown("Header 1 value"))

        tap("Save")
        assertTrue(closed)
        assertEquals(listOf(CustomHeader("X-Pangolin-Key", "hunter2")), CustomHeaderStore.shared.sendable(server))
    }

    @Test
    fun `a header that can't be sent says why and blocks Save`() {
        editor()
        tap("Add header")
        compose.onNodeWithText("Save").performScrollTo().assertIsEnabled()

        type("Header 1 value", "v")
        compose.onNodeWithText("Enter a header name.").assertExists()
        type("Header 1 name", "X Key")
        compose.onNodeWithText("This isn’t a valid header name. Use letters, digits, and dashes.").assertExists()
        type("Header 1 name", "Cookie")
        compose.onNodeWithText("Conduit manages this header itself, so it can't be set here.").assertExists()
        compose.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()

        type("Header 1 name", "X-Key")
        tap("Add header")
        type("Header 2 name", "x-key")
        compose.onAllNodesWithText("This header is already in the list.").assertCountEquals(2)
        compose.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()

        // Removing the first row leaves what was typed in the second.
        tap("Remove header 1")
        compose.onAllNodesWithText("This header is already in the list.").assertCountEquals(0)
        tap("Save")
        assertEquals(listOf(CustomHeader("x-key", "")), saved)
    }

    @Test
    fun `an Authorization header explains itself without blocking Save`() {
        editor()
        tap("Add header")
        type("Header 1 name", "authorization")
        type("Header 1 value", "Basic cHJveHk=")

        compose.onNodeWithText("A sign-in through the system browser", substring = true).assertExists()
        compose.onNodeWithText("Save").performScrollTo().assertIsEnabled()
    }

    @Test
    fun `a cleartext address can't have headers`() {
        editor("http://192.168.1.20:9119")

        compose.onNodeWithText("Extra headers are only sent over HTTPS. Enter an https:// server address first.").assertIsDisplayed()
        compose.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun `Settings lists the headers without their values and opens the editor`() {
        CustomHeaderStore.shared.setHeaders(server, listOf(CustomHeader("X-Pangolin-Key", "hunter2")))
        compose.setContent {
            ConduitTheme { ConnectionSettingsScreen(server, SocketState.Open, onReconnect = {}, onSignOut = {}, onBack = {}) }
        }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Edit headers"))
        compose.onNodeWithText("X-Pangolin-Key").assertExists()
        compose.onAllNodesWithText("hunter2", substring = true).assertCountEquals(0)

        compose.onNodeWithText("Edit headers").performClick()
        tap("Remove header 1")
        tap("Save")

        assertEquals(emptyList<CustomHeader>(), saved)
        compose.onNodeWithText("Add headers").assertIsDisplayed()
    }

    @Test
    fun `the editor opens the file off the main thread and can't save before it has the headers`() {
        val store = SlowStore()
        editor()
        store.assertOpensOffTheMainThread()
        compose.onNodeWithText("Save").assertDoesNotExist()

        store.release.countDown()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("X-Saved").fetchSemanticsNodes().isNotEmpty() }
        tap("Save")
        assertEquals(listOf(CustomHeader("X-Saved", "1")), saved)
    }

    @Test
    fun `Settings opens the file off the main thread`() {
        val store = SlowStore()
        compose.setContent {
            ConduitTheme { ConnectionSettingsScreen(server, SocketState.Open, onReconnect = {}, onSignOut = {}, onBack = {}) }
        }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Extra headers"))
        store.assertOpensOffTheMainThread()

        store.release.countDown()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("X-Saved").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `sign-in opens the file off the main thread`() {
        val store = SlowStore()
        val viewModel = SignInViewModel(FakeConnection(), SignInViewModelTest.FakeAuthSource())
        viewModel.onUrlChange(server)
        compose.setContent { ConduitTheme { SignInScreen(viewModel, onSignedIn = {}) } }
        store.assertOpensOffTheMainThread()

        store.release.countDown()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("1").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `sign-in offers them for the typed address and counts them`() {
        val viewModel = SignInViewModel(FakeConnection(), SignInViewModelTest.FakeAuthSource())
        compose.setContent { ConduitTheme { SignInScreen(viewModel, onSignedIn = {}) } }
        compose.onNodeWithText("Extra headers").performScrollTo().assertIsNotEnabled()

        CustomHeaderStore.shared.setHeaders(server, listOf(CustomHeader("X-One", "1"), CustomHeader("X-Two", "2")))
        compose.runOnIdle { viewModel.onUrlChange("hermes.example") }

        compose.onNodeWithText("2").assertExists()
        tap("Extra headers")
        compose.onNodeWithText("X-One").assertExists()
    }
}
