package app.conduit.android.calls

import app.conduit.android.data.DiagTraces
import app.conduit.android.data.tr
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.util.Log
import app.conduit.android.push.ChatAlternateIds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A call from Hermes as a real Android call, ported from the CallKit half of
 * iOS `HermesNativeCalls` (`CXProvider`/`CXCallController`): one self-managed
 * `PhoneAccount` named Hermes, whose connections are the ringing calls.
 * Answering, declining and ending go through the phone's own call UI and
 * [ConduitConnectionService]'s connection; when the phone won't take the call
 * (no permission, no registration, a second call), [addIncomingCall] says so
 * and [IncomingCalls] rings its notification instead, as it did before.
 *
 * A self-managed account, on purpose (iOS' CallKit is the system's provider
 * instead): the app shows the ringing UI and runs the audio itself, and the
 * phone still hands the call to Bluetooth, the car and the call log.
 */
object ConduitCallManager {

    private const val TAG = "ConduitCalls"
    private const val ACCOUNT_ID = "hermes"
    private const val LABEL = "Hermes"

    /** The calls ringing or on, by their notification id (the id a call's buttons share). */
    private val connections = HashMap<Int, ConduitCallConnection>()

    private data class CallAudio(val connection: ConduitCallConnection, val pending: Boolean)
    private val callAudio = MutableStateFlow<CallAudio?>(null)

    /** Single-use in-process handoffs for the exported MainActivity. */
    private val answerTokens = HashMap<String, AnsweredCall>()
    private val _answeredCall = MutableStateFlow<AnsweredCall?>(null)
    internal val answeredCall = _answeredCall.asStateFlow()

    internal fun openVoice(call: AnsweredCall): Boolean {
        // The host may refuse the first id; the chat then opens by another (#394).
        call.sessionId?.let { ChatAlternateIds.put(it, call.ring.call.sessionIds) }
        return (call.isLive && _answeredCall.compareAndSet(null, call))
            .also { DiagTraces.call.note(if (it) "Opening the call's chat" else "Call is over or another is open") }
    }

    internal fun closeVoice(call: AnsweredCall) {
        if (_answeredCall.compareAndSet(call, null)) {
            DiagTraces.call.note("Voice closed")
            call.close()
        }
    }

    @Volatile
    private var registered = false

    /**
     * Rings [ring] as a real call. False when the phone won't take it, so the
     * caller falls back to the notification ring (a denial, a refused
     * connection, or no Telecom at all must never lose the call).
     */
    fun addIncomingCall(context: Context, ring: IncomingCalls.Ring): Boolean {
        // The same call again while it rings or is on: one connection, not two.
        if (live(ring.notificationId) != null) return true
        val telecom = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager ?: return false
        return try {
            val handle = phoneAccountHandle(context)
            if (!ensureAccount(context, telecom, handle)) return false
            if (!telecom.isIncomingCallPermitted(handle)) {
                Log.w(TAG, "this phone doesn't allow Hermes' incoming calls right now")
                return false
            }
            telecom.addNewIncomingCall(handle, ring.toBundle())
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "no permission to ring a real call", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "the phone refused a real call", e)
            false
        }
    }

    /** The exact ring a notification action refers to, if Telecom is still handling it. */
    internal fun connectionFor(ring: IncomingCalls.Ring): ConduitCallConnection? =
        live(ring.notificationId)?.takeIf { it.ring == ring }

    /** Whether a Hermes Telecom connection is currently registered (ringing or active). */
    fun hasActiveTelecomCall(): Boolean =
        synchronized(connections) { connections.isNotEmpty() }

    /** Whether a Hermes Telecom call or any other phone call is active. */
    fun hasActiveCall(context: Context? = null): Boolean =
        hasActiveTelecomCall() ||
            (context != null && IncomingCalls(context).inCall())

    internal fun hasAnsweredTelecomCall(): Boolean = callAudio.value != null

    internal fun markAudioPending(connection: ConduitCallConnection) {
        callAudio.value = CallAudio(connection, pending = true)
    }

    internal fun markAudioReady(connection: ConduitCallConnection) {
        callAudio.update { if (it?.connection === connection && it.pending) it.copy(pending = false) else it }
    }

    internal fun clearAudio(connection: ConduitCallConnection) {
        callAudio.update { if (it?.connection === connection) null else it }
    }

    internal fun issueAnsweredCallToken(call: AnsweredCall): String {
        val token = java.util.UUID.randomUUID().toString()
        synchronized(answerTokens) {
            val cutoff = android.os.SystemClock.elapsedRealtime() - CallPlan.UNANSWERED_AFTER_MILLIS
            // Keep tokens for live Telecom connections past the alarm cutoff;
            // unregister() removes them once the connection finishes.
            answerTokens.values.removeAll { !it.isLive || (it.connection == null && it.issuedAt < cutoff) }
            answerTokens[token] = call
        }
        return token
    }

    internal fun consumeAnsweredCallToken(context: Context, token: String?): AnsweredCall? {
        val call = synchronized(answerTokens) { answerTokens.remove(token) } ?: return null
        val connection = call.connection
        val current = if (connection != null) {
            !connection.finished.value && live(call.ring.notificationId) === connection
        } else {
            call.ringKey?.let { IncomingCalls(context).ringingSince(call.ring.notificationId, it) } != null
        }
        return call.takeIf { current }
    }

    /**
     * Captures the pending route at the start of a listen attempt. A timeout
     * lets this same call continue. Replacement or disconnect abandons the attempt.
     */
    internal fun pendingAudioWait(timeoutMs: Long = AUDIO_READY_TIMEOUT_MS): (suspend () -> Boolean)? {
        val pending = callAudio.value?.takeIf { it.pending } ?: return null
        return {
            withTimeoutOrNull(timeoutMs) { callAudio.first { it != pending } }
                ?: markAudioReady(pending.connection)
            callAudio.value?.connection === pending.connection && !pending.connection.finished.value
        }
    }

    private const val AUDIO_READY_TIMEOUT_MS = 1_500L

    private fun live(callId: Int): ConduitCallConnection? = synchronized(connections) { connections[callId] }

    internal fun register(callId: Int, connection: ConduitCallConnection) {
        synchronized(connections) { connections[callId] = connection }
    }

    internal fun unregister(connection: ConduitCallConnection): Boolean {
        _answeredCall.value?.takeIf { it.connection === connection }?.let(::closeVoice)
        synchronized(answerTokens) { answerTokens.values.removeAll { it.connection === connection } }
        return synchronized(connections) { connections.remove(connection.ring.notificationId, connection) }
    }

    private fun phoneAccountHandle(context: Context): PhoneAccountHandle =
        PhoneAccountHandle(ComponentName(context, ConduitConnectionService::class.java), ACCOUNT_ID)

    /** Registers Hermes' account once: a self-managed one, so the app rings and answers its calls itself. */
    @Suppress("DEPRECATION") // The icon on the builder is the one phones draw beside the account.
    private fun ensureAccount(context: Context, telecom: TelecomManager, handle: PhoneAccountHandle): Boolean {
        if (registered) return true
        val account = PhoneAccount.builder(handle, LABEL)
            .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
            .setIcon(Icon.createWithResource(context.applicationContext, app.conduit.android.R.drawable.ic_stat_conduit))
            .setShortDescription(tr("Calls from Hermes"))
            .build()
        telecom.registerPhoneAccount(account)
        registered = true
        return true
    }
}

/** One accepted answer, shared by its launch, voice sheet and window lifetime. */
class AnsweredCall internal constructor(
    internal val ring: IncomingCalls.Ring,
    internal val ringKey: String?,
    internal val connection: ConduitCallConnection?,
) {
    internal val issuedAt = android.os.SystemClock.elapsedRealtime()
    internal fun belongsTo(dashboardId: String?) = !dashboardId.isNullOrBlank() && ring.dashboardId == dashboardId

    internal val sessionId = ring.sessionId?.trim()?.takeIf { it.isNotEmpty() }

    private val _closed = MutableStateFlow(false)
    internal val closed = _closed.asStateFlow()
    internal val isLive get() = !closed.value && connection?.finished?.value != true

    internal fun close() {
        _closed.value = true
        connection?.endFromVoice()
    }
}
