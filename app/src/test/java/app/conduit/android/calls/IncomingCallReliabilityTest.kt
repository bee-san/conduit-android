package app.conduit.android.calls

import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import android.os.ParcelUuid
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.Connection
import android.telecom.DisconnectCause
import app.conduit.android.MainActivity
import app.conduit.android.data.DiagTraces
import app.conduit.android.data.HermesAutoAnswer
import app.conduit.android.data.HermesCallPrefs
import app.conduit.android.proto.HermesCallRequest
import app.conduit.android.proto.HermesTestCallResult
import app.conduit.android.push.ChatAlternateIds
import app.conduit.android.push.PushTapBus
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class IncomingCallReliabilityTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val calls get() = IncomingCalls(app)
    private val prefs get() = HermesCallPrefs(app)
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
    private fun started() = shadowOf(app).nextStartedActivity
    private fun receive(intent: Intent) = CallActionReceiver().onReceive(app, intent)
    private fun ringing() = notifications.single { it.category == Notification.CATEGORY_CALL }
    private fun consume(intent: Intent?) =
        ConduitCallManager.consumeAnsweredCallToken(app, intent?.getStringExtra(IncomingCalls.EXTRA_ANSWER_TOKEN))

    private fun ring(id: String = "call", session: String = "stored") = IncomingCalls.Ring(
        HermesCallRequest(id, HermesCallRequest.Kind.Question, null, listOf(session)),
        "Hermes", session, "default", "dash", null, System.currentTimeMillis(),
    )

    private inline fun withConnection(ring: IncomingCalls.Ring = ring(), block: (ConduitCallConnection) -> Unit) {
        val connection = ConduitCallConnection(app, ring)
        try {
            block(connection)
        } finally {
            connection.endFromVoice()
        }
    }

    @Suppress("DEPRECATION")
    private fun scheduledAlarm(action: String) =
        shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
            .last { shadowOf(it.operation).savedIntent.action == action }

    @Suppress("DEPRECATION")
    private fun alarm(action: String = CallActionReceiver.ACTION_AUTO_ANSWER): Intent =
        shadowOf(scheduledAlarm(action).operation).savedIntent

    @Test
    fun `posted full-screen presentation has no authority on fallback Telecom or test rings`() {
        data class Case(val viaTelecom: Boolean, val test: Boolean, val answerAction: String)
        for (case in listOf(
            Case(false, false, IncomingCalls.ACTION_OPEN_ANSWERED_CALL),
            Case(true, false, IncomingCalls.ACTION_OPEN_ANSWERED_CALL),
            Case(false, true, CallActionReceiver.ACTION_TEST_ANSWER),
            Case(true, true, CallActionReceiver.ACTION_ANSWER),
        )) {
            val ring = ring(case.toString(), if (case.test) HermesTestCallResult.TEST_SESSION_ID else "stored")
            val connection = if (case.viaTelecom) ConduitCallConnection(app, ring) else null
            try {
                calls.showRingingUi(ring, case.viaTelecom, connection)
                val posted = ringing()
                val answer = posted.actions.single { shadowOf(it.actionIntent).savedIntent.action == case.answerAction }.actionIntent
                assertEquals(answer, posted.contentIntent)
                assertNotEquals(answer, posted.fullScreenIntent)
                posted.fullScreenIntent.send()
                val presentation = started()
                assertEquals(MainActivity::class.java.name, presentation.component?.className)
                assertEquals(IncomingCalls.ACTION_SHOW_RING, presentation.action)
                assertNull(presentation.extras)
                assertEquals(posted, ringing())
                val answerIntent = shadowOf(answer).savedIntent
                when {
                    case.viaTelecom && case.test -> {
                        receive(answerIntent)
                        assertTrue(checkNotNull(connection).finished.value)
                        assertNull(started())
                    }
                    case.test -> {
                        receive(answerIntent)
                        assertNull(started())
                        assertTrue(notifications.isEmpty())
                    }
                    else -> {
                        answer.send()
                        val launch = started()
                        assertEquals(IncomingCalls.ACTION_OPEN_ANSWERED_CALL, launch.action)
                        val call = checkNotNull(consume(launch))
                        assertEquals(ring, call.ring)
                        assertEquals(connection, call.connection)
                        if (connection != null) {
                            assertTrue(connection.answer(launch = false))
                            assertEquals(Connection.STATE_ACTIVE, connection.state)
                            assertTrue(notifications.isEmpty())
                        }
                        assertNull(consume(answerIntent))
                    }
                }
            } finally {
                connection?.endFromVoice()
                calls.cancelRinging(ring)
            }
        }
    }

    @Test
    fun `disabled alarm leaves fallback and Telecom ringing while manual answer still works`() {
        val ring = ring()
        for (telecom in listOf(false, true)) {
            val connection = if (telecom) ConduitCallConnection(app, ring) else null
            try {
                prefs.setAutoAnswer(ring.profile, HermesAutoAnswer.After3)
                calls.showRingingUi(ring, telecom, connection)
                prefs.setAutoAnswer(ring.profile, HermesAutoAnswer.Off)
                prefs.setAutoAnswer("another", HermesAutoAnswer.After3)
                receive(alarm())
                assertNull(started())
                connection?.let { assertEquals(Connection.STATE_RINGING, it.state) }
                ringing().contentIntent.send()
                val launch = started()
                assertEquals(IncomingCalls.ACTION_OPEN_ANSWERED_CALL, launch.action)
                assertEquals(ring, consume(launch)?.ring)
            } finally {
                connection?.endFromVoice()
                calls.cancelRinging(ring)
            }
        }
    }

    @Test
    fun `enabled alarm checks ring identity and stops at timeout or disconnect`() {
        val ring = ring()
        prefs.setAutoAnswer(ring.profile, HermesAutoAnswer.After3)
        calls.showRingingUi(ring)
        val stale = Intent(alarm())
        val oldAnswer = Intent(shadowOf(ringing().contentIntent).savedIntent)
        calls.showRingingUi(ring)
        val current = alarm()
        receive(stale)
        assertNull(started())
        assertNull(consume(oldAnswer))
        prefs.setAutoAnswer(ring.profile, HermesAutoAnswer.After10)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
        receive(current)
        assertNull(started())
        val retry = scheduledAlarm(CallActionReceiver.ACTION_AUTO_ANSWER)
        assertEquals(android.os.SystemClock.elapsedRealtime() + 7_000, retry.triggerAtMs)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(7))
        receive(alarm())
        assertEquals(ring, consume(started())?.ring)
        receive(alarm(CallActionReceiver.ACTION_TIMEOUT))
        receive(current)
        assertNull(started())
        val missed = notifications.single().actions.first().actionIntent
        assertEquals(MainActivity::class.java.name, shadowOf(missed).savedIntent.component?.className)
        assertNull(consume(shadowOf(missed).savedIntent))

        withConnection(ring) { connection ->
            connection.onShowIncomingCallUi()
            ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
            receive(alarm())
            assertEquals(Connection.STATE_ACTIVE, connection.state)
            val launch = started()
            assertNotNull(launch.getStringExtra(IncomingCalls.EXTRA_ANSWER_TOKEN))
            connection.endFromVoice()
            assertNull(consume(launch))
        }
        assertNull(consume(Intent().putExtra(IncomingCalls.EXTRA_ANSWER_TOKEN, "forged")))
    }

    @Test
    fun `failed activity launch ends the answered Telecom call and clears its audio gate`() {
        var launch: Intent? = null
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this

            override fun startActivity(intent: Intent) {
                launch = intent
                throw ActivityNotFoundException("Test launch failure")
            }
        }
        val connection = ConduitCallConnection(context, ring())
        try {
            connection.onShowIncomingCallUi()
            assertNotNull(ringing())
            connection.answerByUser()
            assertNotNull(launch)
            assertEquals(DisconnectCause.ERROR, connection.disconnectCause?.code)
            assertTrue(connection.finished.value)
            assertFalse(ConduitCallManager.hasActiveTelecomCall())
            assertNull(ConduitCallManager.pendingAudioWait())
            assertNull(consume(launch))
            assertTrue(notifications.isEmpty())
        } finally {
            connection.endFromVoice()
        }
    }

    @Test
    fun `silent activity abort ends the answered Telecom call after timeout unless opened`() {
        var launch: Intent? = null
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun startActivity(intent: Intent) { launch = intent }
        }
        val mainLooper = shadowOf(Looper.getMainLooper())
        val aborted = ConduitCallConnection(context, ring("aborted"))
        try {
            aborted.onShowIncomingCallUi()
            aborted.answerByUser()
            // Duplicate Telecom Answer before confirmation must keep the watchdog armed.
            aborted.answerByUser()
            mainLooper.idleFor(Duration.ofMillis(ConduitCallConnection.LAUNCH_CONFIRM_TIMEOUT_MS - 1))
            assertFalse(aborted.finished.value)
            mainLooper.idleFor(Duration.ofMillis(1))
            assertEquals(DisconnectCause.ERROR, aborted.disconnectCause?.code)
            assertFalse(ConduitCallManager.hasActiveTelecomCall())
            assertNull(ConduitCallManager.pendingAudioWait())
            assertNull(consume(launch))
        } finally {
            aborted.endFromVoice()
        }

        val opened = ConduitCallConnection(context, ring("opened"))
        try {
            opened.answerByUser()
            assertTrue(opened.answer(launch = false))
            mainLooper.idleFor(Duration.ofMillis(ConduitCallConnection.LAUNCH_CONFIRM_TIMEOUT_MS))
            assertFalse(opened.finished.value)
        } finally {
            opened.endFromVoice()
        }
    }

    @Test
    fun `call disconnect clears its voice handoff and stale cleanup leaves a replacement`() =
        withConnection { old ->
            val prior = AnsweredCall(old.ring, null, old)
            ConduitCallManager.openVoice(prior)
            assertFalse(ConduitCallManager.openVoice(AnsweredCall(ring("second"), null, null)))
            assertFalse(old.finished.value)
            assertEquals(prior, ConduitCallManager.answeredCall.value)
            old.endFromVoice()
            assertNull(ConduitCallManager.answeredCall.value)
            withConnection(old.ring) { replacement ->
                val current = AnsweredCall(replacement.ring, null, replacement)
                ConduitCallManager.openVoice(current)
                ConduitCallManager.closeVoice(prior)
                assertEquals(current, ConduitCallManager.answeredCall.value)
                assertFalse(replacement.finished.value)
            }
            assertNull(ConduitCallManager.answeredCall.value)
        }

    @Test
    fun `same-call readiness releases promptly or times out once and cancellation leaves it pending`() = runTest {
        withConnection { connection ->
            ConduitCallManager.markAudioPending(connection)
            val cancelled = async(start = CoroutineStart.UNDISPATCHED) { audioWait()() }
            cancelled.cancelAndJoin()
            val settled = async(start = CoroutineStart.UNDISPATCHED) { audioWait()() }
            runCurrent()
            assertFalse(settled.isCompleted)
            ConduitCallManager.markAudioReady(connection)
            assertTrue(settled.await())
            assertNull(ConduitCallManager.pendingAudioWait())

            ConduitCallManager.markAudioPending(connection)
            val timeout = async(start = CoroutineStart.UNDISPATCHED) { audioWait()() }
            advanceTimeBy(1_499L)
            assertFalse(timeout.isCompleted)
            advanceTimeBy(1L)
            runCurrent()
            assertTrue(timeout.await())
            assertNull(ConduitCallManager.pendingAudioWait())
        }
    }

    @Test
    fun `old audio waits and callbacks cannot capture for or release a replacement call`() = runTest {
        val ring = ring()
        withConnection(ring) { old ->
            withConnection(ring) { replacement ->
                ConduitCallManager.markAudioPending(old)
                val oldAttempt = audioWait()
                val waiter = async(start = CoroutineStart.UNDISPATCHED) { oldAttempt() }
                ConduitCallManager.markAudioPending(replacement)
                ConduitCallManager.markAudioReady(old)
                old.endFromVoice()
                assertFalse(waiter.await())
                val newAttempt = audioWait()
                ConduitCallManager.markAudioReady(replacement)
                assertFalse(oldAttempt())
                assertTrue(newAttempt())
            }
        }
    }

    @Test
    fun `endpoint readiness waits through empty lists and accepts speaker or a nonempty no-speaker list`() {
        prefs.startsOnSpeaker = true
        val earpiece = CallEndpoint("Earpiece", CallEndpoint.TYPE_EARPIECE, ParcelUuid(UUID.randomUUID()))
        val speaker = CallEndpoint("Speaker", CallEndpoint.TYPE_SPEAKER, ParcelUuid(UUID.randomUUID()))
        for (available in listOf(false, true)) withConnection { connection ->
            connection.answerByUser()
            connection.onAvailableCallEndpointsChanged(emptyList())
            connection.onCallEndpointChanged(earpiece)
            assertNotNull(ConduitCallManager.pendingAudioWait())
            if (available) {
                connection.onAvailableCallEndpointsChanged(listOf(earpiece, speaker))
                assertNotNull(ConduitCallManager.pendingAudioWait())
                connection.onCallEndpointChanged(speaker)
            } else {
                connection.onAvailableCallEndpointsChanged(listOf(earpiece))
            }
            assertNull(ConduitCallManager.pendingAudioWait())
        }
    }

    @Test
    @Suppress("DEPRECATION")
    @Config(sdk = [33])
    fun `legacy routing waits for Telecom and leaves global audio policy untouched`() {
        val audio = app.getSystemService(AudioManager::class.java)
        val earpiece = CallAudioState.ROUTE_EARPIECE
        val speaker = CallAudioState.ROUTE_SPEAKER
        val routes = earpiece or speaker
        for (wantsSpeaker in listOf(true, false)) withConnection { connection ->
            prefs.startsOnSpeaker = wantsSpeaker
            if (!wantsSpeaker) connection.onCallAudioStateChanged(CallAudioState(false, earpiece, routes))
            connection.answerByUser()
            if (wantsSpeaker) {
                assertNotNull(ConduitCallManager.pendingAudioWait())
                assertEquals(AudioManager.MODE_NORMAL, audio.mode)
                assertFalse(audio.isSpeakerphoneOn)
                connection.onCallAudioStateChanged(CallAudioState(false, earpiece, routes))
                assertNotNull(ConduitCallManager.pendingAudioWait())
                connection.onCallAudioStateChanged(CallAudioState(false, speaker, routes))
            }
            assertNull(ConduitCallManager.pendingAudioWait())
            audio.mode = AudioManager.MODE_IN_CALL
            connection.endFromVoice()
            assertEquals(AudioManager.MODE_IN_CALL, audio.mode)
            audio.mode = AudioManager.MODE_NORMAL
        }
    }

    @Test
    fun `a still ringing Answer survives newer rings and belongs only to its dashboard`() {
        calls.showRingingUi(ring())
        val first = Intent(shadowOf(ringing().contentIntent).savedIntent)
        repeat(16) { calls.showRingingUi(ring("new-$it")) }
        val call = checkNotNull(consume(first))
        assertTrue(call.belongsTo("dash"))
        assertFalse(call.belongsTo("other"))
        assertFalse(AnsweredCall(ring().copy(dashboardId = null), null, null).belongsTo(null))

        app.getSystemService(NotificationManager::class.java).cancelAll()
        withConnection(ring("telecom-live")) { connection ->
            connection.onShowIncomingCallUi()
            val telecomAnswer = Intent(shadowOf(ringing().contentIntent).savedIntent)
            ShadowSystemClock.advanceBy(Duration.ofMillis(CallPlan.UNANSWERED_AFTER_MILLIS + 1))
            calls.showRingingUi(ring("other-ring"))
            assertEquals(connection, consume(telecomAnswer)?.connection)
            // Unregistering a finished connection also drops its unconsumed token.
            val stale = IncomingCalls(app).answerIntent(connection.ring, connection = connection)
            connection.endFromVoice()
            assertNull(consume(stale))
        }
    }

    @Test
    fun `an unanswered ring becomes a missed call after 45 seconds even when its alarm is late`() {
        val mainLooper = shadowOf(Looper.getMainLooper())
        for (telecom in listOf(false, true)) {
            val ring = ring("late-$telecom")
            val connection = if (telecom) ConduitCallConnection(app, ring) else null
            try {
                calls.showRingingUi(ring, telecom, connection)
                mainLooper.idleFor(Duration.ofMillis(CallPlan.UNANSWERED_AFTER_MILLIS - 1))
                assertTrue(shadowOf(app).broadcastIntents.isEmpty())
                assertEquals(Notification.CATEGORY_CALL, notifications.single().category)
                mainLooper.idleFor(Duration.ofMillis(1))
                // Robolectric records a broadcast to a receiver with no intent filter, but doesn't deliver it.
                val timeout = shadowOf(app).broadcastIntents.single()
                shadowOf(app).clearBroadcastIntents()
                assertEquals(CallActionReceiver.ACTION_TIMEOUT, timeout.action)
                receive(timeout)
                val missed = notifications.single()
                assertEquals(Notification.CATEGORY_MISSED_CALL, missed.category)
                connection?.let { assertEquals(DisconnectCause.MISSED, it.disconnectCause?.code) }
                receive(alarm(CallActionReceiver.ACTION_TIMEOUT))
                assertEquals(missed, notifications.single())
            } finally {
                connection?.endFromVoice()
                calls.cancelRinging(ring)
            }
        }
    }

    /** A call as the rings feed names it: the chat's runtime id, which can't be resumed, then its stored one. */
    private fun ringWithTwoIds() =
        ring(session = "runtime").run { copy(call = call.copy(sessionIds = listOf("runtime", "stored"))) }

    @Test
    fun `a missed call opens its chat by any of the call's ids`() {
        calls.postMissed(ringWithTwoIds())
        val missed = notifications.single()
        for (tap in listOf(missed.contentIntent) + missed.actions.map { it.actionIntent }) {
            Robolectric.buildActivity(MainActivity::class.java, Intent(shadowOf(tap).savedIntent)).create()
            assertEquals("runtime", PushTapBus.pending.value?.sessionId)
            assertEquals(listOf("stored"), PushTapBus.pending.value?.alternateSessionIds)
            PushTapBus.consume()
        }
    }

    @Test
    fun `an answered call opens its chat by any of the call's ids`() {
        val call = AnsweredCall(ringWithTwoIds(), null, null)
        try {
            assertTrue(ConduitCallManager.openVoice(call))
            assertEquals(listOf("stored"), ChatAlternateIds.take("runtime"))
        } finally {
            ConduitCallManager.closeVoice(call)
        }
    }

    private fun audioWait() = checkNotNull(ConduitCallManager.pendingAudioWait())

    @Test
    fun `the call's trace follows it from the ring to the end, and a second ring doesn't erase it`() {
        DiagTraces.call.clear()
        val call = AnsweredCall(ring("first"), null, null)
        try {
            calls.handle(ring("first"))
            assertEquals("Call arrived: Ring", DiagTraces.call.timeline!!.steps.first().label)
            assertTrue(ConduitCallManager.openVoice(call))
            val steps = DiagTraces.call.timeline!!.steps
            assertEquals("Opening the call's chat", steps.last().label)

            app.getSystemService(AudioManager::class.java).mode = AudioManager.MODE_IN_COMMUNICATION
            calls.handle(ring("second"))
            assertEquals(steps.map { it.label } + "Call arrived: Busy", DiagTraces.call.timeline!!.steps.map { it.label })
        } finally {
            ConduitCallManager.closeVoice(call)
            app.getSystemService(AudioManager::class.java).mode = AudioManager.MODE_NORMAL
        }
        assertEquals("Voice closed", DiagTraces.call.timeline!!.steps.last().label)
        DiagTraces.call.clear()
    }
}
