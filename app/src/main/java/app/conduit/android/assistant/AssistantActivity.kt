package app.conduit.android.assistant

import android.Manifest
import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.*
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.*
import app.conduit.android.ConduitApp
import app.conduit.android.MainActivity
import app.conduit.android.data.*
import app.conduit.android.launch.VoiceSettingsLinkBus
import app.conduit.android.net.runCatchingDashboard
import app.conduit.android.proto.Role
import app.conduit.android.push.VisibleChat
import app.conduit.android.ui.*
import app.conduit.android.voice.ReplyPlayback
import app.conduit.android.voice.ReplySpeaker
import app.conduit.android.voice.ReplyState
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

enum class AssistantMode { Voice, Keyboard }
enum class AssistantGate { Checking, SignedOut, Locked, Ready }
internal data class AssistantSession(
    val chat: ChatViewModel, val profile: String,
    /** Already speaking, when the reply came back from Conduit's own chat. */
    val speech: AssistantSpeech? = null,
)

private const val MAX_SCREENSHOT_EDGE = 1920
private const val SCREENSHOT_QUALITY = 85
/** How long an answer is waited for out of sight: one Hermes is working on, and one that never got going. */
private const val BUSY_WAIT_MS = 10 * 60_000L
private const val IDLE_WAIT_MS = 30_000L
private val PROFILE_TOKEN = Regex("[A-Za-z0-9_.:-]{1,128}")

/** Test seam; production leaves all hooks null and uses the real ConduitApp. */
internal object AssistantActivityTestHooks {
    @Volatile var signedIn: Boolean? = null
    @Volatile var locked: Boolean? = null
    @Volatile var appLockEnabled: Boolean? = null
    @Volatile var keyguardLocked: Boolean? = null
    @Volatile var contextStore: AssistantContextStore? = null
    @Volatile var biometric: (suspend (FragmentActivity, String) -> Boolean)? = null
    @Volatile var onVisibleChat: ((profile: String, sessionIds: Set<String>) -> Unit)? = null
    @Volatile var onVisibleChatCleared: (() -> Unit)? = null
    @Volatile var onAdoptSpeech: ((messageId: String, text: String, speaker: ReplySpeaker) -> Boolean)? = null

    fun reset() {
        signedIn = null; locked = null; appLockEnabled = null; keyguardLocked = null
        contextStore = null; biometric = null; onVisibleChat = null; onVisibleChatCleared = null; onAdoptSpeech = null
    }
}

/**
 * Translucent assistant overlay enforcing sign-in, App Lock, and Keyguard policy over the shared chat stack.
 * Left while a reply is held or on its way, it isn't closed but waits behind the other apps, and the reply carries on.
 */
class AssistantActivity : FragmentActivity() {
    private val app get() = application as? ConduitApp
    private val keyguard get() = getSystemService(KeyguardManager::class.java)
    internal val assistantPrefs by lazy { app?.assistantPrefs ?: AssistantPrefs(applicationContext) }
    internal val contextStore get() = AssistantActivityTestHooks.contextStore ?: app?.assistantContext

    private var _gate by mutableStateOf(AssistantGate.Checking)
    internal var gate: AssistantGate
        get() = _gate
        set(value) { _gate = value; syncKeepScreenOn() }
    private var _session by mutableStateOf<AssistantSession?>(null)
    internal var session: AssistantSession?
        get() = _session
        set(value) { _session = value; syncVisibleChat() }
    internal var loadingConversation by mutableStateOf(false)
    internal var errorMessage by mutableStateOf<String?>(null)
    internal var profiles by mutableStateOf<List<String>>(emptyList())
    internal var lockScreenMode by mutableStateOf(false)
    internal var unlocking by mutableStateOf(false)
    internal var sendingPrompt by mutableStateOf(false)
    internal var token by mutableStateOf<String?>(null)
    internal var launchGeneration by mutableIntStateOf(0)
    /** How often this chat was come back to. */
    internal var returns by mutableIntStateOf(0); private set

    private var prepareJob: Job? = null
    private var visibleOwner: ChatViewModel? = null
    private var visibleChatJob: Job? = null
    private var visibleChatStarted = false
    private var voiceHeld = false
    private var receiverRegistered = false
    private var launchId = UUID.randomUUID().toString()
    @Volatile internal var activeDictation: AssistantDictationController? = null
    /** [activeDictation] in voice mode. In the keyboard view it runs only for the bubble. */
    @Volatile internal var bubbleDictation: AssistantDictationController? = null
    @Volatile internal var activeSpeech: AssistantSpeech? = null
    @Volatile internal var activeTurn: AssistantTurn? = null

    /** Waiting behind the other apps with a chat to come back to. */
    internal var isAway = false; private set
    /** Shrinking into the bubble, which is there from the start. */
    private var isLeaving = false
    private var awayJob: Job? = null
    private var needsYou = false
    /** A card waits to be seen. One for a change to the phone doesn't stop Hermes, so it isn't in [needsYou]. */
    private val hasCard get() = needsYou || app?.phoneSyncController?.prompts?.value?.isNotEmpty() == true
    /** Something is in front of it, though Android may not call it stopped yet. */
    private var isBehind = false
    private var asksToUnlock = false
    /** Minimise faded the overlay out, so the way back fades it in. */
    private var reopens = false
    private var wakePaused = false
    private val hasReply get() = activeSpeech?.isHeld == true || activeTurn?.isWaiting == true
    private val keepsChat get() = (hasReply || leavesBubble) && gate == AssistantGate.Ready && !lockScreenMode && session != null && !isFinishing

    internal var bubble: AssistantBubble? = null; private set
    internal var bubbleAllowed by mutableStateOf(false); private set
    /** With the bubble on, a chat with something in it stays within reach. */
    internal val leavesBubble get() = bubbleAllowed && session?.chat?.state?.value?.messages?.isNotEmpty() == true
    private var bubbleState = ReplyState.None
    private var answerReady = false
    private var stoppedByPerson = false
    /** From a tap on the bubble until Android answers whether it can listen. */
    private var isOpeningMic = false
    private var micRuns = false
    private val isTalking get() = isAway && (isOpeningMic || bubbleDictation?.phase == AssistantDictationPhase.Listening)

    private val reply = object : ReplyPlayback.Source {
        override val opens get() = Intent(applicationContext, AssistantActivity::class.java).setAction(Intent.ACTION_ASSIST)
            .putExtra(EXTRA_RETURN, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        override fun pause() { activeSpeech?.pause() }
        override fun resume(byPerson: Boolean) {
            val dictation = bubbleDictation
            if (dictation?.isCapturing != true) activeSpeech?.resume() else if (byPerson) dictation.toggleSpeech()
        }
        // The wake phrase first: whoever takes over pauses it for themselves.
        override fun stop() { pauseWake(false); stoppedByPerson = true; activeTurn?.end(); activeSpeech?.stop(); stoppedByPerson = false }
    }

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { if (intent?.action == Intent.ACTION_SCREEN_OFF) screenGone() }
    }

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguageController.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android gives the assistant button, Try and the media controls a task each. There is still only one assistant.
        val older = live?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
        if (older?.takeBack(intent) == true) { finish(); return }
        live = WeakReference(this)
        older?.closeOverlay()
        enableEdgeToEdge()
        token = savedInstanceState?.getString(EXTRA_TOKEN) ?: intent?.getStringExtra(EXTRA_TOKEN)
        launchId = savedInstanceState?.getString(EXTRA_LAUNCH_ID) ?: launchId
        setContent { ConduitTheme { AssistantOverlay(this) } }
        lifecycleScope.launch { contextStore?.lockShown?.collect { screenGone() } }
        // Only a tap in the overlay itself: one in Conduit's own chats finds this activity paused.
        lifecycleScope.launch { VoiceSettingsLinkBus.pending.collect { if (it && lifecycle.currentState == Lifecycle.State.RESUMED) openVoiceSettings() } }
        receiverRegistered = runCatching {
            ContextCompat.registerReceiver(this, screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
            true
        }.getOrDefault(false)
        beginLaunch()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (returnsToChat(intent)) return
        reopens = false
        token = intent.getStringExtra(EXTRA_TOKEN)
        if (token == null) clearContext()
        launchId = UUID.randomUUID().toString()
        launchGeneration++
        stopVoiceForDismiss()
        clearVisibleChat()
        session = null
        errorMessage = null
        beginLaunch()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        token?.let { outState.putString(EXTRA_TOKEN, it) }
        outState.putString(EXTRA_LAUNCH_ID, launchId)
    }

    /** In a task of its own: what is opened from the overlay must not go to the back with it. */
    override fun startActivity(intent: Intent, options: Bundle?) = super.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options)

    override fun onStart() {
        super.onStart()
        visibleChatStarted = true
        bubbleAllowed = AssistantBubble.isAllowed(this, assistantPrefs)
        syncVisibleChat()
        syncKeepScreenOn()
    }

    override fun onResume() {
        super.onResume()
        app?.connection?.foregrounded()
        isBehind = false
        if (isAway || reopens) {
            returns++
            activeDictation?.comeBack(listens = startsWithVoice) // Back before Android called it stopped.
        }
        endAway()
        if (asksToUnlock) askToUnlock()
        if (reopens) { reopens = false; launchGeneration++ }
    }

    override fun onPause() {
        super.onPause()
        // Still visible, so Android lets the media controls start for a reply on its way.
        isBehind = true
        syncReply()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge() // Light or dark bar icons.
    }

    override fun onStop() {
        if (keepsChat && !isChangingConfigurations) {
            val wasAway = isAway
            goAway()
            setVoiceActive(false)
            // So closing whatever covers it doesn't uncover it. The lock screen it is asking to open covers it only for now.
            if (!wasAway && !asksToUnlock) moveTaskToBack(true)
        } else stopVoiceForDismiss()
        visibleChatStarted = false
        clearVisibleChat()
        syncKeepScreenOn()
        super.onStop()
        app?.takeIf { !it.hasForegroundActivity() }?.connection?.enteredBackground()
    }

    override fun onDestroy() {
        stopVoiceForDismiss()
        clearVisibleChat()
        prepareJob?.cancel()
        if (receiverRegistered) {
            runCatching { unregisterReceiver(screenOffReceiver) }
            receiverRegistered = false
        }
        activeDictation = null
        bubbleDictation = null
        activeSpeech = null
        activeTurn = null
        if (isFinishing) clearContext()
        if (live?.get() === this) live = null
        super.onDestroy()
    }

    /** The overlay starts to go: the bubble shows at once and the microphone is off. */
    internal fun beginMinimise() { activeDictation?.leave(); isLeaving = true; syncReply() }

    /** Leaves with the overlay faded out, if there is still a chat to keep. */
    internal fun minimise() {
        reopens = true
        if (!keepsChat || !moveTaskToBack(true)) return closeOverlay()
        // At once: Android can take its time to stop it, and until then the reply would play on without its bubble.
        isBehind = true
        goAway()
    }

    private fun screenGone() { stopTalking(); if (!keepsChat || !moveTaskToBack(true)) closeOverlay() }

    /** Out of sight with a chat to come back to: the microphone is off and what the screen showed is forgotten. */
    private fun goAway() {
        if (isAway) return
        isAway = true
        activeDictation?.leave()
        clearContext(); token = null
        syncReply()
        followChat()
    }

    /** Shows when the chat needs the person, and gives up on an answer that takes too long. */
    private fun followChat() {
        val chat = session?.chat ?: return
        awayJob?.cancel()
        awayJob = lifecycleScope.launch {
            launch { app?.phoneSyncController?.prompts?.collect { syncReply() } }
            chat.state.map { it.busy to it.needsUser }.distinctUntilChanged().collectLatest { (busy, needsUser) ->
                needsYou = needsUser
                syncReply()
                if (needsUser) return@collectLatest
                delay(if (busy) BUSY_WAIT_MS else IDLE_WAIT_MS)
                activeTurn?.end()
            }
        }
    }

    private fun endAway() {
        stopTalking()
        isAway = false; isLeaving = false; needsYou = false; answerReady = false; bubbleState = ReplyState.None
        awayJob?.cancel(); awayJob = null
        syncReply()
    }

    /** A tap on the bubble talks or stops. What has to be seen, or can't be heard out of sight, opens the assistant. */
    private fun bubbleTapped() {
        val dictation = bubbleDictation
        if (isTalking || dictation?.isCapturing == true) return stopTalking()
        val hasMicrophone = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!isAway || hasCard || dictation == null || !hasMicrophone || isKeyguardLocked() || isAppLocked()) return bringForward()
        isOpeningMic = true; micRuns = true
        app?.connection?.foregrounded() // The words may be the first in a long while.
        app?.readAloud?.stop()
        syncReply()
        BubbleMicrophoneService.start(this) { hears ->
            if (hears) dictation.talk()
            isOpeningMic = false
            syncReply()
            if (!hears) bringForward()
        }
    }

    private fun stopTalking() {
        if (!isAway) return
        isOpeningMic = false
        bubbleDictation?.stopTalking()
        syncReply()
    }

    /** Follows the microphone for the bubble, whichever view the overlay was left in. */
    internal fun follow(dictation: AssistantDictationController) {
        bubbleDictation = dictation
        dictation.onLevel = { bubble?.hear(it) }
        dictation.onAwayFailure = { errorMessage = it; bringForward() }
        dictation.onChange = {
            if (isAway) { if (dictation.phase == AssistantDictationPhase.Thinking) followChat(); syncReply() }
        }
    }

    /** Tells the media controls what the reply is doing, and keeps the wake phrase from hearing it. */
    internal fun syncReply() {
        // Never over the person's own words: a reply that comes meanwhile waits, paused.
        if (isTalking || isAway && bubbleDictation?.isCapturing == true) activeSpeech?.pause()
        if (micRuns && !isTalking) { micRuns = false; BubbleMicrophoneService.stop(this) }
        val speech = activeSpeech?.state ?: AssistantSpeech.State.None
        val state = when (speech) {
            AssistantSpeech.State.Preparing -> ReplyState.Preparing
            AssistantSpeech.State.Playing -> ReplyState.Playing
            AssistantSpeech.State.Paused -> ReplyState.Paused
            AssistantSpeech.State.None -> when {
                !isBehind || activeTurn?.isWaiting != true -> ReplyState.None
                needsYou -> ReplyState.NeedsYou
                else -> ReplyState.Thinking
            }
        }
        app?.replies?.report(reply, botName(), state)
        pauseWake(isAway && (state.hasControls || isTalking))
        syncBubble(state)
    }

    private fun syncBubble(reply: ReplyState) {
        bubbleAllowed = AssistantBubble.isAllowed(this, assistantPrefs)
        val chat = session?.chat?.state?.value
        if (!(isAway || isLeaving) || !bubbleAllowed || chat == null) { bubble?.hide(); if (isTalking) stopTalking(); return }
        // Hermes may also be answering a typed question that nobody asked to hear.
        val state = if (reply != ReplyState.None || !chat.busy) reply else if (needsYou) ReplyState.NeedsYou else ReplyState.Thinking
        val last = chat.messages.lastOrNull { it.role == Role.User || it.role == Role.Assistant && it.text.isNotBlank() }
        answerReady = state == ReplyState.None &&
            (answerReady || bubbleState != ReplyState.None && !stoppedByPerson && chat.error == null && last?.role == Role.Assistant)
        bubbleState = state
        val shown = bubble ?: AssistantBubble(
            applicationContext, assistantPrefs, picture = { session?.let { app?.notificationPicture(it.profile) } },
            onTap = ::bubbleTapped, onOpen = ::bringForward, onDismiss = ::closeOverlay,
        ).also { bubble = it }
        val mic = if (!isTalking) BubbleMic.Off else if (bubbleDictation?.isListeningReady == true) BubbleMic.On else BubbleMic.Starting
        val transcribing = bubbleDictation?.phase == AssistantDictationPhase.Transcribing
        val tap = if (isTalking || transcribing) tr("Stop") else if (hasCard) tr("Open") else tr("Talk")
        shown.show(BubbleLook(botName(), if (transcribing) ReplyState.Thinking else state, answerReady, mic, tap))
    }

    private fun pauseWake(paused: Boolean) {
        val wake = app?.wake ?: return
        if (paused) wake.pauseForReadAloud {} else if (wakePaused) wake.resumeFromReadAloud()
        wakePaused = paused
    }

    private fun botName(): String {
        val current = session ?: return tr("Digital assistant")
        return profileDisplayName(current.profile, current.chat.botRoster.value.associateBy { it.name })
    }

    /** Only the newest assistant's capture is in the store, so an older one leaves it be. */
    private fun clearContext() { if (live?.get() === this) contextStore?.clear() }

    /**
     * True when [intent] leads back to the chat already here, which then takes only the new screen.
     * On the lock screen, where the assistant may be used without unlocking, it always starts fresh.
     */
    private fun returnsToChat(intent: Intent): Boolean {
        val leadsBack = intent.getBooleanExtra(EXTRA_RETURN, false)
        val bubbleWaits = (isAway || isLeaving) && bubble?.isShown == true && AssistantBubble.isAllowed(this, assistantPrefs)
        if (!leadsBack && !bubbleWaits) return false
        if (gate != AssistantGate.Ready || lockScreenMode || session == null || isFinishing || isAppLocked()) return false
        if (!leadsBack && isKeyguardLocked() && assistantPrefs.lockScreenAllowed(appLockEnabled())) return false
        setIntent(intent)
        turnScreenOn()
        asksToUnlock = isKeyguardLocked()
        token = intent.getStringExtra(EXTRA_TOKEN)
        token?.let { contextStore?.extendSession(it) }
        if (isLeaving) reopens = true // Still shrinking away: that stops, and it fades in again.
        return true
    }

    /** [returnsToChat] for an assistant opened in another task: this one comes forward instead. */
    private fun takeBack(intent: Intent?): Boolean {
        if (intent == null || !returnsToChat(intent)) return false
        bringForward()
        return true
    }

    /** Only once in front: Android refuses it to a screen that isn't yet. */
    private fun askToUnlock() {
        asksToUnlock = isKeyguardLocked()
        if (asksToUnlock) dismissKeyguardThen(onCancelled = { asksToUnlock = false; moveTaskToBack(true) }) { asksToUnlock = false }
    }

    /** A plain start wouldn't match the task Android made for the assistant, and would open a second one. */
    @Suppress("DEPRECATION")
    internal fun bringForward() {
        val tasks = runCatching { getSystemService(ActivityManager::class.java).appTasks }.getOrDefault(emptyList())
        tasks.firstOrNull { task ->
            runCatching { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) task.taskInfo.taskId else task.taskInfo.id }.getOrNull() == taskId
        }?.let { runCatching { it.moveToFront() } } ?: runCatching { startActivity(reply.opens) }
    }

    /** Opened by the wake phrase on a locked phone: it starts listening, whatever [AssistantStart] says. */
    internal val byWakePhrase get() = intent?.getStringExtra(EXTRA_WAKE) == WAKE_KEY
    internal val startsWithVoice get() = byWakePhrase || assistantPrefs.startWith == AssistantStart.Voice

    /** The wake phrase turns the screen on, for Android to ask to unlock. */
    @Suppress("DEPRECATION")
    private fun turnScreenOn() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) setTurnScreenOn(byWakePhrase)
        else if (byWakePhrase) window.addFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
    }

    private fun isKeyguardLocked() = AssistantActivityTestHooks.keyguardLocked ?: (keyguard?.isKeyguardLocked == true)
    private fun appLockEnabled() = AssistantActivityTestHooks.appLockEnabled ?: (savedCredentials()?.requireBiometric == true)
    private fun isAppLocked() = AssistantActivityTestHooks.locked ?: (app?.appLock?.locked?.value == true || app?.appLock?.needsUnlock(savedCredentials()) == true)

    private fun savedCredentials() = app?.credentialStore?.load() ?: app?.connection?.savedCredentials()
    private fun activeProfile() = savedCredentials()?.profile?.trim()?.takeIf { it.isNotEmpty() } ?: "default"

    @Suppress("DEPRECATION")
    private fun beginLaunch() {
        if (isFinishing) return
        val locked = isKeyguardLocked()
        // Anyone nearby can say the wake phrase, so it always asks to unlock, whatever the lock screen setting allows.
        lockScreenMode = locked && intent?.hasExtra(EXTRA_WAKE) != true && assistantPrefs.lockScreenAllowed(appLockEnabled())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) setShowWhenLocked(lockScreenMode)
        else if (lockScreenMode) window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        turnScreenOn()
        if (locked && !lockScreenMode) { gate = AssistantGate.Checking; dismissKeyguardThen(onDismissed = ::proceedAfterGate) }
        else proceedAfterGate()
    }

    private fun dismissKeyguardThen(onCancelled: () -> Unit = ::closeOverlay, onDismissed: () -> Unit) {
        val manager = keyguard ?: return onCancelled()
        runCatching {
            manager.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() { if (!isFinishing && !isDestroyed) onDismissed() }
                override fun onDismissCancelled() = onCancelled()
                override fun onDismissError() = onCancelled()
            })
        }.onFailure { onCancelled() }
    }

    private fun proceedAfterGate() {
        if (isFinishing || isDestroyed) return
        val signedIn = AssistantActivityTestHooks.signedIn ?: (savedCredentials() != null)
        when {
            !signedIn -> { session = null; gate = AssistantGate.SignedOut }
            isAppLocked() -> { session = null; gate = AssistantGate.Locked }
            else -> { gate = AssistantGate.Ready; token?.let { contextStore?.extendSession(it) }; prepareSession() }
        }
    }

    internal fun unlock() {
        if (unlocking || gate != AssistantGate.Locked) return
        unlocking = true
        lifecycleScope.launch {
            try {
                val ok = AssistantActivityTestHooks.biometric?.invoke(this@AssistantActivity, tr("Unlock Conduit"))
                    ?: BiometricAuth.authenticate(this@AssistantActivity, tr("Unlock Conduit"))
                if (ok) {
                    app?.let { c -> c.appLock.unlocked(); c.credentialStore.load()?.let { c.connection.resumeSaved(it); c.phoneSyncController.onAppOpened() } }
                    proceedAfterGate()
                }
            } finally { unlocking = false }
        }
    }

    private fun prepareSession() {
        if (gate != AssistantGate.Ready) return
        val app = app ?: return
        prepareJob?.cancel()
        loadingConversation = true
        errorMessage = null
        prepareJob = lifecycleScope.launch {
            try {
                val current = activeProfile()
                val reading = chatInConduit?.takeIf { !lockScreenMode && app.readAloud.holdsAdopted && AssistantBubble.isAllowed(this@AssistantActivity, assistantPrefs) }
                val requested = if (lockScreenMode) current else reading?.profile ?: assistantPrefs.conversationProfile ?: current
                val (profile, remote) = resolveLocalProfile(app, current, requested)
                val built = buildSession(app, profile, reading?.stored)
                if (isFinishing || isDestroyed) return@launch
                // On screen first: a reply taken back out of sight would have nothing to show for it.
                if (reading == null) session = built
                else if (!withStarted { takeReplyBack(app, built) }) return@launch prepareSession() // It ended meanwhile, so this is an ordinary start.
                profiles = SessionsViewModel.orderProfiles(remote + built.profile, listOf(built.profile))
                loadingConversation = false
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                loadingConversation = false
                errorMessage = t.message ?: tr("Conduit couldn't open the assistant chat.")
            }
        }
    }

    /** The reply Read Aloud took along into Conduit comes back here, still being read. */
    private fun takeReplyBack(app: ConduitApp, chat: AssistantSession): Boolean {
        if (!app.readAloud.holdsAdopted) return false
        val speech = AssistantSpeech(ReplySpeaker(this) { app.voiceBackend }.forAssistant())
        session = chat.copy(speech = speech)
        activeSpeech = speech; speech.onChange = ::syncReply
        voiceHeld = true; app.wake.microphoneHeld = true // First, or the wake phrase would listen in between.
        app.replies.handoff(app.readAloud, reply) { app.readAloud.handBack(speech::adopt) }
        return true
    }

    /** Resolves [requested] locally without switching shared connection credentials, preserving active/remote casing. */
    private suspend fun resolveLocalProfile(app: ConduitApp, active: String, requested: String): Pair<String, List<String>> {
        val remote = runCatchingDashboard { app.conduitConnection.profiles() }.getOrDefault(emptyList())
        val resolved = when {
            requested.isBlank() -> active
            active.equals(requested, ignoreCase = true) -> active
            else -> remote.firstOrNull { it.equals(requested, ignoreCase = true) } ?: requested.trim()
        }
        return resolved to remote
    }

    /** The chat [stored], or the one the Conversation setting asks for. */
    private suspend fun buildSession(app: ConduitApp, profile: String, stored: String?): AssistantSession {
        val conn = app.conduitConnection; val dashId = { app.dashboardRegistry.activeId() }
        val onNotification: (ChatNotificationEvent) -> Unit = { handleChatNotification(app, it) }
        fun vm(key: String, create: () -> ChatViewModel) = ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
        })[key, ChatViewModel::class.java]
        val botChat = assistantPrefs.conversationTarget == AssistantConversationTarget.BotChat && !lockScreenMode
        (stored?.let { it to profile } ?: if (botChat) resolveLinkedBotChat(conn, profile) else null)?.let { (id, owner) ->
            return AssistantSession(vm("assistant-bot-$owner-$id-$launchId") { ChatViewModel.forStored(conn, id, app.chatCache, profile = owner, onNotificationEvent = onNotification, dashboardIdProvider = dashId, hermesInboxStore = app.hermesInboxStore) }, owner)
        }
        return AssistantSession(vm("assistant-new-$profile-$launchId") { ChatViewModel.forNew(conn, cache = app.chatCache, profile = profile, onNotificationEvent = onNotification, dashboardIdProvider = dashId, hermesInboxStore = app.hermesInboxStore) }, profile)
    }

    internal fun selectProfile(picked: String) {
        val current = session ?: return
        val state = current.chat.state.value
        if (lockScreenMode || gate != AssistantGate.Ready || loadingConversation ||
            picked.equals(current.profile, ignoreCase = true) || state.messages.isNotEmpty() || state.busy
        ) return
        val resolved = if (activeProfile().equals(picked, ignoreCase = true)) activeProfile() else picked.trim()
        if (resolved.isEmpty()) return
        assistantPrefs.conversationProfile = resolved
        session = null
        prepareJob?.cancel()
        prepareJob = null
        prepareSession()
    }

    internal fun sendPrompt(question: String, attachScreenText: Boolean, attachScreenshot: Boolean, onSent: () -> Unit, spoken: Boolean = false, onError: () -> Unit = {}) {
        val current = session ?: return
        if (loadingConversation || sendingPrompt) { onError(); return }
        val snapshot = contextStore?.forToken(token); val screen = snapshot?.screen; val text = question.trim()
        val useText = attachScreenText && screen?.hasContent == true && !lockScreenMode
        val useShot = attachScreenshot && snapshot?.screenshot != null && !lockScreenMode
        val outbound = if (useText) ScreenContextPromptBuilder.build(screen, text) else text
        if (outbound.isBlank() && !useShot) return
        errorMessage = null
        if (!useShot) { current.chat.send(outbound, spoken = spoken); onSent(); return }

        sendingPrompt = true
        lifecycleScope.launch {
            val owned = AtomicReference<Attachment?>(null)
            try {
                val shot = contextStore?.copyScreenshot(token.orEmpty())
                if (shot == null) { errorMessage = tr("Conduit couldn't prepare that screenshot."); onError(); return@launch }
                val staged = try {
                    withContext(Dispatchers.IO) {
                        val result = stageScreenshot(shot)
                        if (result is StageResult.Staged) {
                            // Capture ownership before crossing back through cancellation-sensitive withContext.
                            owned.set(result.attachment)
                            if (!isActive && owned.compareAndSet(result.attachment, null)) {
                                AttachmentStaging.delete(result.attachment)
                            }
                        }
                        result
                    }
                } finally { if (!shot.isRecycled) shot.recycle() }
                if (staged !is StageResult.Staged) {
                    errorMessage = if (staged is StageResult.TooLarge) staged.message else (staged as StageResult.Failed).message
                    onError(); return@launch
                }
                val opened = current.chat.awaitOpen()
                if (session !== current || isFinishing || isDestroyed) return@launch
                if (!opened || !current.chat.canSendAttachmentsNow()) {
                    errorMessage = tr("Gateway connection is unavailable."); onError(); return@launch
                }
                val attachment = owned.getAndSet(null) ?: return@launch
                val delivered = CompletableDeferred<Boolean>()
                current.chat.sendWithOneShotAttachment(outbound, attachment, spoken) { delivered.complete(it) }
                if (delivered.await()) {
                    onSent()
                } else {
                    errorMessage = current.chat.state.value.error ?: tr("Conduit couldn't prepare that screenshot.")
                    onError()
                }
            } finally {
                owned.getAndSet(null)?.let(AttachmentStaging::delete)
                sendingPrompt = false
            }
        }
    }

    internal fun stageScreenshot(bitmap: Bitmap): StageResult = try {
        val longest = maxOf(bitmap.width, bitmap.height)
        val scaled = if (longest > MAX_SCREENSHOT_EDGE) {
            val r = MAX_SCREENSHOT_EDGE.toFloat() / longest
            Bitmap.createScaledBitmap(bitmap, maxOf(1, (bitmap.width * r).roundToInt()), maxOf(1, (bitmap.height * r).roundToInt()), true)
        } else bitmap
        try {
            val out = ByteArrayOutputStream()
            if (scaled.compress(Bitmap.CompressFormat.JPEG, SCREENSHOT_QUALITY, out)) AttachmentStaging.stageScreenshot(applicationContext, out.toByteArray(), "assistant-screenshot.jpg")
            else StageResult.Failed(tr("Conduit couldn't prepare that screenshot."))
        } finally { if (scaled !== bitmap) scaled.recycle() }
    } catch (_: Throwable) {
        StageResult.Failed(tr("Conduit couldn't prepare that screenshot."))
    }

    internal fun openInConduit() = openConduit(startVoiceCall = false)
    internal fun openLiveCallInConduit() = openConduit(startVoiceCall = true)
    private fun openConduit(startVoiceCall: Boolean) = unlockedThen { launchMainActivity(startVoiceCall) }

    /** Hermes' link to Voice settings, tapped in the overlay: AppNav opens them once Conduit is in front. */
    private fun openVoiceSettings() = unlockedThen(onCancelled = VoiceSettingsLinkBus::consume) {
        runCatching { startActivity(mainActivityIntent()) }.onFailure { VoiceSettingsLinkBus.consume() }
        closeOverlay()
    }

    private fun unlockedThen(onCancelled: () -> Unit = {}, open: () -> Unit) =
        if (lockScreenMode && keyguard?.isKeyguardLocked == true) dismissKeyguardThen(onCancelled, open) else open()

    private fun mainActivityIntent() = Intent(this, MainActivity::class.java)
        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    private fun launchMainActivity(startVoiceCall: Boolean) {
        if (isFinishing) return
        val chat = session?.chat
        val sessionId = chat?.ids?.let { it.stored.ifBlank { it.live.orEmpty() } }.orEmpty()
        val sent = chat?.state?.value?.messages?.any { it.role == Role.User } == true
        val isBotChat = assistantPrefs.conversationTarget == AssistantConversationTarget.BotChat && !lockScreenMode
        val profile = chat?.activeProfile ?: activeProfile()
        val profilesMatch = profile.equals(activeProfile(), ignoreCase = true)
        val targetSessionId = if (chat != null && (sent || isBotChat) && sessionId.isNotBlank()) sessionId else null
        val uri = when {
            targetSessionId != null ->
                Uri.Builder().scheme("conduit").authority("session").appendPath(targetSessionId).apply {
                    if (profile.matches(PROFILE_TOKEN)) appendQueryParameter("profile", profile)
                }.build().toString()
            !profilesMatch && profile.matches(PROFILE_TOKEN) ->
                Uri.Builder().scheme("conduit").authority("new")
                    .appendQueryParameter("profile", profile).build().toString()
            else -> "conduit://new"
        }
        // With new words on their way the old reply is over, so it ends here instead.
        if (!startVoiceCall && !sendingPrompt && handoffSpeakingToReadAloud(chat)) {
            chatInConduit = chat?.ids?.stored?.takeIf { it.isNotBlank() }?.let { ChatInConduit(it, profile) }
        }
        stopVoiceForDismiss()
        if (startVoiceCall) VoiceLaunch.request(profile = profile, dashboardId = app?.dashboardRegistry?.activeId(), sessionId = targetSessionId)
        runCatching {
            startActivity(mainActivityIntent().setAction(Intent.ACTION_VIEW).setData(Uri.parse(uri)))
        }.onFailure { if (startVoiceCall) VoiceLaunch.clear() }
        closeOverlay()
    }

    private fun handoffSpeakingToReadAloud(chat: ChatViewModel?): Boolean {
        val id = chat?.state?.value?.messages
            ?.lastOrNull { it.role == Role.Assistant && it.clarify == null && it.text.isNotBlank() }
            ?.id?.ifBlank { null } ?: "assistant-reply"
        return activeSpeech?.handoff { messageId, text, speaker ->
            val adopt = AssistantActivityTestHooks.onAdoptSpeech
            if (adopt != null) return@handoff adopt(messageId ?: id, text, speaker)
            val app = app ?: return@handoff false
            app.replies.handoff(reply, app.readAloud) { app.readAloud.adopt(messageId ?: id, text, speaker) }
        } == true
    }

    internal fun stopVoiceForDismiss() { activeDictation?.close(); bubbleDictation?.close(); activeTurn?.end(); activeSpeech?.stop(); setVoiceActive(false); endAway() }
    internal fun closeOverlay() { if (!isFinishing) { clearVisibleChat(); stopVoiceForDismiss(); clearContext(); finish(); syncKeepScreenOn() } }

    private fun syncKeepScreenOn() =
        if (visibleChatStarted && gate == AssistantGate.Ready && !isFinishing && !isDestroyed) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

    private fun syncVisibleChat() {
        visibleChatJob?.cancel(); visibleChatJob = null
        val chat = session?.chat
        if (!visibleChatStarted || gate != AssistantGate.Ready || chat == null) { clearVisibleChat(); return }
        visibleChatJob = lifecycleScope.launch {
            combine(chat.resolvedIds, chat.botRoster) { _, _ -> chat.trackedSessionIds().toList() }.distinctUntilChanged().collect { showVisibleChat(chat, it) }
        }
    }

    /** Marks [chat] as the chat currently on screen while the assistant overlay is open. */
    private fun showVisibleChat(chat: ChatViewModel, sessionIds: Collection<String>) {
        val profile = chat.activeProfile
        val ids = sessionIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (visibleOwner !== chat) { clearVisibleChat(keepJob = true); visibleOwner = chat; chat.setOnScreen(true) }
        val resolved = chat.resolvedIds.value
        VisibleChat.showOverlay(resolved.live, resolved.stored, profile, ids, dashboardId = app?.pushService?.signedInDashboardId(), owner = chat)
        if (ids.isEmpty()) { app?.chatOnScreenSync?.clearOverlay(owner = chat); return }
        app?.chatOnScreenSync?.showOverlay(chat, profile, ids)
        app?.pushNotifier?.clearForChat(profile, ids)
        app?.liveTurnController?.clearFinishedForChat(ids)
        if (app == null) AssistantActivityTestHooks.onVisibleChat?.invoke(profile, ids.toSet())
    }

    private fun clearVisibleChat(keepJob: Boolean = false) {
        if (!keepJob) { visibleChatJob?.cancel(); visibleChatJob = null }
        val current = visibleOwner ?: return
        visibleOwner = null
        current.setOnScreen(false)
        VisibleChat.clearOverlay(owner = current)
        app?.chatOnScreenSync?.clearOverlay(owner = current)
        if (app == null) AssistantActivityTestHooks.onVisibleChatCleared?.invoke()
    }

    internal fun setVoiceActive(active: Boolean) {
        if (active == voiceHeld) return
        voiceHeld = active
        val app = app ?: return
        app.wake.microphoneHeld = active
        if (active) app.readAloud.stop()
    }

    companion object {
        const val EXTRA_TOKEN = "assistant_context_token"
        /** Set by what leads back to a reply already here. */
        const val EXTRA_RETURN = "assistant_return"
        const val EXTRA_WAKE = "assistant_wake"
        /** What [EXTRA_WAKE] holds: other apps can open this activity too, but don't know it. */
        internal val WAKE_KEY = java.util.UUID.randomUUID().toString()
        private const val EXTRA_LAUNCH_ID = "assistant_launch_id"
        private var live: WeakReference<AssistantActivity>? = null

        private class ChatInConduit(val stored: String, val profile: String)
        /** The chat whose reply Read Aloud last took over. It leads back here while that is still being read. */
        private var chatInConduit: ChatInConduit? = null

        /** Shows or hides the bubble of a chat out of sight, after its setting or permission changed. */
        fun bubbleChanged() { live?.get()?.syncReply() }

        /** Ends a chat waiting out of sight, on signing out, switching, App Lock and calls. One on screen sees to itself. */
        fun endMinimised() {
            val end = { live?.get()?.takeIf { it.isBehind }?.closeOverlay(); Unit }
            if (Looper.myLooper() == Looper.getMainLooper()) end() else Handler(Looper.getMainLooper()).post(end)
        }
    }
}
