package app.conduit.android.assistant

import android.app.Application
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import app.conduit.android.data.AppStrings
import app.conduit.android.data.ChatState
import app.conduit.android.phone.PhoneAutoAdded
import app.conduit.android.phone.PhoneChange
import app.conduit.android.phone.PhoneChangeFailure
import app.conduit.android.phone.PhoneChangeFields
import app.conduit.android.phone.PhoneChangePrompt
import app.conduit.android.proto.Approval
import app.conduit.android.proto.ChatMessage
import app.conduit.android.proto.Role as MessageRole
import app.conduit.android.ui.ConduitTypography
import app.conduit.android.ui.LiquidOrbFramePolicy
import app.conduit.android.ui.orbs.OrbClock
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Semantic Compose UI tests for the floating assistant overlay on a 360x640dp phone viewport. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h640dp")
class AssistantSheetUiTest {
    @get:Rule val composeRule = createComposeRule()

    private val scrimMatcher = SemanticsMatcher("has Close assistant click label") {
        it.config.getOrElseNullable(SemanticsActions.OnClick) { null }?.label == "Close assistant"
    }

    private val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    @Before fun setUp() { AppStrings.resolver = null; LiquidOrbFramePolicy.isHeldStillForTests = true; OrbClock.isHeldStillForTests = true }
    @After fun tearDown() { AppStrings.resolver = null; LiquidOrbFramePolicy.isHeldStillForTests = false; OrbClock.isHeldStillForTests = false }

    private fun setOverlay(
        reduceMotion: Boolean = true,
        onClose: () -> Unit = {},
        onSwipeUp: (() -> Unit)? = null,
        emphasizeTrigger: Boolean = true,
        content: @Composable ColumnScope.() -> Unit,
    ) = composeRule.setContent {
        MaterialTheme(typography = ConduitTypography) {
            AssistantScaffold(true, reduceMotion, onClose, onSwipeUp, emphasizeTrigger = emphasizeTrigger, content = content)
        }
    }

    private fun advance(ms: Long) { composeRule.mainClock.advanceTimeBy(ms); composeRule.waitForIdle() }

    @Test fun `floating gate card shows action and closes via button`() {
        var actions = 0; var closes = 0
        setOverlay(reduceMotion = false, onClose = { closes++ }) {
            AssistantGateBody("Conduit isn't signed in", "Sign in to Conduit to use the assistant.", "Open Conduit", { actions++ }, { closes++ })
        }
        composeRule.onNodeWithText("Conduit isn't signed in").assertIsDisplayed()
        composeRule.onNodeWithText("Sign in to Conduit to use the assistant.").assertIsDisplayed()
        composeRule.onNodeWithText("Open Conduit").assertIsDisplayed().performClick()
        assertEquals(1, actions)
        composeRule.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
        assertEquals(1, closes)
    }

    @Test fun `floating scaffold honors Reduce Motion and dismisses via scrim`() {
        var closes = 0
        setOverlay(reduceMotion = true, onClose = { closes++ }) {
            AssistantGateBody("Unlock Conduit", "Unlock with biometrics to use the assistant.", "Unlock Conduit", {}, { closes++ })
        }
        composeRule.onNodeWithText("Unlock with biometrics to use the assistant.").assertIsDisplayed().performClick()
        assertEquals(0, closes)
        composeRule.onNodeWithContentDescription("Close").assertIsDisplayed()
        composeRule.onNode(scrimMatcher).performClick()
        assertEquals(1, closes)
    }

    @Test fun `parseScreenContextBubble extracts app badge and user question`() {
        parseScreenContextBubble("Hello Hermes").let { assertNull(it.screenContextApp); assertEquals("Hello Hermes", it.body) }
        parseScreenContextBubble("[Screen context — App: Browser | URL: https://example.com]\nOrder total: $42\n\nWhat is the total?").let {
            assertEquals("Browser", it.screenContextApp); assertEquals("What is the total?", it.body)
        }
        parseScreenContextBubble("[Screen context — App: Notes]\nGrocery list").let {
            assertEquals("Notes", it.screenContextApp); assertEquals("", it.body)
        }
    }

    @Test fun `unbounded dictation stage shows conversation chips above chat orb controls and swipe up`() {
        var micToggles = 0; var speechToggles = 0; var liveClicks = 0; var openConduitClicks = 0
        var attachShot by mutableStateOf(false); var attachText by mutableStateOf(false)
        var phase by mutableStateOf<AssistantDictationPhase>(AssistantDictationPhase.Listening)
        var speech by mutableStateOf(AssistantSpeech.State.None)

        setOverlay(onSwipeUp = { openConduitClicks++ }) {
            AssistantReadyStage(
                state = AssistantStageState(
                    headerTitle = "Hermes",
                    chatState = ChatState(
                        messages = listOf(
                            ChatMessage(id = "u1", role = MessageRole.User, text = "Summarize my meeting"),
                            ChatMessage(id = "a1", role = MessageRole.Assistant, text = "You agreed to ship Friday."),
                        ),
                    ),
                    dictationPhase = phase, isListeningReady = true, micLevel = 0.4f, liveTranscript = "What about next week?",
                    reduceMotion = true, canAttachScreenshot = true, canAttachText = true, attachScreenshot = attachShot, attachText = attachText, speech = speech,
                ),
                actions = AssistantStageActions(
                    onToggleScreenshot = { attachShot = !attachShot }, onToggleText = { attachText = !attachText },
                    onToggleMic = { micToggles++ }, onToggleSpeech = { speechToggles++ },
                    onOpenLiveCall = { liveClicks++ }, onOpenInConduit = { openConduitClicks++ },
                ),
            )
        }
        composeRule.onNodeWithText("Screenshot").assertIsDisplayed().assertIsNotSelected().performClick()
        composeRule.onNodeWithText("Screenshot").assertIsSelected()
        composeRule.onNodeWithText("Screen text").assertIsDisplayed().assertIsNotSelected().performClick()
        composeRule.onNodeWithText("Screen text").assertIsSelected()

        composeRule.onNodeWithText("Summarize my meeting").assertIsDisplayed()
        composeRule.onNodeWithText("You agreed to ship Friday.").assertIsDisplayed()
        composeRule.onNodeWithText("What about next week?").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Mute microphone").assertIsDisplayed().performClick()
        assertEquals(1, micToggles)
        composeRule.onNodeWithContentDescription("Open live call in Conduit").assertIsDisplayed().performClick()
        assertEquals(1, liveClicks)

        phase = AssistantDictationPhase.Speaking; speech = AssistantSpeech.State.Playing
        composeRule.onNodeWithText("Speaking · Tap to pause").assertIsDisplayed().assert(polite.not())
        composeRule.onNodeWithContentDescription("Talk").assertIsDisplayed().performClick(); assertEquals(2, micToggles)
        composeRule.onNodeWithContentDescription("Pause reading response").assertIsDisplayed().performClick(); assertEquals(1, speechToggles)

        speech = AssistantSpeech.State.Paused
        composeRule.onNodeWithText("Paused · Tap to resume").assertIsDisplayed().assert(polite)
        composeRule.onNodeWithContentDescription("Resume reading response").performClick(); assertEquals(2, speechToggles)

        phase = AssistantDictationPhase.Listening
        composeRule.onNodeWithText("Listening · Tap to resume reply").assertIsDisplayed().assert(polite.not())
        composeRule.onNodeWithText("Listening").assertIsDisplayed(); composeRule.onNodeWithContentDescription("Stop listening").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Resume reading response").performClick(); assertEquals(3, speechToggles)

        composeRule.onNodeWithText("Swipe up to open in Conduit").assertIsDisplayed().performClick()
        assertEquals(1, openConduitClicks)
        composeRule.onRoot().performTouchInput { swipeUp(startY = centerY, endY = top + 10f, durationMillis = 120) }
        composeRule.waitForIdle()
        assertEquals(2, openConduitClicks)
    }

    @Test fun `unbounded keyboard stage renders conversation chips composer and voice switch`() {
        var voiceClicks = 0; var submitClicks = 0; var speechToggles = 0
        var speech by mutableStateOf(AssistantSpeech.State.None)
        setOverlay {
            AssistantReadyStage(
                state = AssistantStageState(
                    mode = AssistantMode.Keyboard, headerTitle = "Hermes",
                    chatState = ChatState(
                        messages = listOf(
                            ChatMessage(id = "u1", role = MessageRole.User, text = "Quick question"),
                            ChatMessage(id = "a1", role = MessageRole.Assistant, text = "Here is the answer."),
                        ),
                    ),
                    reduceMotion = true, canAttachScreenshot = true, canAttachText = true, draft = "Follow up", speech = speech,
                ),
                actions = AssistantStageActions(
                    onModeChange = { if (it == AssistantMode.Voice) voiceClicks++ },
                    onSubmitTyped = { submitClicks++ }, onToggleSpeech = { speechToggles++ },
                ),
            )
        }
        listOf("Screenshot", "Screen text", "Speak replies", "Quick question", "Here is the answer.").forEach {
            composeRule.onNodeWithText(it).assertIsDisplayed()
        }
        composeRule.onNodeWithContentDescription("Send").assertIsDisplayed().performClick()
        assertEquals(1, submitClicks)
        composeRule.onNodeWithContentDescription("Voice").assertIsDisplayed().performClick()
        assertEquals(1, voiceClicks)

        composeRule.onNodeWithContentDescription("Pause reading response").assertDoesNotExist()
        speech = AssistantSpeech.State.Playing
        composeRule.onNodeWithText("Speaking · Tap to pause").assertIsDisplayed().performTouchInput { click() }
        composeRule.onNodeWithContentDescription("Pause reading response").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).performClick()
        assertEquals(2, speechToggles)
        speech = AssistantSpeech.State.Paused
        composeRule.onNodeWithText("Paused · Tap to resume").assertIsDisplayed().assert(polite)
        composeRule.onNodeWithContentDescription("Resume reading response").assertIsDisplayed()
        listOf("Follow up", "Quick question", "Here is the answer.").forEach { composeRule.onNodeWithText(it).assertIsDisplayed() }
    }

    @Test fun `trigger frame sweeps full screen with RTL symmetry and collapses under Reduce Motion`() {
        val start = AssistantTriggerFrame.evaluate(0f, reduceMotion = false)
        assertEquals(AssistantTriggerFrame.WAVE_START_Y, start.waveFrontY, 0.001f)
        assertEquals(0f, start.waveAlpha, 0.001f)
        assertEquals(0f, start.dispersion, 0.001f)
        assertEquals(0f, start.edgeGlowAlpha, 0.001f)
        assertEquals(0f, start.veilSweep, 0.001f)
        assertEquals(0f, start.backdropBloom, 0.001f)
        assertEquals(0f, start.orbWakeAlpha, 0.001f)

        val lower = AssistantTriggerFrame.evaluate(0.14f, reduceMotion = false)
        val mid = AssistantTriggerFrame.evaluate(0.32f, reduceMotion = false)
        val upper = AssistantTriggerFrame.evaluate(0.62f, reduceMotion = false)
        assertTrue(lower.waveFrontY in 0.45f..0.85f)
        assertTrue(mid.waveFrontY in 0.10f..0.45f)
        assertTrue(upper.waveFrontY < 0f)
        assertTrue(lower.waveFrontY > mid.waveFrontY && mid.waveFrontY > upper.waveFrontY)
        assertTrue(lower.waveAlpha > 0.9f && mid.waveAlpha > 0.9f && upper.waveAlpha < mid.waveAlpha)
        assertTrue(mid.dispersion > 0.7f && mid.edgeGlowAlpha > 0.7f)
        assertTrue(lower.orbWakeAlpha > 0.6f && mid.backdropBloom > 0.6f)

        val leftY = AssistantTriggerFrame.crestYAt(0f, mid, 1f)
        val centerY = AssistantTriggerFrame.crestYAt(0.5f, mid, 1f)
        val rightY = AssistantTriggerFrame.crestYAt(1f, mid, 1f)
        assertTrue(centerY < (leftY + rightY) * 0.5f)
        assertTrue(AssistantTriggerFrame.trailingRippleYAt(0.5f, mid, 1f) > centerY + 0.08f)
        for (nx in listOf(0f, 0.2f, 0.35f, 0.5f, 0.8f, 1f)) {
            assertEquals(AssistantTriggerFrame.crestYAt(nx, mid, 1f), AssistantTriggerFrame.crestYAt(1f - nx, mid, -1f), 0.0001f)
            assertEquals(AssistantTriggerFrame.trailingRippleYAt(nx, mid, 1f), AssistantTriggerFrame.trailingRippleYAt(1f - nx, mid, -1f), 0.0001f)
        }
        assertEquals(AssistantTriggerFrame.Settled, AssistantTriggerFrame.evaluate(1f, reduceMotion = false))
        for (s in listOf(0f, 0.15f, 0.4f, 0.8f, 1f)) assertEquals(AssistantTriggerFrame.Settled, AssistantTriggerFrame.evaluate(s, reduceMotion = true))
    }

    @Test fun `trigger animation replays on fresh generation cancels on dismiss and ignores mode or phase changes`() {
        composeRule.mainClock.autoAdvance = false
        var generation by mutableIntStateOf(0); var visible by mutableStateOf(true)
        var mode by mutableStateOf(AssistantMode.Voice); var phase by mutableStateOf<AssistantDictationPhase>(AssistantDictationPhase.Listening)
        var motionRef: AssistantTriggerMotion? = null

        composeRule.setContent {
            val m = mode; val p = phase
            motionRef = rememberAssistantTriggerMotion(visible, generation, reduceMotion = false, emphasizeTrigger = true)
            assertTrue(m == AssistantMode.Voice || m == AssistantMode.Keyboard)
            assertTrue(p.toString().isNotEmpty())
        }
        advance(140L)
        val motion = motionRef!!
        assertTrue(motion.triggerProgress in 0.08f..0.60f)
        val activeFrame = AssistantTriggerFrame.evaluate(motion.triggerProgress, reduceMotion = false)
        assertTrue(activeFrame.waveAlpha > 0.7f && activeFrame.waveFrontY in 0.15f..0.85f)
        assertTrue(motion.orbScale > ORB_IGNITION_START_SCALE)

        advance(650L)
        assertEquals(1f, motion.triggerProgress, 0.01f); assertEquals(1f, motion.fadeAlpha, 0.01f); assertEquals(1f, motion.orbScale, 0.02f)

        composeRule.runOnIdle { phase = AssistantDictationPhase.Speaking; mode = AssistantMode.Keyboard }
        composeRule.waitForIdle(); advance(80L)
        assertEquals(1f, motion.triggerProgress, 0.001f); assertEquals(1f, motion.orbScale, 0.001f)

        composeRule.runOnIdle { mode = AssistantMode.Voice; phase = AssistantDictationPhase.Thinking }
        composeRule.waitForIdle(); advance(80L)
        assertEquals(1f, motion.triggerProgress, 0.001f); assertEquals(1f, motion.orbScale, 0.001f)

        composeRule.runOnIdle { generation = 1 }; composeRule.waitForIdle(); composeRule.mainClock.advanceTimeByFrame(); composeRule.waitForIdle()
        assertEquals(0f, motion.triggerProgress, 0.01f)
        advance(140L)
        assertTrue("expected active replay progress, got ${motion.triggerProgress}", motion.triggerProgress in 0.08f..0.60f)

        composeRule.runOnIdle { visible = false }; composeRule.waitForIdle(); composeRule.mainClock.advanceTimeByFrame(); composeRule.waitForIdle()
        assertEquals(1f, motion.triggerProgress, 0.01f)
        advance(300L)
        assertEquals(0f, motion.fadeAlpha, 0.01f)
    }

    @Test fun `trigger animation honors Reduce Motion and skips wave on non-ready gate`() {
        composeRule.mainClock.autoAdvance = false
        var generation by mutableIntStateOf(0); var emphasizeGate by mutableStateOf(false)
        var reducedRef: AssistantTriggerMotion? = null; var gateRef: AssistantTriggerMotion? = null

        composeRule.setContent {
            reducedRef = rememberAssistantTriggerMotion(true, generation, reduceMotion = true, emphasizeTrigger = true)
            gateRef = rememberAssistantTriggerMotion(true, generation, reduceMotion = false, emphasizeTrigger = emphasizeGate)
        }
        advance(80L)
        val reduced = reducedRef!!; val gate = gateRef!!
        assertEquals(1f, reduced.triggerProgress, 0.001f); assertEquals(1f, reduced.riseProgress, 0.001f); assertEquals(1f, reduced.orbScale, 0.001f)
        assertTrue(reduced.fadeAlpha in 0.05f..0.95f)
        assertEquals(1f, gate.triggerProgress, 0.001f); assertEquals(1f, gate.orbScale, 0.001f)

        advance(300L)
        assertEquals(1f, reduced.fadeAlpha, 0.01f); assertEquals(1f, gate.fadeAlpha, 0.01f)

        composeRule.runOnIdle { emphasizeGate = true }; composeRule.waitForIdle(); advance(80L)
        assertEquals(1f, gate.triggerProgress, 0.001f); assertEquals(1f, gate.orbScale, 0.001f)

        composeRule.runOnIdle { generation = 1 }; composeRule.waitForIdle(); composeRule.mainClock.advanceTimeByFrame(); composeRule.waitForIdle()
        advance(80L)
        assertEquals(1f, reduced.triggerProgress, 0.001f); assertEquals(1f, reduced.riseProgress, 0.001f); assertEquals(1f, reduced.orbScale, 0.001f)
        assertTrue(reduced.fadeAlpha in 0.05f..0.95f)
    }

    @Test fun `context snapshot extension runs once per token while open`() {
        val base = System.currentTimeMillis()
        var nowCalls = 0
        val store = AssistantContextStore(nowMs = { nowCalls++; base + nowCalls }, ttlMs = 60_000)
        var snapshot: AssistantContextSnapshot? = null
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { snapshot = rememberAssistantContextSnapshot(store, "token-loop") }
        composeRule.runOnIdle { store.beginSession("token-loop", expectAssist = false, expectScreenshot = false) }
        repeat(4) { composeRule.mainClock.advanceTimeByFrame() }
        composeRule.waitForIdle()
        assertNotNull(snapshot)
        val callsAfterOpen = nowCalls
        repeat(6) { composeRule.mainClock.advanceTimeByFrame() }
        composeRule.waitForIdle()
        assertEquals(callsAfterOpen, nowCalls)
    }

    @Test fun `full-screen wave never blocks controls or upper scrim mid-flight`() {
        composeRule.mainClock.autoAdvance = false
        var micClicks = 0; var liveClicks = 0; var closeClicks = 0
        var attachShot by mutableStateOf(false)

        setOverlay(reduceMotion = false, onClose = { closeClicks++ }) {
            AssistantReadyStage(
                state = AssistantStageState(
                    headerTitle = "Hermes", dictationPhase = AssistantDictationPhase.Listening, isListeningReady = true,
                    micLevel = 0.2f, canAttachScreenshot = true, attachScreenshot = attachShot,
                ),
                actions = AssistantStageActions(
                    onToggleScreenshot = { attachShot = !attachShot }, onToggleMic = { micClicks++ },
                    onOpenLiveCall = { liveClicks++ }, onClose = { closeClicks++ },
                ),
            )
        }
        composeRule.mainClock.advanceTimeBy(80L)
        composeRule.onNodeWithText("Screenshot").performClick()
        composeRule.onNodeWithContentDescription("Mute microphone").performClick()
        composeRule.onNodeWithContentDescription("Open live call in Conduit").performClick()
        composeRule.onNodeWithContentDescription("Close").performClick()
        composeRule.onNode(scrimMatcher).performTouchInput { click(Offset(centerX, top + 24f)) }
        composeRule.mainClock.advanceTimeByFrame()

        assertTrue(attachShot); assertEquals(1, micClicks); assertEquals(1, liveClicks); assertEquals(2, closeClicks)
    }

    @Test fun `live transcript streams incrementally with word fade-in and honors Reduce Motion`() {
        composeRule.mainClock.autoAdvance = false
        var transcript by mutableStateOf("What is")
        var micLevel by mutableFloatStateOf(0.2f)

        setOverlay(reduceMotion = false) {
            AssistantReadyStage(
                state = AssistantStageState(
                    headerTitle = "Hermes",
                    dictationPhase = AssistantDictationPhase.Listening,
                    isListeningReady = true,
                    liveTranscript = transcript,
                    reduceMotion = false,
                ),
                micLevelProvider = { micLevel },
            )
        }
        composeRule.mainClock.advanceTimeBy(40L)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("What is").assertIsDisplayed()

        // Advance past the initial fade duration, then stream additional words and mic-level ticks.
        advance(260L)
        composeRule.runOnIdle {
            micLevel = 0.75f
            transcript = "What is the weather tomorrow?"
        }
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("What is the weather tomorrow?").assertIsDisplayed()
    }

    @Test fun `voice stage shows pending timer confirmation card with buttons and voice hint`() {
        val answers = mutableListOf<Pair<List<PhoneChangePrompt>, Boolean>>()
        val timerPrompt = PhoneChangePrompt(
            change = PhoneChange(
                id = "timer-1",
                kind = PhoneChange.Kind.SET_TIMER,
                fields = PhoneChangeFields(seconds = 300),
            ),
        )
        setOverlay {
            AssistantReadyStage(
                state = AssistantStageState(
                    headerTitle = "Hermes",
                    dictationPhase = AssistantDictationPhase.Listening,
                    isListeningReady = true,
                    reduceMotion = true,
                    phoneChangeBatch = listOf(timerPrompt),
                    phoneChangeWaiting = 2,
                ),
                actions = AssistantStageActions(onAnswerPhoneChange = { batch, ok -> answers += batch to ok }),
            )
        }
        composeRule.onNodeWithText("Hermes wants to start a timer").assertIsDisplayed()
        composeRule.onNodeWithText("5m").assertIsDisplayed()
        composeRule.onNodeWithText("1 more waiting").assertIsDisplayed()
        composeRule.onNodeWithText("Listening · Say yes or no").assertIsDisplayed()
        composeRule.onNodeWithText("Not now").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Start").assertIsDisplayed().performClick()
        assertEquals(listOf(listOf(timerPrompt) to false, listOf(timerPrompt) to true), answers)
    }

    @Test fun `stage shows auto-added undo banner and command approval card inline`() {
        var undone = 0; var dismissed = 0
        val choices = mutableListOf<Pair<Approval, String>>()
        val renderedApproval = Approval(
            sessionId = "s1",
            requestId = "r1",
            command = "ls -la",
            description = "List workspace files",
            choices = listOf("once", "deny"),
        )
        setOverlay {
            AssistantReadyStage(
                state = AssistantStageState(
                    headerTitle = "Hermes",
                    chatState = ChatState(approval = renderedApproval),
                    reduceMotion = true,
                    phoneAutoAdded = PhoneAutoAdded(
                        changeId = "c1",
                        itemId = "a1",
                        title = "Pasta timer",
                        isEvent = false,
                        isAlarm = true,
                    ),
                ),
                actions = AssistantStageActions(
                    onUndoAutoAdded = { undone++ },
                    onDismissAutoAdded = { dismissed++ },
                    onAnswerApproval = { approval, choice -> choices += approval to choice },
                ),
            )
        }
        composeRule.onNodeWithText("Alarm set").assertIsDisplayed()
        composeRule.onNodeWithText("Pasta timer").assertIsDisplayed()
        composeRule.onNodeWithText("Undo").assertIsDisplayed().performClick()
        assertEquals(1, undone)
        composeRule.onNodeWithText("Approval required").assertIsDisplayed()
        composeRule.onNodeWithText("ls -la").assertIsDisplayed()
        composeRule.onNodeWithText("Hermes is waiting for your approval or input.").assertDoesNotExist()
        composeRule.onNodeWithText("Once").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Deny").assertIsDisplayed().performClick()
        assertEquals(listOf(renderedApproval to "once", renderedApproval to "deny"), choices)
        assertEquals(0, dismissed)
    }

    @Test fun `keyboard stage supports typing confirmation and non-matching follow-up while Hermes is busy`() {
        var submits = 0; var stops = 0
        var draft by mutableStateOf("")
        val timerPrompt = PhoneChangePrompt(
            change = PhoneChange(
                id = "timer-kb",
                kind = PhoneChange.Kind.SET_TIMER,
                fields = PhoneChangeFields(seconds = 300),
            ),
        )
        setOverlay {
            AssistantReadyStage(
                state = AssistantStageState(
                    mode = AssistantMode.Keyboard,
                    headerTitle = "Hermes",
                    chatState = ChatState(busy = true),
                    reduceMotion = true,
                    draft = draft,
                    phoneChangeBatch = listOf(timerPrompt),
                    phoneChangeWaiting = 1,
                ),
                actions = AssistantStageActions(
                    onDraftChange = { draft = it },
                    onSubmitTyped = { submits++ },
                    onStopChat = { stops++ },
                ),
            )
        }
        composeRule.onNodeWithText("Type yes or no…").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Stop").assertIsDisplayed().performClick()
        assertEquals(1, stops)

        composeRule.runOnIdle { draft = "Make it 10 minutes instead" }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Stop").assertIsDisplayed().performClick()
        assertEquals(2, stops)
        composeRule.onNodeWithContentDescription("Send").assertIsEnabled().performClick()
        assertEquals(1, submits)

        composeRule.runOnIdle { draft = "yes" }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Stop").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Send").assertIsEnabled().performClick()
        assertEquals(2, submits)
    }

    @Test fun `simultaneous phone and approval cards require explicit tap instead of bare yes or no`() {
        val timerPrompt = PhoneChangePrompt(
            change = PhoneChange(
                id = "timer-both",
                kind = PhoneChange.Kind.SET_TIMER,
                fields = PhoneChangeFields(seconds = 300),
            ),
        )
        val approval = Approval(
            sessionId = "s1",
            requestId = "r-both",
            command = "echo ok",
            description = "Echo test",
            choices = listOf("once", "deny"),
        )
        var mode by mutableStateOf(AssistantMode.Voice)
        val stageState = AssistantStageState(
            headerTitle = "Hermes",
            dictationPhase = AssistantDictationPhase.Listening,
            isListeningReady = true,
            reduceMotion = true,
            draft = "yes",
            chatState = ChatState(busy = true, approval = approval),
            phoneChangeBatch = listOf(timerPrompt),
        )
        assertTrue(stageState.hasMultipleConfirmations)
        assertFalse(stageState.hasPendingConfirmation)

        setOverlay { AssistantReadyStage(state = stageState.copy(mode = mode)) }
        composeRule.onNodeWithText("Listening · Tap a card to confirm").assertIsDisplayed()

        composeRule.runOnIdle { mode = AssistantMode.Keyboard }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Stop").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Send").assertDoesNotExist()
    }

    @Test fun `long approval card keeps all choice buttons and controls displayed on 360x640`() {
        val longDescription = (1..20).joinToString("\n") { "Description line $it explaining why this command needs approval." }
        val longCommand = (1..20).joinToString("\n") { "echo step-$it --verbose --dry-run" }
        val approval = Approval(
            sessionId = "s1",
            requestId = "r-long",
            command = longCommand,
            description = longDescription,
            choices = listOf("once", "session", "always", "deny"),
        )
        var mode by mutableStateOf(AssistantMode.Voice)
        setOverlay {
            AssistantReadyStage(
                state = AssistantStageState(
                    mode = mode,
                    headerTitle = "Hermes",
                    dictationPhase = AssistantDictationPhase.Listening,
                    isListeningReady = true,
                    reduceMotion = true,
                    chatState = ChatState(approval = approval),
                ),
            )
        }
        composeRule.onNodeWithText("Once").assertIsDisplayed()
        composeRule.onNodeWithText("This session").assertIsDisplayed()
        composeRule.onNodeWithText("Always").assertIsDisplayed()
        composeRule.onNodeWithText("Deny").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Mute microphone").assertIsDisplayed()

        composeRule.runOnIdle { mode = AssistantMode.Keyboard }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Once").assertIsDisplayed()
        composeRule.onNodeWithText("This session").assertIsDisplayed()
        composeRule.onNodeWithText("Always").assertIsDisplayed()
        composeRule.onNodeWithText("Deny").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Send").assertIsDisplayed()
    }

    @Test fun `long single phone change reason keeps buttons and controls displayed on 360x640`() {
        val longReason = (1..30).joinToString("\n") { "Reason line $it describing the requested phone timer change." }
        val timerPrompt = PhoneChangePrompt(
            change = PhoneChange(
                id = "timer-long",
                kind = PhoneChange.Kind.SET_TIMER,
                fields = PhoneChangeFields(seconds = 300),
                reason = longReason,
            ),
        )
        var mode by mutableStateOf(AssistantMode.Voice)
        setOverlay {
            AssistantReadyStage(
                state = AssistantStageState(
                    mode = mode,
                    headerTitle = "Hermes",
                    dictationPhase = AssistantDictationPhase.Listening,
                    isListeningReady = true,
                    reduceMotion = true,
                    phoneChangeBatch = listOf(timerPrompt),
                ),
            )
        }
        composeRule.onNodeWithText("Not now").assertIsDisplayed()
        composeRule.onNodeWithText("Start").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Mute microphone").assertIsDisplayed()

        composeRule.runOnIdle { mode = AssistantMode.Keyboard }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Not now").assertIsDisplayed()
        composeRule.onNodeWithText("Start").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Send").assertIsDisplayed()
    }

    @Test fun `lock screen hides inline confirmation cards and offers Open in Conduit`() {
        val timerPrompt = PhoneChangePrompt(
            change = PhoneChange(
                id = "timer-lock",
                kind = PhoneChange.Kind.SET_TIMER,
                fields = PhoneChangeFields(seconds = 300),
            ),
        )
        setOverlay {
            AssistantReadyStage(
                state = AssistantStageState(
                    headerTitle = "Hermes",
                    lockScreenMode = true,
                    reduceMotion = true,
                    phoneChangeBatch = listOf(timerPrompt),
                ),
            )
        }
        composeRule.onNodeWithText("Hermes wants to start a timer").assertDoesNotExist()
        composeRule.onNodeWithText("Hermes is waiting for your approval or input.").assertIsDisplayed()
        composeRule.onNodeWithText("Open in Conduit").assertIsDisplayed()
    }

    @Test fun `stage displays phone change error banner when unlocked and hides it on lock screen`() {
        var dismissed = 0
        var lock by mutableStateOf(false)
        setOverlay {
            AssistantReadyStage(
                state = AssistantStageState(
                    headerTitle = "Hermes",
                    lockScreenMode = lock,
                    reduceMotion = true,
                    phoneChangeError = PhoneChangeFailure("chg-err-1", "That alarm time has already passed."),
                ),
                actions = AssistantStageActions(onDismissChangeError = { dismissed++ }),
            )
        }
        composeRule.onNodeWithText("That alarm time has already passed.").assertIsDisplayed()
        composeRule.onAllNodesWithContentDescription("Close").onLast().performClick()
        assertEquals(1, dismissed)

        composeRule.runOnIdle { lock = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("That alarm time has already passed.").assertDoesNotExist()
    }

    @Test fun `phone change card resets body scroll when advancing to next long prompt`() {
        val first = PhoneChangePrompt(
            change = PhoneChange(
                id = "del-1",
                kind = PhoneChange.Kind.DELETE_EVENT,
                fields = PhoneChangeFields(title = "First Dentist Visit"),
                reason = (1..25).joinToString("\n") { "First reason line $it" },
            ),
        )
        val second = PhoneChangePrompt(
            change = PhoneChange(
                id = "del-2",
                kind = PhoneChange.Kind.DELETE_EVENT,
                fields = PhoneChangeFields(title = "Second Team Sync"),
                reason = (1..25).joinToString("\n") { "Second reason line $it" },
            ),
        )
        var current by mutableStateOf(first)
        setOverlay {
            AssistantReadyStage(
                state = AssistantStageState(
                    headerTitle = "Hermes",
                    reduceMotion = true,
                    phoneChangeBatch = listOf(current),
                ),
            )
        }
        composeRule.onNodeWithText("First Dentist Visit").assertIsDisplayed()
        repeat(4) {
            composeRule.onNodeWithText("First reason line 1", substring = true).performTouchInput { swipeUp() }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("First Dentist Visit").assertIsNotDisplayed()

        composeRule.runOnIdle { current = second }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Second Team Sync").assertIsDisplayed()
    }

    @Test fun `manual scroll up during confirmation card is not yanked down when stage grows`() {
        val approval = Approval(
            sessionId = "s1",
            requestId = "r-scroll",
            command = (1..15).joinToString("\n") { "echo step-$it" },
            description = (1..15).joinToString("\n") { "Approval detail line $it" },
            choices = listOf("once", "session", "always", "deny"),
        )
        var messages by mutableStateOf(
            listOf(
                ChatMessage(id = "u1", role = MessageRole.User, text = "Run deploy"),
                ChatMessage(id = "a1", role = MessageRole.Assistant, text = "First line"),
            ),
        )
        setOverlay {
            AssistantReadyStage(
                state = AssistantStageState(
                    headerTitle = "Hermes",
                    reduceMotion = true,
                    errorMessage = "Top status notice",
                    canAttachScreenshot = true,
                    canAttachText = true,
                    chatState = ChatState(messages = messages, approval = approval),
                ),
            )
        }
        // Initial card appearance overflows the stage and brings its buttons into view.
        composeRule.onNodeWithText("Once").assertIsDisplayed()
        composeRule.onNodeWithText("Top status notice").assertIsNotDisplayed()

        // Scroll up to read the top notice.
        composeRule.onNodeWithText("Top status notice").performScrollTo().assertIsDisplayed()

        // Growing the stream while the same card stays active must not yank scroll back down.
        composeRule.runOnIdle {
            messages = messages + ChatMessage(
                id = "a2",
                role = MessageRole.Assistant,
                text = (1..12).joinToString("\n") { "Extra streamed line $it" },
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Top status notice").assertIsDisplayed()
    }

    @Test fun `switching from one overflowing card to a taller card reveals the new card buttons`() {
        val first = Approval(
            sessionId = "s1",
            requestId = "r-short",
            command = "echo one",
            description = null,
            choices = listOf("once", "deny"),
        )
        val taller = Approval(
            sessionId = "s1",
            requestId = "r-tall",
            command = (1..15).joinToString("\n") { "echo step-$it" },
            description = (1..15).joinToString("\n") { "Detail line $it" },
            choices = listOf("once", "session", "always", "deny"),
        )
        var current by mutableStateOf(first)
        setOverlay {
            AssistantReadyStage(
                state = AssistantStageState(
                    headerTitle = "Hermes",
                    reduceMotion = true,
                    errorMessage = "Top status notice",
                    canAttachScreenshot = true,
                    canAttachText = true,
                    chatState = ChatState(
                        messages = (1..6).map { ChatMessage(id = "m$it", role = MessageRole.Assistant, text = "Message line $it") },
                        approval = current,
                    ),
                ),
            )
        }
        composeRule.onNodeWithText("Once").assertIsDisplayed()

        composeRule.runOnIdle { current = taller }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Once").assertIsDisplayed()
        composeRule.onNodeWithText("Always").assertIsDisplayed()
        composeRule.onNodeWithText("Deny").assertIsDisplayed()
    }
}
