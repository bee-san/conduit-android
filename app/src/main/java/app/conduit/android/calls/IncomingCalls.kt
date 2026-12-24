package app.conduit.android.calls

import app.conduit.android.data.DiagTraces
import app.conduit.android.data.tr
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import app.conduit.android.MainActivity
import app.conduit.android.data.HermesCallPrefs
import app.conduit.android.proto.HermesCallCopy
import app.conduit.android.proto.HermesCallRequest
import app.conduit.android.proto.HermesTestCallResult
import app.conduit.android.push.NotificationCopy
import app.conduit.android.push.PushNotifier

/**
 * Hermes calls you, on Android: a call from Hermes is a real Android call, a
 * self-managed Telecom connection under Hermes' own phone account
 * ([ConduitCallManager], [ConduitConnectionService]), so the phone rings it,
 * answers it and hands it to Bluetooth and the car the way it does any call.
 * Answering opens the call's chat and starts its voice conversation, which is
 * what CallKit's answer does on iOS (`HermesNativeCalls.swift`).
 *
 * What differs from iOS, on purpose:
 * - The account is self-managed: the app draws the ringing UI (this class'
 *   `showRingingUi`, a high-priority `CallStyle` notification with a
 *   full-screen intent) and runs the call's audio. iOS' CallKit is the
 *   system's provider instead, so it draws the ring itself.
 * - Where the phone won't take a self-managed call (no permission, a refused
 *   registration, another call), the notification rings the call and Answer
 *   still opens the chat and starts its voice conversation.
 * - Do Not Disturb follows the notification channel, as a Focus does on iOS.
 */
class IncomingCalls(private val context: Context, private val prefs: HermesCallPrefs = HermesCallPrefs(context)) {

    /** One call, as the notification, its buttons and the Telecom connection carry it. */
    data class Ring(
        val call: HermesCallRequest,
        val botName: String,
        /** The chat the call is about: its stored id, else its session id. */
        val sessionId: String?,
        val profile: String?,
        /** The dashboard the push is from, so only the signed-in one is told of a decline. */
        val dashboardId: String?,
        /** What the notification says under the title; null with previews off. */
        val line: String?,
        val sentAtMillis: Long?,
    ) {
        val isTest: Boolean
            get() = sessionId == HermesTestCallResult.TEST_SESSION_ID || call.sessionIds == listOf(HermesTestCallResult.TEST_SESSION_ID)

        /** The id a call's notification, alarms, buttons and connection share. */
        val notificationId: Int
            get() = ("call|" + call.id.ifEmpty { (sessionId ?: "") + "|" + (sentAtMillis ?: 0L) }).hashCode() and 0x7fffffff

        /** The call's fields as extras: an intent's, or the Bundle Telecom rings it with. */
        internal fun toExtras(): Map<String, Any?> = mapOf(
            X_CALL_ID to call.id,
            X_KIND to call.kind?.wire,
            X_TITLE to call.title,
            X_REASON to call.reason,
            X_SESSIONS to call.sessionIds.toTypedArray(),
            X_BOT to botName,
            X_SESSION to sessionId,
            X_PROFILE to profile,
            X_DASHBOARD to dashboardId,
            X_LINE to line,
            X_SENT_AT to (sentAtMillis ?: -1L),
        )

        fun toIntent(intent: Intent): Intent = intent.apply {
            for ((key, value) in toExtras()) when (value) {
                null -> Unit
                is String -> putExtra(key, value)
                is Array<*> -> putExtra(key, value.filterIsInstance<String>().toTypedArray())
                is Long -> putExtra(key, value)
            }
        }

        /** The extras `TelecomManager.addNewIncomingCall` carries to the connection, read back by [fromBundle]. */
        fun toBundle(): Bundle = toIntent(Intent()).extras ?: Bundle()

        companion object {
            private const val X_CALL_ID = "app.conduit.android.call.id"
            private const val X_KIND = "app.conduit.android.call.kind"
            private const val X_TITLE = "app.conduit.android.call.title"
            private const val X_REASON = "app.conduit.android.call.reason"
            private const val X_SESSIONS = "app.conduit.android.call.sessions"
            private const val X_BOT = "app.conduit.android.call.bot"
            private const val X_SESSION = "app.conduit.android.call.session"
            private const val X_PROFILE = "app.conduit.android.call.profile"
            private const val X_DASHBOARD = "app.conduit.android.call.dashboard"
            private const val X_LINE = "app.conduit.android.call.line"
            private const val X_SENT_AT = "app.conduit.android.call.sent_at"

            fun fromIntent(intent: Intent): Ring = fromExtras { intent.extras?.get(it) }

            fun fromBundle(bundle: Bundle): Ring = fromExtras { bundle.get(it) }

            /** Reads a call out of extras, whatever carries them (an intent, a Bundle, a test's map). */
            internal fun fromExtras(get: (String) -> Any?): Ring {
                val kind = (get(X_KIND) as? String)?.let { wire -> HermesCallRequest.Kind.values().firstOrNull { it.wire == wire } }
                return Ring(
                    call = HermesCallRequest(
                        id = get(X_CALL_ID) as? String ?: "",
                        kind = kind,
                        title = get(X_TITLE) as? String,
                        sessionIds = (get(X_SESSIONS) as? Array<*>)?.filterIsInstance<String>().orEmpty(),
                        reason = get(X_REASON) as? String,
                    ),
                    botName = get(X_BOT) as? String ?: HermesCallCopy.DEFAULT_NAME,
                    sessionId = get(X_SESSION) as? String,
                    profile = get(X_PROFILE) as? String,
                    dashboardId = get(X_DASHBOARD) as? String,
                    line = get(X_LINE) as? String,
                    sentAtMillis = (get(X_SENT_AT) as? Long)?.takeIf { it >= 0 },
                )
            }
        }
    }

    /** Whether the phone is already in a call (any app's, voice or video): a second one doesn't ring over it. */
    fun inCall(): Boolean {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION
    }

    /**
     * Plays a call's push: rings it as a real call (a Telecom connection), or
     * as the notification where the phone won't take one; posts what stands in
     * for the ring. Returns false when the call should be drawn as the ordinary
     * "wants to talk" notification (ring is off).
     */
    fun handle(ring: Ring, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val plan = CallPlan.plan(
            sentAtMillis = ring.sentAtMillis,
            nowMillis = nowMillis,
            ringsLikeCall = prefs.ringsLikeCall,
            inCall = inCall(),
            holdCalls = app.conduit.android.phone.PhoneSyncHooks.shouldHoldIncomingCalls?.invoke() == true,
        )
        if (ConduitCallManager.answeredCall.value == null) DiagTraces.call.begin(if (ring.isTest) "test call" else "call from Hermes")
        DiagTraces.call.note("Call arrived: ${plan.name}")
        return when (plan) {
            CallPlan.Ring -> {
                // A real call first, so answering starts its voice; the phone
                // refusing one degrades to the notification ring, never silence.
                if (ConduitCallManager.addIncomingCall(context, ring)) {
                    DiagTraces.call.note("Rings as a phone call")
                    true
                } else {
                    DiagTraces.call.note("Rings as a notification")
                    showRingingUi(ring)
                    true
                }
            }
            CallPlan.Missed, CallPlan.Busy -> { postMissed(ring); reportMissed(ring); true }
            CallPlan.Notify -> false
        }
    }

    /**
     * Posts the ringing notification: the channel and its tone, Answer and
     * Decline, the full-screen intent and the alarms that make it missed.
     * [viaTelecom] when a self-managed connection answers it (from
     * [ConduitConnectionService.onShowIncomingCallUi]): real calls still launch
     * [MainActivity] directly with a single-use token (no broadcast trampoline)
     * and activate [connection] once opened.
     */
    fun showRingingUi(ring: Ring, viaTelecom: Boolean = false, connection: ConduitCallConnection? = null) {
        val channel = ensureRingChannel(prefs.ringtoneFor(ring.profile))
        val id = ring.notificationId
        val ringKey = java.util.UUID.randomUUID().toString()
        val caller = Person.Builder().setName(ring.botName).setImportant(true).build()
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        // Test calls show a toast and hang up without launching an Activity, so
        // they stay broadcasts. Real calls (Telecom or fallback) open MainActivity
        // directly to avoid Android 12+ notification trampoline blocks.
        val answer = if (ring.isTest) {
            val action = if (viaTelecom) CallActionReceiver.ACTION_ANSWER else CallActionReceiver.ACTION_TEST_ANSWER
            PendingIntent.getBroadcast(context, id + 1, actionIntent(ring, ringKey, action), pendingFlags)
        } else {
            PendingIntent.getActivity(
                context, id + 1,
                answerIntent(ring, ringKey, connection ?: if (viaTelecom) ConduitCallManager.connectionFor(ring) else null),
                pendingFlags,
            )
        }
        val fullScreen = PendingIntent.getActivity(
            context, id + 6, activityIntent().setAction(ACTION_SHOW_RING), pendingFlags,
        )
        val decline = PendingIntent.getBroadcast(
            context, id + 2, actionIntent(ring, ringKey, CallActionReceiver.ACTION_DECLINE), pendingFlags,
        )
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(app.conduit.android.R.drawable.ic_stat_conduit)
            .setContentTitle(NotificationCopy.callTitle(ring.botName))
            .setContentText(ring.line ?: "Tap to answer.")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setWhen(System.currentTimeMillis())
            .setContentIntent(answer)
            .addExtras(Bundle().apply {
                putString(EXTRA_RING_KEY, ringKey)
                putLong(EXTRA_RING_START, android.os.SystemClock.elapsedRealtime())
            })
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(caller, decline, answer))
            .addPerson(caller)
            .setFullScreenIntent(fullScreen, true)
        val notification = builder.build().apply { flags = flags or Notification.FLAG_INSISTENT }
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (e: SecurityException) {
            return // POST_NOTIFICATIONS wasn't granted: nothing can ring.
        } catch (e: IllegalArgumentException) {
            Log.w("ConduitCalls", "the system refused a call's notification", e)
            return // A notification the system won't post must not crash the push.
        }
        schedule(ring, ringKey, CallActionReceiver.ACTION_TIMEOUT, CallPlan.UNANSWERED_AFTER_MILLIS, id + 3)
        // Android may deliver that alarm half a minute late, so a running app ends the ring on time itself.
        val timeout = actionIntent(ring, ringKey, CallActionReceiver.ACTION_TIMEOUT)
        val app = context.applicationContext
        Handler(Looper.getMainLooper()).postDelayed({ app.sendBroadcast(timeout) }, CallPlan.UNANSWERED_AFTER_MILLIS)
        prefs.autoAnswer(ring.profile).delayMillis?.let { scheduleAutoAnswer(ring, ringKey, it) }
    }

    /** Takes a call's ringing notification down (a Telecom connection answered or ended it). */
    fun cancelRinging(ring: Ring) {
        NotificationManagerCompat.from(context).cancel(ring.notificationId)
    }

    private fun activityIntent() = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }

    /** The direct activity launch for a real Answer, with a single-use handoff. */
    internal fun answerIntent(ring: Ring, ringKey: String? = null, connection: ConduitCallConnection? = null): Intent =
        activityIntent().setAction(ACTION_OPEN_ANSWERED_CALL).apply {
            putExtra(EXTRA_ANSWER_TOKEN, ConduitCallManager.issueAnsweredCallToken(AnsweredCall(ring, ringKey, connection)))
        }

    internal fun scheduleAutoAnswer(ring: Ring, ringKey: String, delay: Long) =
        schedule(ring, ringKey, CallActionReceiver.ACTION_AUTO_ANSWER, delay, ring.notificationId + 4)

    internal fun ringingSince(notificationId: Int, ringKey: String): Long? =
        notifications.activeNotifications.firstOrNull {
            it.id == notificationId && it.tag == null && it.notification.extras.getString(EXTRA_RING_KEY) == ringKey
        }?.notification?.extras?.getLong(EXTRA_RING_START)

    private val notifications get() = context.getSystemService(NotificationManager::class.java)

    private fun actionIntent(ring: Ring, ringKey: String, action: String): Intent =
        ring.toIntent(Intent(context, CallActionReceiver::class.java).setAction(action))
            .putExtra(EXTRA_RING_KEY, ringKey)

    /** "Missed call from Hermes", with Call Back and Open Chat (iOS missed-call notification). */
    fun postMissed(ring: Ring) {
        val channel = ensureMissedChannel()
        val id = ring.notificationId
        val open = PendingIntent.getActivity(
            context, id + 5,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                ring.sessionId?.takeIf { !ring.isTest }?.let {
                    putExtra(PushNotifier.EXTRA_SESSION_ID, it)
                    // The host may refuse the first id; the chat then opens by another (#394).
                    putStringArrayListExtra(PushNotifier.EXTRA_ALTERNATE_SESSION_IDS, ArrayList(ring.call.sessionIds))
                }
                ring.profile?.let { putExtra(PushNotifier.EXTRA_PROFILE, it) }
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(app.conduit.android.R.drawable.ic_stat_conduit)
            .setContentTitle(HermesCallCopy.missedCallTitle(ring.botName))
            .setContentText(ring.line ?: HermesCallCopy.outcome(ring.call.kind, ring.call.title, ring.botName))
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setAutoCancel(true)
            .setContentIntent(open)
            .addExtras(
                PushNotifier.buildTrackingExtras(
                    app.conduit.android.push.NotificationTracker.ActiveEntry(
                        notificationId = id,
                        type = app.conduit.android.push.NotificationTracker.TYPE_CALL_MISSED,
                        profile = ring.profile,
                        sessionIds = (ring.call.sessionIds + listOfNotNull(ring.sessionId)).toSet(),
                        dashboardId = ring.dashboardId,
                    ),
                ),
            )
            .setWhen(ring.sentAtMillis ?: System.currentTimeMillis())
        if (!ring.isTest) {
            builder.addAction(0, HermesCallCopy.CALL_BACK_ACTION, open)
            builder.addAction(0, HermesCallCopy.OPEN_CHAT_ACTION, open)
        }
        try {
            NotificationManagerCompat.from(context).notify(id, builder.build())
        } catch (e: SecurityException) {
            // Same as a push without POST_NOTIFICATIONS.
        }
    }

    /** Tells the host a call went unanswered, so Hermes hears it in that chat's next turn. */
    fun reportMissed(ring: Ring) = CallActionReceiver.report(context, ring, app.conduit.android.proto.HermesCallOutcome.Missed)

    private fun schedule(ring: Ring, ringKey: String, action: String, afterMillis: Long, requestCode: Int) {
        val alarms = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pending = PendingIntent.getBroadcast(
            context, requestCode,
            actionIntent(ring, ringKey, action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, android.os.SystemClock.elapsedRealtime() + afterMillis, pending)
    }

    /**
     * Creates the default-tone ring and missed-call channels at startup, so
     * they exist in Android Settings before the first call rings. Per-tone
     * channels stay lazy-created at ring time via [ensureRingChannel]; an
     * existing channel keeps the person's own settings (Android locks a
     * channel's sound and importance after creation).
     */
    fun ensureStartupChannels() {
        ensureRingChannel(null)
        ensureMissedChannel()
    }

    /** One ringing channel per tone: a channel's sound can't change once created. */
    private fun ensureRingChannel(tone: String?): String {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val uri: Uri = tone?.let(Uri::parse) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val id = ringChannelId(tone)
        if (manager.getNotificationChannel(id) == null) {
            val channel = NotificationChannel(id, tr("Calls from Hermes"), NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Rings like a phone call when Hermes calls you."
                setSound(
                    uri,
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 700, 500, 700, 500)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(channel)
        }
        return id
    }

    private fun ensureMissedChannel(): String {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(MISSED_CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(MISSED_CHANNEL, "Missed calls from Hermes", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Calls from Hermes you didn't answer."
                },
            )
        }
        return MISSED_CHANNEL
    }

    companion object {
        const val MISSED_CHANNEL = "calls-missed"

        internal const val ACTION_SHOW_RING = "app.conduit.android.call.SHOW_RING"
        internal const val ACTION_OPEN_ANSWERED_CALL = "app.conduit.android.call.OPEN_ANSWERED_CALL"
        private const val EXTRA_RING_START = "app.conduit.android.call.ring_start"
        internal const val EXTRA_RING_KEY = "app.conduit.android.call.ring_key"
        internal const val EXTRA_ANSWER_TOKEN = "app.conduit.android.call.answer_token"

        /** The ring channel's id for a tone; null (the phone's default) is `calls-default`. */
        fun ringChannelId(tone: String?): String = if (tone == null) "calls-default" else "calls-" + Integer.toHexString(tone.hashCode())

        /** Reads a call's details out of a verified `call.requested` push; null when it carries none to ring with. */
        fun ringFor(
            content: kotlinx.serialization.json.JsonObject,
            routing: kotlinx.serialization.json.JsonObject?,
            payload: kotlinx.serialization.json.JsonObject,
            showPreviews: Boolean,
        ): Ring? {
            val call = HermesCallRequest.parse(content["call"], HermesCallRequest.TYPE) ?: return null
            fun field(o: kotlinx.serialization.json.JsonObject?, key: String) =
                (o?.get(key) as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotEmpty() }
            val name = NotificationCopy.botName(content)
            val callObject = content["call"] as? kotlinx.serialization.json.JsonObject
            return Ring(
                call = call,
                botName = name,
                sessionId = field(routing, "stored_session_id") ?: field(routing, "session_id") ?: call.sessionIds.firstOrNull(),
                profile = field(routing, "profile"),
                dashboardId = field(routing, "dashboard_id"),
                line = if (showPreviews) callObject?.let { NotificationCopy.callLine(it, name) } else null,
                sentAtMillis = CallPlan.sentAtMillis(payload),
            )
        }
    }
}

/** The tone a bot's calls ring with, as Settings names it: the phone's own title for the picked sound. */
fun ringtoneTitle(context: Context, tone: String?): String {
    val uri = tone?.let(Uri::parse) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
    return runCatching { RingtoneManager.getRingtone(context, uri)?.getTitle(context) }.getOrNull()
        ?: if (tone == null) "Default ringtone" else tr("Custom")
}
