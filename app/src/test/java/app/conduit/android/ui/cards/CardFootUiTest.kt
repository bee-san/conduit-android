package app.conduit.android.ui.cards

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.conduit.android.ConduitApp
import app.conduit.android.proto.CardBoard
import app.conduit.android.proto.Cards
import app.conduit.android.proto.ChatMessage
import app.conduit.android.proto.Role
import app.conduit.android.proto.ToolStep
import app.conduit.android.ui.MessageItem
import app.conduit.android.voice.ReadAloudController
import app.conduit.android.voice.VoicePrefs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A reply reads Read Aloud off the app. Attached without onCreate, as MiniAppAskTest does. */
internal fun replyContext(host: Context): Context {
    val base: Context = RuntimeEnvironment.getApplication()
    val app = ConduitApp()
    ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
        .apply { isAccessible = true }.invoke(app, base)
    ConduitApp::class.java.getDeclaredField("readAloud").apply { isAccessible = true }
        .set(app, ReadAloudController(base, VoicePrefs(base)) { null })
    return object : ContextWrapper(host) {
        override fun getApplicationContext(): Context = app
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h640dp")
class CardFootUiTest {
    @get:Rule val composeRule = createComposeRule()

    private val sent = mutableListOf<String>()
    private val edited = mutableListOf<String>()
    private val taps = mutableListOf<JsonObject>()
    private val empty = mutableStateOf(true)
    private val free = mutableStateOf(true)

    private fun actions() = CardActions(
        composerEmpty = empty.value,
        canSend = free.value,
        tap = { body, message -> taps.add(body).also { sent.add(message) } },
        send = { sent.add(it) },
        edit = { edited.add(it) },
    )

    private fun board(cards: String, tabs: Boolean = false): CardBoard = Cards.boardFor(
        ToolStep("t", "conduit_show", null, """{"ok":true,"cards":[$cards]${if (tabs) ""","layout":"tabs"""" else ""}}""", true),
    )!!

    private val dayOut = """{"type":"timeline","title":"Day out","timeline":[{"label":"Today","stops":[{"text":"Gardens"}]}],
        "actions":[{"label":"Ask for another","action":"send","target":"Show me another option"},
        {"label":"Book tickets","action":"tap","id":"book","confirm":"Book two tickets?"}]}"""

    private fun show(board: CardBoard, context: Boolean = true) = composeRule.setContent {
        CompositionLocalProvider(LocalCardActions provides if (context) actions() else null) {
            CardBoardView(cards = board.cards, tabs = board.tabs, feet = board.feet)
        }
    }

    @Test fun `a card's buttons sit under it and send and tap`() {
        show(board(dayOut))
        composeRule.onNodeWithText("Ask for another").performClick()
        assertEquals(listOf("Show me another option"), sent)
        // A tap with a confirmation asks first, and Cancel sends nothing.
        composeRule.onNodeWithText("Book tickets").performClick()
        composeRule.onNodeWithText("Cancel").performClick()
        assertEquals(0, taps.size)
        composeRule.onNodeWithText("Book tickets").performClick()
        composeRule.onNodeWithText("Book two tickets?").assertExists()
        composeRule.onAllNodesWithText("Book tickets").onLast().performClick()
        composeRule.waitForIdle()
        assertEquals("timeline", taps.single().getValue("card").jsonObject.getValue("type").jsonPrimitive.content)
        assertEquals("Book tickets · Day out", sent.last())
        composeRule.onNodeWithText("Sent").assertExists()
    }

    /** Actions whose tap is still on its way until [answer] completes, running outside the row. */
    private fun slowActions(answer: CompletableDeferred<Unit>) = actions().copy(
        tap = { body, message ->
            taps.add(body)
            answer.await()
            sent.add(message)
        },
        scope = CoroutineScope(Dispatchers.Main.immediate),
    )

    @Test fun `a tap on its way still sends after its tab is left`() {
        val answer = CompletableDeferred<Unit>()
        fun card(name: String) = """{"type":"callout","title":"$name","callout":{"text":"Hi"},
            "actions":[{"label":"Book $name","action":"tap","id":"book"}]}"""
        val board = board("${card("Early")},${card("Late")}", tabs = true)
        composeRule.setContent {
            CompositionLocalProvider(LocalCardActions provides slowActions(answer)) {
                CardBoardView(cards = board.cards, tabs = board.tabs, feet = board.feet)
            }
        }
        composeRule.onNodeWithText("Book Early").performClick()
        composeRule.onNodeWithText("Late").performClick()
        composeRule.onNodeWithText("Book Early").assertDoesNotExist()
        answer.complete(Unit)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Early").performClick()
        assertEquals(1, taps.size)
        assertEquals(listOf("Book Early · Early"), sent)
        composeRule.onNodeWithText("Sent").assertExists()
    }

    @Test fun `a tap on a composed card still sends after the card leaves the screen`() {
        val answer = CompletableDeferred<Unit>()
        val board = board(
            """{"type":"composed","title":"Bagels","sections":[{"items":[
                {"kind":"button","label":"Order","action":"tap","id":"order"}]}]}""",
        )
        val onScreen = mutableStateOf(true)
        composeRule.setContent {
            CompositionLocalProvider(LocalCardActions provides slowActions(answer)) {
                if (onScreen.value) CardBoardView(cards = board.cards, tabs = board.tabs, feet = board.feet)
            }
        }
        composeRule.onNodeWithText("Order").performClick()
        onScreen.value = false
        composeRule.onNodeWithText("Order").assertDoesNotExist()
        answer.complete(Unit)
        composeRule.waitForIdle()
        onScreen.value = true
        assertEquals(1, taps.size)
        assertEquals(listOf("Order · Bagels"), sent)
        composeRule.onNodeWithText("Sent").assertExists()
    }

    @Test fun `send and tap wait for an empty composer`() {
        empty.value = false
        show(board(dayOut.replace("Day out", "Another day")))
        composeRule.onNodeWithText("Ask for another").assertIsNotEnabled()
        composeRule.onNodeWithText("Book tickets").assertIsNotEnabled()
    }

    @Test fun `with no chat around it a card only opens and copies`() {
        show(
            board(
                """{"type":"callout","callout":{"text":"Hi"},"actions":[
                {"label":"Website","action":"open","target":"https://example.org"},
                {"label":"Map","action":"open","target":"maps:?q=x"},
                {"label":"Ask","action":"send","target":"More"}]}""",
            ),
            context = false,
        )
        composeRule.onNodeWithText("Website").assertIsEnabled()
        composeRule.onNodeWithText("Map").assertDoesNotExist()
        composeRule.onNodeWithText("Ask").assertDoesNotExist()
    }

    @Test fun `tabs show the shown card's own buttons`() {
        fun card(name: String) =
            """{"type":"callout","title":"$name","callout":{"text":"Hi"},"actions":[{"label":"Copy $name","action":"copy","target":"x"}]}"""
        show(board("${card("One")},${card("Two")}", tabs = true))
        composeRule.onNodeWithText("Copy One").assertExists()
        composeRule.onNodeWithText("Two").performClick()
        composeRule.onNodeWithText("Copy Two").assertExists()
        composeRule.onNodeWithText("Copy One").assertDoesNotExist()
    }

    @Test fun `a follow-up sends on a tap and goes to the composer on a long press`() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalCardActions provides actions()) { BoardFollowUps(listOf("Show me more")) }
        }
        composeRule.mainClock.advanceTimeByFrame()
        // A finger already on its way sends nothing.
        composeRule.onNodeWithText("Show me more").performClick()
        assertEquals(emptyList<String>(), sent)
        composeRule.mainClock.advanceTimeBy(500)
        composeRule.onNodeWithText("Show me more").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals(listOf("Show me more"), sent)
        composeRule.mainClock.autoAdvance = true
        composeRule.onNodeWithText("Show me more").performTouchInput { longClick() }
        assertEquals(listOf("Show me more"), edited)
    }

    @Test fun `a reply draws its card's buttons, and follow-ups only when it is the one offering them`() {
        val tool = ToolStep(
            "t", "conduit_show", null,
            """{"ok":true,"next":["Show me more"],"cards":[{"type":"callout","callout":{"text":"Hi"},
            "actions":[{"label":"Website","action":"open","target":"https://example.org"}]}]}""",
            true,
        )
        val offers = mutableStateOf(false)
        composeRule.setContent {
            val host = LocalContext.current
            val reply = remember(host) { replyContext(host) }
            CompositionLocalProvider(LocalContext provides reply, LocalCardActions provides actions()) {
                MessageItem(ChatMessage("a", Role.Assistant, "", tools = listOf(tool)), showsFollowUps = offers.value)
            }
        }
        composeRule.onNodeWithText("Website").assertExists()
        composeRule.onNodeWithText("Show me more").assertDoesNotExist()
        offers.value = true
        composeRule.onNodeWithText("Show me more").assertExists()
    }

    @Test fun `follow-ups step aside while a send can't go or the composer holds something`() {
        composeRule.setContent {
            CompositionLocalProvider(LocalCardActions provides actions()) { BoardFollowUps(listOf("Show me more")) }
        }
        composeRule.onNodeWithText("Show me more").assertExists()
        free.value = false
        composeRule.onNodeWithText("Show me more").assertDoesNotExist()
        free.value = true
        empty.value = false
        composeRule.onNodeWithText("Show me more").assertDoesNotExist()
    }
}
