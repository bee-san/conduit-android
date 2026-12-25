package app.conduit.android.ui

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import app.conduit.android.data.AnimatedPictureTest.Companion.GifFrame
import app.conduit.android.data.AnimatedPictureTest.Companion.gif
import app.conduit.android.data.AnimatedPictureTest.Companion.png
import app.conduit.android.data.AnimatedPictureTest.Companion.solid
import app.conduit.android.data.AppStrings
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.BotRosterSnapshot
import java.io.ByteArrayInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Choose GIF or Video in Edit Bot (iOS `BotEditorSheet.useAnimation`). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h2400dp")
class BotEditorMovingPictureTest {
    @get:Rule val compose = createComposeRule()

    private var requestCode = -1
    private val registry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(code: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            requestCode = code
        }
    }
    private val moving = gif(1, 1, GifFrame(listOf(0)), GifFrame(listOf(1)))
    private val damaged = moving.copyOf(moving.size - 3)
    private val unusable = "That picture could not be used."

    @Before fun setUp() {
        AppStrings.resolver = null
        val connection = FakeConnection().apply {
            botRosterResult = BotRosterSnapshot(listOf(BotProfile("atlas", hasAvatar = true)))
            botAvatars["atlas"] = png(solid(Color.BLUE, 4))
        }
        val viewModel = BotsViewModel(connection)
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                MaterialTheme { BotEditorScreen(viewModel, connection, BotEditorTarget.Edit("atlas"), onClose = {}) }
            }
        }
        waitFor("Photo set")
    }

    /** Opens the picker and answers with [bytes], read once [ready]; null closes it without a pick. */
    private fun pick(bytes: ByteArray?, ready: CountDownLatch = CountDownLatch(0)) {
        compose.onNodeWithText("Choose GIF or Video").performClick()
        val uri = Uri.parse("content://pictures/one")
        shadowOf(RuntimeEnvironment.getApplication().contentResolver).registerInputStreamSupplier(uri) {
            ready.await(10, TimeUnit.SECONDS)
            ByteArrayInputStream(bytes ?: ByteArray(0))
        }
        compose.runOnIdle {
            if (bytes == null) registry.dispatchResult(requestCode, Activity.RESULT_CANCELED, null)
            else registry.dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(uri))
        }
    }

    private fun waitFor(text: String) =
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `a damaged file says so and keeps the stored picture, and closing the picker changes nothing`() {
        pick(damaged)
        waitFor(unusable)
        compose.onNodeWithText("Photo set").assertExists()

        pick(null)
        compose.onNodeWithText(unusable).assertExists()
        compose.onNodeWithText("Photo set").assertExists()
        compose.onNodeWithText("Save").assertIsEnabled()
    }

    @Test fun `Save waits while a picture is prepared, and a later failure keeps it`() {
        val ready = CountDownLatch(1)
        pick(moving, ready)
        compose.onNodeWithContentDescription("Preparing…", useUnmergedTree = true).assertExists()
        for (button in listOf("Save", "Choose Photo", "Choose GIF or Video", "Remove Photo")) {
            compose.onNodeWithText(button).assertIsNotEnabled()
        }
        ready.countDown()
        waitFor("New photo chosen")
        compose.onNodeWithText("Save").assertIsEnabled()

        pick(damaged)
        waitFor(unusable)
        compose.onNodeWithText("New photo chosen").assertExists()
    }
}
