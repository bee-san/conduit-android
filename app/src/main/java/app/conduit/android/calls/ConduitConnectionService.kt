package app.conduit.android.calls

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.OutcomeReceiver
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.CallEndpointException
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.util.Log
import app.conduit.android.ConduitApp
import app.conduit.android.data.DiagTraces
import app.conduit.android.data.HermesCallPrefs
import app.conduit.android.proto.HermesCallOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Hermes' calls as Telecom connections (iOS `CXProvider`'s calls in
 * `HermesNativeCalls`). Every incoming call is a self-managed [Connection] of
 * [ConduitCallManager]'s account: the phone rings it with the app's own
 * notification ([Connection.onShowIncomingCallUi]), and answering, declining
 * or hanging up reach the app here, which is where the call's voice
 * conversation starts and ends.
 *
 * The connection carries which call it is in the extras [ConduitCallManager]
 * rings it with (`IncomingCalls.Ring.toBundle`), so a decline or a missed call
 * is told to the host exactly as the notification's own buttons tell it.
 */
class ConduitConnectionService : ConnectionService() {

    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?,
    ): Connection? {
        val ring = request?.extras?.let { IncomingCalls.Ring.fromBundle(it) } ?: return null
        return ConduitCallConnection(applicationContext, ring)
    }

    /** The phone couldn't make the connection (a refused account, a busy Telecom): ring as the notification did. */
    override fun onCreateIncomingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?,
    ) {
        val ring = request?.extras?.let { IncomingCalls.Ring.fromBundle(it) } ?: return
        Log.w("ConduitCalls", "the phone didn't take Hermes' call, ringing its notification")
        IncomingCalls(this).showRingingUi(ring)
    }

    override fun onCreateOutgoingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?,
    ): Connection? = null

    override fun onCreateOutgoingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?,
    ) {
        // The app never places outgoing calls: Settings' test call is a ring of its own.
    }
}

/**
 * One call from Hermes, ringing as a self-managed Telecom connection.
 * Answering starts the call's voice conversation ([IncomingCalls.answerIntent]
 * with a single-use answer token); the voice screen's close ends it,
 * as ending a CallKit call ends iOS' voice.
 */
class ConduitCallConnection(
    application: Context,
    internal val ring: IncomingCalls.Ring,
) : Connection() {

    private val context: Context = application.applicationContext

    /** Whether the user picked it up, so a disconnect that follows isn't a decline. */
    private var answered = false

    /** The ringing notification was posted (or the call ended before it could be). */
    private var shown = false

    private val handler = Handler(Looper.getMainLooper())
    private val launchWatchdog = Runnable {
        if (!ended && ConduitCallManager.answeredCall.value?.connection !== this) {
            Log.w("ConduitCalls", "answered call's chat did not open; ending call")
            finish(DisconnectCause(DisconnectCause.ERROR))
        }
    }

    /** Ended once: the call's close arrives from the phone's UI and from the voice screen. */
    private val _finished = MutableStateFlow(false)
    internal val finished = _finished.asStateFlow()
    private val ended get() = finished.value

    private var wantsSpeaker = false
    private var speakerRouteRequested = false
    private var legacyAudioState: CallAudioState? = null
    private var availableEndpoints: List<CallEndpoint> = emptyList()
    private var reportedEndpoint: CallEndpoint? = null

    init {
        setConnectionProperties(PROPERTY_SELF_MANAGED)
        setConnectionCapabilities(CAPABILITY_SUPPORT_HOLD or CAPABILITY_HOLD or CAPABILITY_MUTE)
        // Hermes has no phone number: its handle is the bot, so Contacts and the
        // car show who is calling (iOS' remote handle is the bot's, too).
        setAddress(Uri.fromParts(HANDLE_SCHEME, ring.botName, null), TelecomManager.PRESENTATION_ALLOWED)
        setCallerDisplayName(ring.botName, TelecomManager.PRESENTATION_ALLOWED)
        setAudioModeIsVoip(true)
        setRinging()
        ConduitCallManager.register(ring.notificationId, this)
    }

    /** The phone wants the ringing UI drawn: today's call notification, its buttons now on the connection. */
    override fun onShowIncomingCallUi() {
        if (shown || ended) return
        shown = true
        IncomingCalls(context).showRingingUi(ring, viaTelecom = true, connection = this)
    }

    /** Answer, from the phone's own call UI or the notification's Answer. */
    override fun onAnswer() {
        answerByUser()
    }

    fun answerByUser() {
        answer(launch = true)
    }

    /** Activates this connection; [launch] is false when MainActivity opened directly from the notification tap. */
    internal fun answer(launch: Boolean): Boolean {
        if (ended) return false
        if (!launch) handler.removeCallbacks(launchWatchdog)
        if (answered) return true
        if (launch && !ring.isTest && (context as? ConduitApp)?.let { it.conduitConnection.savedCredentials() == null } == true) {
            finish(DisconnectCause(DisconnectCause.CANCELED))
            return false
        }
        answered = true
        DiagTraces.call.note("Answered")
        if (!ring.isTest) {
            wantsSpeaker = HermesCallPrefs(context).startsOnSpeaker
            ConduitCallManager.markAudioPending(this)
        }
        setActive()
        IncomingCalls(context).cancelRinging(ring)
        if (ring.isTest) {
            // Settings' test call (iOS `HermesTestCall`): it says calls work, then hangs up.
            CallActionReceiver.testAnswered(context, ring)
            finish(DisconnectCause(DisconnectCause.LOCAL))
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) syncEndpoints()
        else legacyAudioState?.let(::syncLegacyRoute)
        if (launch) {
            try {
                context.startActivity(IncomingCalls(context).answerIntent(ring, connection = this))
                handler.postDelayed(launchWatchdog, LAUNCH_CONFIRM_TIMEOUT_MS)
            } catch (e: RuntimeException) {
                Log.w("ConduitCalls", "couldn't open an answered call's chat", e)
                finish(DisconnectCause(DisconnectCause.ERROR))
                return false
            }
        }
        return true
    }

    /** Decline, from the phone's own call UI or the notification's Decline. */
    override fun onReject() {
        declineByUser()
    }

    fun declineByUser() {
        if (ended) return
        CallActionReceiver.report(context, ring, HermesCallOutcome.Declined)
        finish(DisconnectCause(DisconnectCause.REJECTED))
    }

    /** The call was ended from the phone's side, never answered here: a decline. */
    override fun onDisconnect() {
        if (ended) return
        if (!answered) CallActionReceiver.report(context, ring, HermesCallOutcome.Declined)
        finish(DisconnectCause(DisconnectCause.LOCAL))
    }

    /** It was withdrawn before it could ring (a timeout the phone kept, a lost connection). */
    override fun onAbort() {
        if (ended) return
        CallActionReceiver.report(context, ring, HermesCallOutcome.Missed)
        finish(DisconnectCause(DisconnectCause.MISSED))
    }

    /** Its 45 seconds ran out unanswered: missed, as the notification's alarm makes it. */
    fun missedByTimer() {
        if (ended || answered) return
        CallActionReceiver.report(context, ring, HermesCallOutcome.Missed)
        IncomingCalls(context).cancelRinging(ring)
        IncomingCalls(context).postMissed(ring)
        // The missed-call notification shares the id, so this end must not cancel it.
        finish(DisconnectCause(DisconnectCause.MISSED), cancelRinging = false)
    }

    /** The voice conversation it answered ended: the call ends too (LOCAL, as a hang-up by the user). */
    fun endFromVoice() {
        if (ended) return
        finish(DisconnectCause(DisconnectCause.LOCAL))
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION") // Telecom routing on API 26–33.
    override fun onCallAudioStateChanged(state: CallAudioState?) {
        legacyAudioState = state
        if (!ended && answered && Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE && state != null) {
            syncLegacyRoute(state)
        }
    }

    @Suppress("DEPRECATION")
    private fun syncLegacyRoute(state: CallAudioState) {
        val hasSpeaker = (state.supportedRouteMask and CallAudioState.ROUTE_SPEAKER) != 0
        if (!wantsSpeaker || !hasSpeaker || state.route == CallAudioState.ROUTE_SPEAKER) {
            ConduitCallManager.markAudioReady(this)
        } else if (!speakerRouteRequested) {
            speakerRouteRequested = true
            setAudioRoute(CallAudioState.ROUTE_SPEAKER)
        }
    }

    override fun onAvailableCallEndpointsChanged(availableEndpoints: List<CallEndpoint>) {
        this.availableEndpoints = availableEndpoints
        syncEndpoints()
    }

    override fun onCallEndpointChanged(callEndpoint: CallEndpoint) {
        reportedEndpoint = callEndpoint
        syncEndpoints()
    }

    private fun syncEndpoints() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || ended || !answered) return
        val speaker = availableEndpoints.firstOrNull { it.endpointType == CallEndpoint.TYPE_SPEAKER }
        if (!wantsSpeaker) {
            if (reportedEndpoint != null) ConduitCallManager.markAudioReady(this)
            return
        }
        if (reportedEndpoint?.endpointType == CallEndpoint.TYPE_SPEAKER ||
            (availableEndpoints.isNotEmpty() && speaker == null)
        ) {
            ConduitCallManager.markAudioReady(this)
        } else if (speaker != null && !speakerRouteRequested) {
            speakerRouteRequested = true
            requestCallEndpointChange(speaker, context.mainExecutor, object : OutcomeReceiver<Void, CallEndpointException> {
                override fun onResult(result: Void?) {
                    ConduitCallManager.markAudioReady(this@ConduitCallConnection)
                }

                override fun onError(error: CallEndpointException) {
                    Log.w("ConduitCalls", "couldn't switch call audio to speaker: ${error.message}")
                    ConduitCallManager.markAudioReady(this@ConduitCallConnection)
                }
            })
        }
    }

    private fun finish(cause: DisconnectCause, cancelRinging: Boolean = true) {
        if (ended) return
        _finished.value = true
        val how = when (cause.code) {
            DisconnectCause.LOCAL -> "ended"
            DisconnectCause.REJECTED -> "declined"
            DisconnectCause.MISSED -> "missed"
            else -> "failed, code ${cause.code}"
        }
        DiagTraces.call.note("Phone call $how")
        handler.removeCallbacks(launchWatchdog)
        ConduitCallManager.clearAudio(this)
        val wasCurrent = ConduitCallManager.unregister(this)
        setDisconnected(cause)
        destroy()
        if (cancelRinging && wasCurrent) IncomingCalls(context).cancelRinging(ring)
    }

    internal companion object {
        /** Hermes has no number: its address says the calling bot's name (`hermes://<bot>`). */
        const val HANDLE_SCHEME = "hermes"
        /** Ends the Telecom connection if startActivity is silently aborted (e.g. BAL / START_ABORTED). */
        const val LAUNCH_CONFIRM_TIMEOUT_MS = 5_000L
    }
}
