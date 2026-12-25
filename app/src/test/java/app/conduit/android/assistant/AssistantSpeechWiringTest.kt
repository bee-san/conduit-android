package app.conduit.android.assistant

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import app.conduit.android.*
import app.conduit.android.data.AppStrings
import app.conduit.android.data.ChatIds
import app.conduit.android.ui.*
import app.conduit.android.ui.orbs.OrbClock
import app.conduit.android.voice.DictationEngine
import java.security.Provider
import java.security.Security
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSpeechRecognizer
import org.robolectric.util.ReflectionHelpers

/**
 * The real overlay with its real speaker: what the buttons do to a reply being read aloud.
 * A package name no other test shares gives it a sandbox of its own, as [ConduitApp] sets hooks in many objects.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ConduitApp::class, instrumentedPackages = ["app.conduit.android.assistantspeechtest"])
class AssistantSpeechWiringTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as ConduitApp
    private val connection = FakeConnection()

    @Before fun setUp() {
        AppStrings.resolver = null; LiquidOrbFramePolicy.isHeldStillForTests = true; OrbClock.isHeldStillForTests = true
        AssistantActivityTestHooks.reset()
        AssistantActivityTestHooks.keyguardLocked = false; AssistantActivityTestHooks.signedIn = true; AssistantActivityTestHooks.locked = false
        app.assistantPrefs.startWith = AssistantStart.Keyboard; app.assistantPrefs.speakTypedReplies = true
        app.voicePrefs.voiceMessageEngineChoice = DictationEngine.Android
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
    }

    @After fun tearDown() {
        val background = app.appScope.coroutineContext.job.apply { cancel() }
        rule.waitUntil(5_000) { pass(20); background.isCompleted } // Before the keystore goes.
        AssistantActivityTestHooks.reset()
        AppStrings.resolver = null; LiquidOrbFramePolicy.isHeldStillForTests = false; OrbClock.isHeldStillForTests = false
    }

    private fun pass(millis: Long) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis)); rule.waitForIdle() }
    private fun tap(label: String) { rule.onNodeWithContentDescription(label).performClick(); rule.waitForIdle() }

    /** Opens the keyboard view with a reply being read. The phone's voice never starts here, so the reply stays held. */
    private fun whileSpeaking(block: (ActivityController<AssistantActivity>, AssistantSpeech) -> Unit) {
        val controller = Robolectric.buildActivity(AssistantActivity::class.java, Intent(app, AssistantActivity::class.java).setAction(Intent.ACTION_ASSIST)).setup()
        try {
            val activity = controller.get()
            rule.waitUntil(5_000) { pass(20); activity.session != null }
            activity.session = AssistantSession(ChatViewModel(connection, ChatIds("live-7", "stored-7"), ioDispatcher = Dispatchers.Unconfined), "default")
            pass(1_500)
            val speech = activity.activeSpeech!!
            speech.speak("Water, a light rain jacket and something to eat.", useHermes = false, rate = 1f); rule.waitForIdle()
            rule.onNodeWithText("Speaking · Tap to pause").assertIsDisplayed()
            block(controller, speech)
        } finally { controller.pause().stop().destroy() }
    }

    private fun recognizer(): RecognitionListener = ReflectionHelpers.getField(
        ReflectionHelpers.callInstanceMethod(shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()), "getState"), "recognitionListener",
    )

    private fun talk(speech: AssistantSpeech) {
        tap("Talk"); pass(300); recognizer().onReadyForSpeech(Bundle()); pass(300)
        rule.onNodeWithText("Listening · Tap to resume reply").assertIsDisplayed(); assertEquals(AssistantSpeech.State.Paused, speech.state)
    }

    @Test fun `Talk holds the reply until new words are sent`() = whileSpeaking { _, speech ->
        tap("Voice"); pass(300)
        assertEquals(AssistantSpeech.State.Playing, speech.state); assertNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())

        talk(speech); tap("Stop listening")
        rule.onNodeWithText("Paused · Tap to resume").assertIsDisplayed(); assertEquals(AssistantSpeech.State.Paused, speech.state)

        talk(speech); tap("Resume reading response")
        rule.onNodeWithText("Speaking · Tap to pause").assertIsDisplayed(); assertEquals(AssistantSpeech.State.Playing, speech.state)

        talk(speech); pass(5_000); recognizer().onError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT); pass(1_000)
        rule.onNodeWithText("Paused · Tap to resume").assertIsDisplayed(); assertTrue(connection.sendCalls.isEmpty())

        talk(speech)
        recognizer().onResults(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("What about shoes")) }); pass(1_000)
        assertEquals(1, connection.sendCalls.size); assertFalse(speech.isHeld)
    }

    @Test fun `typing leaves the reply playing and Send ends it`() = whileSpeaking { _, speech ->
        rule.onNode(hasSetTextAction()).performTextInput("What about shoes?"); rule.waitForIdle()
        assertEquals(AssistantSpeech.State.Playing, speech.state)
        tap("Send"); pass(300)
        assertEquals(listOf("What about shoes?"), connection.sendCalls.map { it.second }); assertFalse(speech.isHeld)
    }

    @Test fun `closing the overlay ends the reply`() = whileSpeaking { _, speech ->
        tap("Close"); assertFalse(speech.isHeld)
    }

    @Test fun `leaving the overlay ends the reply`() = whileSpeaking { controller, speech ->
        controller.pause().stop(); pass(100); assertFalse(speech.isHeld)
        controller.start().resume()
    }

    companion object {
        @JvmStatic @BeforeClass fun addKeystore() {
            Security.addProvider(object : Provider("AndroidKeyStore", 1.0, "Keys in memory") {
                init { put("KeyStore.AndroidKeyStore", FakeKeyStoreSpi::class.java.name); put("KeyGenerator.AES", FakeAesSpi::class.java.name) }
            })
        }
        @JvmStatic @AfterClass fun removeKeystore() { Security.removeProvider("AndroidKeyStore") }
    }
}
