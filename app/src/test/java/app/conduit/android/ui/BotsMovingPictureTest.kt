package app.conduit.android.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.provider.Settings
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.conduit.android.data.AnimatedPictureTest.Companion.ApngFrame
import app.conduit.android.data.AnimatedPictureTest.Companion.apng
import app.conduit.android.data.AnimatedPictureTest.Companion.png
import app.conduit.android.data.AnimatedPictureTest.Companion.solid
import app.conduit.android.data.AppStrings
import app.conduit.android.data.BotWorkStore
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.BotRosterSnapshot
import app.conduit.android.ui.orbs.rememberDeviceMotionAllowed
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Where a bot's moving picture plays (iOS "Moving pictures"): the portrait and the overview, never a row. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h1200dp")
class BotsMovingPictureTest {
    @get:Rule val compose = createComposeRule()

    private val context get() = RuntimeEnvironment.getApplication()
    private val moving = apng(1, ApngFrame(solid(Color.RED, 1)), ApngFrame(solid(Color.GREEN, 1)))
    private val connection = FakeConnection().apply {
        botRosterResult = BotRosterSnapshot(listOf(BotProfile("atlas", hasAvatar = true)))
        botAvatars["atlas"] = moving
    }
    private lateinit var viewModel: BotsViewModel

    @Before fun setUp() {
        AppStrings.resolver = null
    }

    private fun show() {
        viewModel = BotsViewModel(connection)
        compose.setContent {
            MaterialTheme { BotsScreen(viewModel, onOpenChat = { _, _ -> }, connection = connection, botWorkStore = BOT_WORK) }
        }
        compose.waitUntil(5_000) { viewModel.state.value.pictures.isNotEmpty() }
    }

    private fun playing() = compose.onAllNodes(hasTestTag("movingPicture"), useUnmergedTree = true).fetchSemanticsNodes().size

    /** Time enough for a face that wrongly plays to show it. */
    private fun settle() {
        Thread.sleep(500)
        compose.waitForIdle()
    }

    @Test fun `a portrait plays`() {
        show()
        compose.waitUntil(5_000) { playing() == 1 }
    }

    @Test fun `nothing plays with animations off`() {
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        show()
        settle()
        assertEquals(0, playing())
    }

    @Test fun `a list row stays still`() {
        context.getSharedPreferences("conduit_device", Context.MODE_PRIVATE)
            .edit().putString("conduit.botsHome.layout", BotsLayout.List.name).commit()
        show()
        settle()
        assertEquals(0, playing())
    }

    @Test fun `the portrait stops under the open overview, whose header plays`() {
        show()
        compose.waitUntil(5_000) { playing() == 1 }
        // The cell names the bot by its label, which capitalizes the profile's name.
        compose.onNodeWithContentDescription("Open Atlas").performTouchInput { longClick() }
        compose.onNode(hasText("Work") and hasAnyAncestor(isPopup())).performClick()
        // Close is the overview's own button, and the sheet is a window apart from the portraits'.
        val inOverview = hasTestTag("movingPicture") and hasAnyAncestor(hasAnyDescendant(hasContentDescription("Close")))
        compose.waitUntil(5_000) { compose.onAllNodes(inOverview, useUnmergedTree = true).fetchSemanticsNodes().size == 1 }
        settle()
        assertEquals(1, playing())
    }

    @Test fun `animations turned off away from the app stop the motion on return`() {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        var allowed: Boolean? = null
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) { allowed = rememberDeviceMotionAllowed() }
        }
        compose.runOnIdle { assertEquals(true, allowed) }

        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        compose.runOnIdle { assertEquals(false, allowed) }
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.runOnIdle { assertEquals(false, allowed) }
    }

    @Test fun `a still after a moving picture leaves nothing over it`() {
        val still = png(solid(Color.BLUE, 4))
        val shown = mutableListOf<Any?>()
        runBlocking { withTimeout(5_000) { playFrames(still) { shown += it } } }
        assertEquals(listOf<Any?>(null), shown)

        var bytes by mutableStateOf(moving)
        compose.setContent { Box(Modifier.size(50.dp)) { BotPicture(solid(Color.BLUE, 4).asImageBitmap(), bytes, "Atlas") } }
        compose.waitUntil(5_000) { playing() == 1 }
        compose.runOnIdle { bytes = still }
        settle()
        assertEquals(0, playing())
    }

    @Test fun `the still never shows through a transparent frame`() {
        val clear = solid(Color.TRANSPARENT, 1)
        var bytes by mutableStateOf<ByteArray?>(null)
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            Box(Modifier.size(50.dp)) { BotPicture(solid(Color.BLUE, 4).asImageBitmap(), bytes, "Atlas") }
        }
        fun center() = compose.runOnIdle {
            val drawn = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(drawn))
            val middle = (25 * view.resources.displayMetrics.density).toInt()
            drawn.getPixel(middle, middle)
        }
        assertEquals(Color.BLUE, center())
        compose.runOnIdle { bytes = apng(1, ApngFrame(clear), ApngFrame(clear)) }
        compose.waitUntil(5_000) { playing() == 1 }
        assertNotEquals(Color.BLUE, center())
        compose.onNodeWithContentDescription("Atlas").assertExists()
    }

    @Test fun `only a moving picture's file is kept, and it goes with the picture`() {
        show()
        assertArrayEquals(moving, viewModel.state.value.moving["atlas"])

        connection.botAvatars["atlas"] = png(solid(Color.BLUE, 4))
        viewModel.reloadPicture("atlas")
        compose.waitUntil(5_000) { viewModel.state.value.moving.isEmpty() }
        assertEquals(setOf("atlas"), viewModel.state.value.pictures.keys)

        connection.botAvatars["atlas"] = moving
        viewModel.reloadPicture("atlas")
        compose.waitUntil(5_000) { viewModel.state.value.moving.isNotEmpty() }
        connection.botRosterResult = BotRosterSnapshot(listOf(BotProfile("atlas", hasAvatar = false)))
        viewModel.reload()
        compose.waitUntil(5_000) { viewModel.state.value.pictures.isEmpty() }
        assertEquals(emptySet<String>(), viewModel.state.value.moving.keys)
    }

    @Test fun `a damaged frame ends the loop on the still`() {
        val damaged = apng(1, ApngFrame(solid(Color.RED, 1)), ApngFrame(solid(Color.GREEN, 1), data = byteArrayOf(1, 2, 3)))
        val shown = mutableListOf<Boolean>()
        runBlocking { withTimeout(5_000) { playFrames(damaged) { shown += it != null } } }
        assertEquals(listOf(true, false), shown)
    }

    private companion object {
        val BOT_WORK = BotWorkStore()
    }
}
