package app.conduit.android.voice

import app.conduit.android.ConduitApp
import app.conduit.android.calls.AnsweredCall
import app.conduit.android.ui.ChatViewModel
import app.conduit.android.ui.VoiceLaunch
import app.conduit.android.ui.createVoiceCall

/** [LiveCalls] in the running app. */
class AppLiveCallHost(private val app: ConduitApp) : LiveCallHost {
    override val prefs get() = app.voicePrefs
    override val store get() = app.voiceCalls
    override val saveScope get() = app.appScope

    override fun dashboard(): String? = app.dashboardRegistry.activeId()

    override fun createCall(viewModel: ChatViewModel, answered: AnsweredCall?, earlier: suspend () -> String): VoiceCall = createVoiceCall(
        app, app, viewModel,
        // The picture waiting in the call's chat (Ask Hermes About Screen).
        pendingPictureKind = {
            val ids = viewModel.trackedSessionIds()
            val dashboard = dashboard()
            app.screenQuestions.pendingScreenshots.value
                .lastOrNull { it.dashboardId == dashboard && it.sessionId in ids }?.kind
        },
        answeredCall = answered,
        earlierConversation = earlier,
        keepsListening = { app.voicePrefs.keepListeningWhenLocked && !app.hasForegroundActivity() },
    )

    override fun holdAudio(held: Boolean) {
        VoiceLaunch.active = held
        app.wake.microphoneHeld = held
        if (held) app.readAloud.stop()
    }

    override fun runInBackground(running: Boolean) =
        if (running) LiveCallService.start(app) else LiveCallService.stop(app)
}
