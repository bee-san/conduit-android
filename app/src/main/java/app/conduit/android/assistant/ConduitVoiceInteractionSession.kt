package app.conduit.android.assistant

import android.app.KeyguardManager
import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import app.conduit.android.ConduitApp
import java.util.UUID

/** Android's default digital-assistant service, which Android keeps running. Its idle cost is zero unless [ConduitApp.lockedWake] listens. */
class ConduitVoiceInteractionService : VoiceInteractionService() {
    private val lockedWake get() = (application as? ConduitApp)?.lockedWake

    override fun onReady() {
        super.onReady()
        lockedWake?.attach { runCatching { showSession(Bundle().apply { putBoolean(AssistantActivity.EXTRA_WAKE, true) }, 0) } }
    }

    override fun onShutdown() { lockedWake?.detach(); super.onShutdown() }

    override fun onLaunchVoiceAssistFromKeyguard() { runCatching { showSession(Bundle(), 0) } }
}

/** Hosts headless [ConduitVoiceInteractionSession]s in the app's single process. */
class ConduitVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = ConduitVoiceInteractionSession(this)
}

/** Headless session: disables its window, starts the overlay, then waits briefly for assist callbacks. */
class ConduitVoiceInteractionSession(context: Context) : VoiceInteractionSession(context) {
    private val handler = Handler(Looper.getMainLooper())
    private val finishRunnable = Runnable { finishOnce() }
    private var token: String? = null
    private var finished = false
    private var receivedFocusedAssist = false
    private val receivedWindowIndices = LinkedHashSet<Int>()
    private var expectedWindowCount = 0
    internal var testStore: AssistantContextStore? = null
    internal var startOverlay: ((Intent) -> Unit)? = null
    internal var offerScreenContext: (() -> Boolean)? = null
    internal var sdkInt: Int = Build.VERSION.SDK_INT
    private val contextStore get() = testStore ?: (context.applicationContext as? ConduitApp)?.assistantContext

    override fun onPrepareShow(args: Bundle?, showFlags: Int) { super.onPrepareShow(args, showFlags); setUiEnabled(false) }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val store = contextStore ?: return
        // Android's assist/screenshot callbacks carry no invocation id, so overlapping reuse cannot separate them safely.
        val overlapping = !finished && token?.let { prev -> store.forToken(prev)?.complete == false } == true
        handler.removeCallbacks(finishRunnable)
        finished = false
        receivedFocusedAssist = false
        receivedWindowIndices.clear()
        expectedWindowCount = 0
        val sessionToken = UUID.randomUUID().toString()
        token = sessionToken
        val allowContext = !overlapping && canCollectScreenContext()
        val expectAssist = allowContext && (showFlags and SHOW_WITH_ASSIST != 0)
        val expectScreenshot = allowContext && (showFlags and SHOW_WITH_SCREENSHOT != 0)
        store.beginSession(sessionToken, expectAssist, expectScreenshot)
        val intent = Intent(context, AssistantActivity::class.java).apply {
            action = Intent.ACTION_ASSIST; putExtra(AssistantActivity.EXTRA_TOKEN, sessionToken)
            if (args?.getBoolean(AssistantActivity.EXTRA_WAKE) == true) putExtra(AssistantActivity.EXTRA_WAKE, AssistantActivity.WAKE_KEY)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { startOverlay?.invoke(intent) ?: startAssistantActivity(intent) }.onFailure { store.clear(); finishOnce() }
        if (expectAssist || expectScreenshot) handler.postDelayed(finishRunnable, SESSION_TIMEOUT_MS) else handler.post(finishRunnable)
    }

    override fun onHandleAssist(state: AssistState) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            deliverAssistWindow(state.index, state.count, state.isFocused, state.assistStructure, state.assistContent?.webUri?.toString())
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onHandleAssist(data: Bundle?, structure: AssistStructure?, content: AssistContent?) {
        // Pre-Q delivers secondary windows separately without a total count in this callback,
        // so pass 0 (unknown) and wait for secondary content or timeout if focused is empty.
        val count = if (sdkInt < Build.VERSION_CODES.Q) 0 else 1
        deliverAssistWindow(0, count, isFocused = true, structure, content?.webUri?.toString())
    }

    @Deprecated("Deprecated in Java")
    override fun onHandleAssistSecondary(
        data: Bundle?,
        structure: AssistStructure?,
        content: AssistContent?,
        index: Int,
        count: Int,
    ) = deliverAssistWindow(index, count, isFocused = false, structure, content?.webUri?.toString())

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        val current = if (finished) null else token?.let { contextStore?.forToken(it) }
        if (current == null || !current.expectScreenshot || !canCollectScreenContext()) {
            screenshot?.recycle()
            return
        }
        deliver({ it.screenshotDone && it.screenshot != null }) { store, id -> store.deliverScreenshot(id, screenshot) }
    }

    override fun onLockscreenShown() { contextStore?.requestLockscreenShown() }
    override fun onDestroy() { handler.removeCallbacks(finishRunnable); super.onDestroy() }

    internal fun deliverAssistWindow(index: Int, count: Int, isFocused: Boolean, structure: AssistStructure?, webUri: String?) {
        val activeToken = token ?: return
        val current = contextStore.takeIf { !finished }?.forToken(activeToken) ?: return
        if (!current.expectAssist || !canCollectScreenContext()) return
        // Keep focused window's content over unfocused siblings without dropping multi-window fallbacks.
        if (receivedFocusedAssist && !isFocused) return
        if (count > expectedWindowCount) expectedWindowCount = count
        if (index >= 0) receivedWindowIndices += index
        val extracted = extractScreenContext(context, structure, webUri)
        val hasContent = extracted?.hasContent == true
        val allWindowsReceived = expectedWindowCount > 0 && receivedWindowIndices.size >= expectedWindowCount
        val markDone = allWindowsReceived || (isFocused && hasContent)
        if (!hasContent && !markDone) return
        val delivered = deliver({ receivedFocusedAssist && it.assistDone }) { store, id -> store.deliverAssist(id, extracted, markDone) }
        if (delivered && isFocused && hasContent) receivedFocusedAssist = true
    }

    private fun canCollectScreenContext(): Boolean {
        offerScreenContext?.let { return it() }
        val conduit = context.applicationContext as? ConduitApp
        val prefs = conduit?.assistantPrefs ?: AssistantPrefs(context)
        if (!prefs.offerScreenContext) return false
        if (context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true) return false
        if (conduit != null) {
            val creds = conduit.credentialStore.load() ?: conduit.connection.savedCredentials() ?: return false
            if (conduit.appLock.locked.value || conduit.appLock.needsUnlock(creds)) return false
        }
        return true
    }

    private fun deliver(alreadyDone: (AssistantContextSnapshot) -> Boolean, send: (AssistantContextStore, String) -> Boolean): Boolean {
        val store = contextStore.takeIf { !finished } ?: return false
        val id = token ?: return false
        val current = store.forToken(id) ?: return false
        if (alreadyDone(current)) return false
        return send(store, id).also { if (store.isComplete(id)) finishOnce() }
    }

    private fun finishOnce() {
        if (finished) return
        finished = true; handler.removeCallbacks(finishRunnable); runCatching { finish() }
    }

    companion object { const val SESSION_TIMEOUT_MS = 4_000L }
}
