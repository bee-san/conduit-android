package app.conduit.android.assistant

import android.app.KeyguardManager
import android.content.*
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
import app.conduit.android.voice.ReplySpeaker
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

enum class AssistantMode { Voice, Keyboard }
enum class AssistantGate { Checking, SignedOut, Locked, Ready }
data class AssistantSession(val chat: ChatViewModel, val profile: String)

private const val MAX_SCREENSHOT_EDGE = 1920
private const val SCREENSHOT_QUALITY = 85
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

/** Translucent assistant overlay enforcing sign-in, App Lock, and Keyguard policy over the shared chat stack. */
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

    private var prepareJob: Job? = null
    private var visibleOwner: ChatViewModel? = null
    private var visibleChatJob: Job? = null
    private var visibleChatStarted = false
    private var voiceHeld = false
    private var receiverRegistered = false
    private var launchId = UUID.randomUUID().toString()
    @Volatile internal var activeDictation: AssistantDictationController? = null
    @Volatile internal var activeSpeech: AssistantSpeech? = null

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { if (intent?.action == Intent.ACTION_SCREEN_OFF) closeOverlay() }
    }

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguageController.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        token = savedInstanceState?.getString(EXTRA_TOKEN) ?: intent?.getStringExtra(EXTRA_TOKEN)
        launchId = savedInstanceState?.getString(EXTRA_LAUNCH_ID) ?: launchId
        setContent { ConduitTheme { AssistantOverlay(this) } }
        lifecycleScope.launch { contextStore?.lockShown?.collect { closeOverlay() } }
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
        token = intent.getStringExtra(EXTRA_TOKEN)
        if (token == null) contextStore?.clear()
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

    override fun onStart() {
        super.onStart()
        visibleChatStarted = true
        syncVisibleChat()
        syncKeepScreenOn()
    }

    override fun onResume() {
        super.onResume()
        app?.connection?.foregrounded()
    }

    override fun onStop() {
        stopVoiceForDismiss()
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
        activeSpeech = null
        if (isFinishing) contextStore?.clear()
        super.onDestroy()
    }

    private fun savedCredentials() = app?.credentialStore?.load() ?: app?.connection?.savedCredentials()
    private fun activeProfile() = savedCredentials()?.profile?.trim()?.takeIf { it.isNotEmpty() } ?: "default"

    @Suppress("DEPRECATION")
    private fun beginLaunch() {
        if (isFinishing) return
        val locked = AssistantActivityTestHooks.keyguardLocked ?: (keyguard?.isKeyguardLocked == true)
        val appLock = AssistantActivityTestHooks.appLockEnabled ?: (savedCredentials()?.requireBiometric == true)
        lockScreenMode = locked && assistantPrefs.lockScreenAllowed(appLock)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) setShowWhenLocked(lockScreenMode)
        else if (lockScreenMode) window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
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
        val appLocked = AssistantActivityTestHooks.locked ?: (app?.appLock?.locked?.value == true || app?.appLock?.needsUnlock(savedCredentials()) == true)
        when {
            !signedIn -> { session = null; gate = AssistantGate.SignedOut }
            appLocked -> { session = null; gate = AssistantGate.Locked }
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
                val requested = if (lockScreenMode) current else assistantPrefs.conversationProfile ?: current
                val (profile, remote) = resolveLocalProfile(app, current, requested)
                val built = buildSession(app, profile)
                if (isFinishing || isDestroyed) return@launch
                session = built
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

    private suspend fun buildSession(app: ConduitApp, profile: String): AssistantSession {
        val conn = app.conduitConnection; val dashId = { app.dashboardRegistry.activeId() }
        val onNotification: (ChatNotificationEvent) -> Unit = { handleChatNotification(app, it) }
        fun vm(key: String, create: () -> ChatViewModel) = ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
        })[key, ChatViewModel::class.java]
        if (assistantPrefs.conversationTarget == AssistantConversationTarget.BotChat && !lockScreenMode) {
            resolveLinkedBotChat(conn, profile)?.let { (stored, botProfile) ->
                return AssistantSession(vm("assistant-bot-$botProfile-$stored-$launchId") { ChatViewModel.forStored(conn, stored, app.chatCache, profile = botProfile, onNotificationEvent = onNotification, dashboardIdProvider = dashId, hermesInboxStore = app.hermesInboxStore) }, botProfile)
            }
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
        if (!startVoiceCall && !sendingPrompt) handoffSpeakingToReadAloud(chat)
        stopVoiceForDismiss()
        if (startVoiceCall) VoiceLaunch.request(profile = profile, dashboardId = app?.dashboardRegistry?.activeId(), sessionId = targetSessionId)
        runCatching {
            startActivity(mainActivityIntent().setAction(Intent.ACTION_VIEW).setData(Uri.parse(uri)))
        }.onFailure { if (startVoiceCall) VoiceLaunch.clear() }
        closeOverlay()
    }

    private fun handoffSpeakingToReadAloud(chat: ChatViewModel?) {
        val adopt = AssistantActivityTestHooks.onAdoptSpeech ?: app?.readAloud?.let { it::adopt } ?: return
        val id = chat?.state?.value?.messages
            ?.lastOrNull { it.role == Role.Assistant && it.clarify == null && it.text.isNotBlank() }
            ?.id?.ifBlank { null } ?: "assistant-reply"
        activeSpeech?.handoff { messageId, text, speaker -> adopt(messageId ?: id, text, speaker) }
    }

    internal fun stopVoiceForDismiss() { activeDictation?.close(); activeSpeech?.stop(); setVoiceActive(false) }
    internal fun closeOverlay() { if (!isFinishing) { clearVisibleChat(); stopVoiceForDismiss(); contextStore?.clear(); finish(); syncKeepScreenOn() } }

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
        // A call that goes on in its bar still has it.
        app.wake.microphoneHeld = active || VoiceLaunch.active
        if (active) app.readAloud.stop()
    }

    companion object {
        const val EXTRA_TOKEN = "assistant_context_token"
        private const val EXTRA_LAUNCH_ID = "assistant_launch_id"
    }
}
