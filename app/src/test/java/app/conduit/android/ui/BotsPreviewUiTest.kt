package app.conduit.android.ui

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import app.conduit.android.data.AppStrings
import app.conduit.android.data.BotLastReply
import app.conduit.android.proto.BotCanonicalSession
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.BotRosterSnapshot
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A bot's last message on Bots Home reads without its Markdown marks, in every layout. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h1200dp")
class BotsPreviewUiTest {
    @get:Rule val compose = createComposeRule()

    @Before fun setUp() {
        AppStrings.resolver = null
    }

    private fun bot(name: String) = BotProfile(
        name = name,
        canonicalSession = BotCanonicalSession(name, null, null, "$name ran `conduit_pulse_add` **twice**"),
    )

    private fun show(vararg names: String) {
        val connection = FakeConnection().apply { botRosterResult = BotRosterSnapshot(names.map(::bot)) }
        val viewModel = BotsViewModel(connection, lastReply = { id, _ -> BotLastReply("$id's own words", null) })
        compose.setContent { MaterialTheme { BotsScreen(viewModel, onOpenChat = { _, _ -> }, connection = connection) } }
    }

    private fun assertPlain(name: String) {
        compose.onNodeWithText("$name ran conduit_pulse_add twice", useUnmergedTree = true).assertExists()
    }

    @Test fun `one bot's last reply card`() {
        show("atlas")
        compose.onNodeWithContentDescription("Last reply: atlas's own words", useUnmergedTree = true).assertExists()
        // Not the roster's preview, which is the chat's newest message whoever wrote it.
        compose.onNodeWithText("atlas's own words", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("atlas ran conduit_pulse_add twice", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun `two bots side by side`() {
        show("atlas", "mira")
        assertPlain("atlas")
        assertPlain("mira")
    }

    @Test fun `list rows`() {
        RuntimeEnvironment.getApplication().getSharedPreferences("conduit_device", Context.MODE_PRIVATE)
            .edit().putString("conduit.botsHome.layout", BotsLayout.List.name).commit()
        show("atlas", "mira", "nova")
        assertPlain("nova")
    }
}
