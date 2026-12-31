package app.conduit.android.ui

import android.Manifest
import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import app.conduit.android.data.PermissionAccessScreen
import app.conduit.android.data.PermissionCatalog
import app.conduit.android.data.PermissionGroup
import app.conduit.android.data.PermissionPrompt
import app.conduit.android.data.PermissionRow
import app.conduit.android.data.PermissionRule
import app.conduit.android.data.PermissionSnapshot
import app.conduit.android.data.PermissionState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp")
class PermissionsSettingsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private class FakeProbe(private val snapshot: PermissionSnapshot) : PermissionProbe {
        override suspend fun snapshot() = snapshot
    }

    @Test
    fun `rows show granted and refused things in plain words and open their own screen`() {
        val probe = FakeProbe(
            PermissionSnapshot(
                granted = setOf(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.ACCESS_FINE_LOCATION),
                access = mapOf(PermissionAccessScreen.OVERLAY to true),
                healthAllowed = true,
            ),
        )
        compose.setContent { ConduitTheme { PermissionsSettingsScreen(onBack = {}, onOpenHealth = {}, probe = probe) } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Allowed").fetchSemanticsNodes().isNotEmpty() }

        // Camera, Notifications, Location and Health are allowed; the microphone, contacts and calendar are not.
        compose.onAllNodesWithText("Allowed").assertCountEquals(4)
        compose.onAllNodesWithText("Only while the app is open").assertCountEquals(1)
        compose.onAllNodesWithText("Not allowed").assertCountEquals(3)

        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Show over other apps"))
        compose.onNodeWithText("Show over other apps").assertIsDisplayed()
        compose.onNodeWithText("Install updates").assertExists()
    }

    @Test
    fun `an allowed row has no button and a refused one asks Android`() {
        var asked: List<String>? = null
        compose.setContent {
            ConduitTheme {
                Column {
                    PermissionRowItem(
                        row = PermissionCatalog.rows(35).first { it.id == PermissionCatalog.CAMERA },
                        state = PermissionState.NOT_ALLOWED,
                        prompt = PermissionPrompt.Ask(listOf(Manifest.permission.CAMERA)),
                        onAsk = { asked = it },
                        onOpenAccess = {},
                        onOpenHealth = {},
                    )
                    PermissionRowItem(
                        row = PermissionCatalog.rows(35).first { it.id == PermissionCatalog.MICROPHONE },
                        state = PermissionState.ALLOWED,
                        prompt = null,
                        onAsk = {},
                        onOpenAccess = {},
                        onOpenHealth = {},
                    )
                }
            }
        }
        compose.onAllNodesWithText("Allow").assertCountEquals(1)
        compose.onNodeWithText("Allow").performClick()
        assertEquals(listOf(Manifest.permission.CAMERA), asked)
        compose.onAllNodesWithText("Open phone settings").assertCountEquals(0)
    }

    @Test
    fun `a refusal Android will not repeat says so and opens this app's settings`() {
        var opened: PermissionAccessScreen? = null
        compose.setContent {
            ConduitTheme {
                PermissionRowItem(
                    row = PermissionCatalog.rows(35).first { it.id == PermissionCatalog.MICROPHONE },
                    state = PermissionState.WONT_ASK,
                    prompt = PermissionPrompt.Open(PermissionAccessScreen.APP_SETTINGS),
                    onAsk = {},
                    onOpenAccess = { opened = it },
                    onOpenHealth = {},
                )
            }
        }
        compose.onNodeWithText("Not allowed").assertIsDisplayed()
        compose.onNodeWithText("Android won't ask again. Turn it on in this phone's settings.").assertIsDisplayed()
        compose.onNodeWithText("Open phone settings").performClick()
        assertEquals(PermissionAccessScreen.APP_SETTINGS, opened)
    }

    @Test
    fun `special access rows show their state and open phone settings`() {
        var opened: PermissionAccessScreen? = null
        compose.setContent {
            ConduitTheme {
                Column {
                    PermissionRowItem(
                        row = PermissionCatalog.rows(35).first { it.id == PermissionCatalog.CALLS },
                        state = PermissionState.NOT_ALLOWED,
                        prompt = PermissionPrompt.Open(PermissionAccessScreen.FULL_SCREEN_INTENT),
                        onAsk = {},
                        onOpenAccess = { opened = it },
                        onOpenHealth = {},
                    )
                    PermissionRowItem(
                        row = PermissionCatalog.rows(35).first { it.id == PermissionCatalog.OVERLAY },
                        state = PermissionState.ALLOWED,
                        prompt = null,
                        onAsk = {},
                        onOpenAccess = {},
                        onOpenHealth = {},
                    )
                    PermissionRowItem(
                        row = PermissionCatalog.rows(35).first { it.id == PermissionCatalog.HEALTH },
                        state = PermissionState.NOT_ALLOWED,
                        prompt = PermissionPrompt.Health,
                        onAsk = {},
                        onOpenAccess = {},
                        onOpenHealth = { opened = PermissionAccessScreen.APP_SETTINGS },
                    )
                }
            }
        }
        compose.onAllNodesWithText("Allowed").assertCountEquals(1)
        compose.onAllNodesWithText("Not allowed").assertCountEquals(2)
        compose.onAllNodesWithText("Open phone settings").assertCountEquals(1)
        compose.onNodeWithText("Open phone settings").performClick()
        assertEquals(PermissionAccessScreen.FULL_SCREEN_INTENT, opened)

        compose.onNodeWithText("Open Health settings").performClick()
        assertEquals(PermissionAccessScreen.APP_SETTINGS, opened)
    }

    @Test
    fun `a permission only a computer can grant shows its command and says it cannot be checked`() {
        val command = "adb shell appops set app.conduit.android GET_USAGE_STATS allow"
        compose.setContent {
            ConduitTheme {
                PermissionRowItem(
                    row = PermissionRow(
                        "usage", PermissionGroup.COMPUTER, "Usage access", "Let Hermes see which apps you use.",
                        PermissionRule.FromComputer(listOf(command), checkCommand = "adb shell appops get app.conduit.android GET_USAGE_STATS"),
                    ),
                    state = PermissionState.NOT_CHECKABLE,
                    prompt = null,
                    onAsk = {},
                    onOpenAccess = {},
                    onOpenHealth = {},
                )
            }
        }
        compose.onNodeWithText("Can't be checked on this phone").assertIsDisplayed()
        compose.onNodeWithText("Usage access").assertIsDisplayed()
        compose.onNodeWithText(command).assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Copy Command").assertCountEquals(2)
        compose.onAllNodesWithText("Allow").assertCountEquals(0)
        compose.onAllNodesWithText("Open phone settings").assertCountEquals(0)
    }
}
