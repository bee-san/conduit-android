package app.conduit.android

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.conduit.android.ui.BiometricAuth
import app.conduit.android.ui.HeldSends
import app.conduit.android.ui.LockScreen
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import app.conduit.android.calls.AnsweredCall
import app.conduit.android.calls.ConduitCallManager
import app.conduit.android.calls.IncomingCalls
import app.conduit.android.computer.ComputerLink
import app.conduit.android.computer.ComputerLinkBus
import app.conduit.android.launch.AppShortcuts
import app.conduit.android.launch.AgentWidgetOpenBus
import app.conduit.android.launch.AgentWidgetProvider
import app.conduit.android.launch.BotLinkBus
import app.conduit.android.launch.CallBotAction
import app.conduit.android.launch.CallBotBus
import app.conduit.android.launch.ConduitBotLink
import app.conduit.android.launch.ConduitNewLink
import app.conduit.android.launch.ConduitSessionLink
import app.conduit.android.launch.NewChatLinkBus
import app.conduit.android.launch.SessionLinkBus
import app.conduit.android.launch.ShareDraftBus
import app.conduit.android.launch.ShareIntentReader
import app.conduit.android.launch.ThingLookupBus
import app.conduit.android.launch.WidgetLaunchBus
import app.conduit.android.launch.WidgetLaunchLink
import app.conduit.android.push.FeedReportTap
import app.conduit.android.push.NotificationActions
import app.conduit.android.push.PushNotifier
import app.conduit.android.push.PushTap
import app.conduit.android.push.PushTapBus
import app.conduit.android.push.TapChat
import app.conduit.android.push.clearPushTapExtras
import app.conduit.android.data.tr
import app.conduit.android.ui.AppLanguageController
import app.conduit.android.ui.AppNav
import app.conduit.android.ui.ConduitTheme
import app.conduit.android.ui.ConnectLink
import app.conduit.android.ui.ConnectLinkBus
import app.conduit.android.ui.LegacyWebViewCookies
import app.conduit.android.ui.theme.BackdropIdleTracker
import app.conduit.android.ui.UpdateInstallPermissionDialog
import app.conduit.android.voice.LiveCallService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private var unlocking = false
    private var incomingCall: AnsweredCall? = null

    /** The app language (Settings > Appearance > App language) decides the words and dates. */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguageController.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // edge-to-edge; insets handled in Compose
        enableEdgeToEdge()

        if (savedInstanceState != null) incomingCall = ConduitCallManager.answeredCall.value
        else handleIntent(intent)

        val app = application as? ConduitApp ?: return

        // resume-saved happens once in ConduitApp.onCreate (after the unlock
        // when the saved sign-in asks for one); here only choose start route
        setContent {
            ConduitTheme {
                val locked by app.appLock.locked.collectAsState()
                if (locked) {
                    LockScreen(
                        unavailable = !BiometricAuth.isAvailable(this),
                        onUnlock = ::promptUnlock,
                        onSignOut = ::signOutFromLock,
                    )
                } else {
                    // Read when the app opens, after any unlock: a sign-in that
                    // was cleared at the lock screen starts at Sign in.
                    AppNav(app = app, startSignedIn = app.conduitConnection.savedCredentials() != null)
                    UpdateInstallPermissionDialog(controller = app.appUpdater)
                }
            }
        }
    }

    /** Asks for the saved sign-in's unlock, then connects (iOS `unlockWithFaceID`, then `resumeSaved`). */
    private fun promptUnlock() {
        val app = application as ConduitApp
        if (unlocking || !app.appLock.locked.value) return
        if (!BiometricAuth.isAvailable(this)) return
        unlocking = true
        lifecycleScope.launch {
            val ok = try {
                BiometricAuth.authenticate(this@MainActivity, tr("Unlock Conduit"))
            } finally {
                unlocking = false
            }
            if (ok) {
                app.appLock.unlocked()
                app.credentialStore.load()?.let { app.connection.resumeSaved(it) }
                app.phoneSyncController.onAppOpened()
                app.appUpdater.onAppOpened()
            }
        }
    }

    /** The lock screen's way out when nothing can unlock: end the saved sign-in. */
    private fun signOutFromLock() {
        val app = application as ConduitApp
        ConduitCallManager.answeredCall.value?.let(ConduitCallManager::closeVoice)
        LegacyWebViewCookies.clearAll()
        HeldSends.clear()
        app.connection.signOut()
        app.chatShortcuts.clear()
        app.screenQuestions.discardAll()
        WidgetLaunchBus.consume()
        CallBotBus.consume()
        ThingLookupBus.consume()
        app.appLock.released()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            super.onTopResumedActivityChanged(isTopResumedActivity)
            (application as? ConduitApp)?.wake?.onTopResumedChanged(isTopResumedActivity)
        }
    }

    /** Set by a real stop: only a return from the background arms the quiet window. */
    private var enteredBackground = false

    /** Any touch or key restarts the backdrop drift's idle pause. */
    override fun onUserInteraction() {
        super.onUserInteraction()
        BackdropIdleTracker.noteInteraction()
    }

    /**
     * Back on screen: a socket that dropped while away is retried at once
     * instead of at the end of the reconnect backoff (iOS
     * `handleScenePhase(.active)` → `reconnectForRetry`), and the first
     * seconds of that reconnect stay quiet, as iOS `beginQuietReturn`
     * (AppState+ConnectionTimeline.swift:611-620). A dip that never left the
     * screen (a dialog, the notification shade) isn't a return.
     */
    override fun onResume() {
        super.onResume()
        BackdropIdleTracker.noteInteraction()
        val app = application as? ConduitApp ?: return
        val connection = app.connection
        if (enteredBackground) {
            enteredBackground = false
            connection.returnedFromBackground()
            app.liveTurnController.recheckActiveProfiles()
        }
        connection.foregrounded()
        app.screenQuestions.noteResumed()
        app.appUpdater.onAppResumed()
        // A cold launch asks at once; later returns keep the unlock (iOS holds it while running).
        if (app.appLock.locked.value) promptUnlock()
    }

    override fun onDestroy() {
        // Back out of the app leaves a live call running, as leaving its chat does.
        val goesOn = (application as? ConduitApp)?.liveCalls?.current?.let { it.answered === incomingCall && it.canMinimise } == true
        if (isFinishing && !goesOn) incomingCall?.let(ConduitCallManager::closeVoice)
        super.onDestroy()
    }

    override fun onStop() {
        super.onStop()
        enteredBackground = true
        val app = application as? ConduitApp ?: return
        // Off screen, nothing keeps quiet (iOS `endQuietReturn`,
        // AppState+ConnectionTimeline.swift:466).
        app.connection.enteredBackground()
        app.screenQuestions.noteStopped()
        app.liveTurnController.flushHeld()
    }

    private fun routeUri(uri: String) {
        ConnectLink.parse(uri)?.let { ConnectLinkBus.set(it) }
        // Conduit for desktop's codes (conduit://pair, conduit://signin), read by the camera app.
        ComputerLink.parse(uri)?.let { ComputerLinkBus.set(it) }
        // The widget, a launcher shortcut or a link: open, resume, New Chat, Talk.
        WidgetLaunchLink.parse(uri)?.let { WidgetLaunchBus.set(it) }
        // A chat by id (conduit://session/<id>?profile=<name>, #167), held until signed in.
        ConduitSessionLink.parse(uri)?.let { SessionLinkBus.set(it) }
        // A bot's canonical chat (conduit://bot/<profile>), held until signed in.
        ConduitBotLink.parse(uri)?.let { BotLinkBus.set(it) }
        // An agent-built widget's page (conduit://widget-agent/<id>).
        AgentWidgetProvider.parseWidgetPageLink(uri)?.let { AgentWidgetOpenBus.set(it) }
        // The new-chat link (conduit://new, with optional ?profile=<name> kept local to the route).
        ConduitNewLink.parse(uri)?.let { newLink ->
            val scoped = newLink.profile
            if (scoped != null) {
                NewChatLinkBus.set(scoped)
            } else {
                WidgetLaunchLink.create(app.conduit.android.launch.WidgetLaunchAction.NewChat)
                    ?.let { link -> WidgetLaunchBus.set(link) }
            }
        }
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null || intent.action == IncomingCalls.ACTION_SHOW_RING) return
        // Reopening a task from Recents replays its original launch intent; never re-trigger old taps or links.
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        if (intent.action == LiveCallService.ACTION_RETURN) {
            (application as? ConduitApp)?.liveCalls?.returnRequested?.value = true
            return
        }
        if (intent.action == IncomingCalls.ACTION_OPEN_ANSWERED_CALL) {
            val token = intent.getStringExtra(IncomingCalls.EXTRA_ANSWER_TOKEN)
            intent.removeExtra(IncomingCalls.EXTRA_ANSWER_TOKEN)
            val call = ConduitCallManager.consumeAnsweredCallToken(this, token) ?: return
            val connection = call.connection
            if (connection != null && ConduitCallManager.answeredCall.value?.connection === connection) return
            if (connection == null) IncomingCalls(this).cancelRinging(call.ring)
            val app = application as ConduitApp
            val session = call.sessionId
            val valid = session != null && session != NotificationActions.SURFACE_SESSION_ID &&
                app.conduitConnection.savedCredentials() != null &&
                call.belongsTo(app.pushService.signedInDashboardId()) &&
                ConduitCallManager.answeredCall.value == null
            if (!valid) call.close()
            else if (connection != null && !connection.answer(launch = false)) return
            else if (!ConduitCallManager.openVoice(call)) call.close()
            else incomingCall = call
            return
        }
        val dataUri = intent.data?.toString()
        if (dataUri != null) {
            if ((application as? ConduitApp)?.phoneSyncController?.onShortcutCallback(dataUri) == true) {
                intent.data = null
                return
            }
            routeUri(dataUri)
        } else {
            // Assistant GET_THING fallback when launched with thingName extra and no shortcut URI.
            intent.getStringExtra(AppShortcuts.EXTRA_THING_NAME)?.trim()?.takeIf { it.isNotEmpty() }?.let { thingName ->
                intent.removeExtra(AppShortcuts.EXTRA_THING_NAME)
                val matchedUri = AppShortcuts.resolvePublishedThingUri(this, thingName)
                if (matchedUri != null) routeUri(matchedUri) else ThingLookupBus.set(thingName)
            }
        }
        // Call a Bot: conduit://widget/v1/call?profile=<name> or CALL_BOT/CREATE_CALL.
        CallBotAction.fromIntent(intent)?.let { request ->
            CallBotBus.set(request)
            intent.action = Intent.ACTION_MAIN
            intent.removeExtra(CallBotAction.EXTRA_PROFILE)
        }
        if (dataUri != null) intent.data = null
        // The share sheet: the files are copied now, while the sender's read permission lasts.
        if (ShareIntentReader.isShare(intent)) {
            val shared = intent
            val context = applicationContext
            (application as ConduitApp).appScope.launch(Dispatchers.IO) {
                ShareIntentReader.read(context, shared)?.let { ShareDraftBus.set(it) }
            }
            // A handled share is not read again when the activity is recreated.
            intent.action = Intent.ACTION_MAIN
        }
        if (intent.hasExtra(PushNotifier.EXTRA_NOTIFICATION_ID)) {
            val tappedId = intent.getIntExtra(PushNotifier.EXTRA_NOTIFICATION_ID, 0)
            val tappedTag = intent.getStringExtra(PushNotifier.EXTRA_NOTIFICATION_TAG)
            intent.removeExtra(PushNotifier.EXTRA_NOTIFICATION_ID)
            intent.removeExtra(PushNotifier.EXTRA_NOTIFICATION_TAG)
            (application as? ConduitApp)?.pushNotifier?.tracker?.remove(tappedId, tappedTag)
            if (tappedTag == null) {
                (application as? ConduitApp)?.liveTurnController?.onNotificationTapped(tappedId)
            }
        }
        // A notification's tap names the chat it opens (iOS routes it to the
        // same conversation); AppNav opens it once signed in.
        val session = intent.getStringExtra(PushNotifier.EXTRA_SESSION_ID)?.trim()
        if (!session.isNullOrEmpty()) {
            PushTapBus.set(
                PushTap(
                    sessionId = session,
                    profile = intent.getStringExtra(PushNotifier.EXTRA_PROFILE),
                    type = intent.getStringExtra(PushNotifier.EXTRA_TYPE),
                    durableSessionId = intent.getStringExtra(PushNotifier.EXTRA_DURABLE_SESSION_ID),
                    hasDecision = intent.getBooleanExtra(PushNotifier.EXTRA_HAS_DECISION, false),
                    hasCall = intent.getBooleanExtra(PushNotifier.EXTRA_HAS_CALL, false),
                    alternateSessionIds = TapChat.sanitizeAlternates(
                        session,
                        intent.getStringArrayListExtra(PushNotifier.EXTRA_ALTERNATE_SESSION_IDS)
                            .orEmpty()
                            .filterNotNull(),
                    ),
                    workRef = intent.getStringExtra(PushNotifier.EXTRA_WORK_REF),
                    roomId = intent.getStringExtra(PushNotifier.EXTRA_ROOM_ID),
                    decision = intent.getStringExtra(PushNotifier.EXTRA_DECISION)?.let { text ->
                        runCatching {
                            kotlinx.serialization.json.Json.parseToJsonElement(text) as? kotlinx.serialization.json.JsonObject
                        }.getOrNull()
                    },
                    command = intent.getStringExtra(PushNotifier.EXTRA_COMMAND),
                    description = intent.getStringExtra(PushNotifier.EXTRA_DESCRIPTION),
                    feedReport = FeedReportTap.of(
                        intent.getStringExtra(PushNotifier.EXTRA_FEED_ID),
                        intent.getStringExtra(PushNotifier.EXTRA_REPORT_ID),
                        intent.getStringExtra(PushNotifier.EXTRA_TAP_DASHBOARD_ID),
                    ),
                ),
            )
            intent.clearPushTapExtras()
        }
    }
}
