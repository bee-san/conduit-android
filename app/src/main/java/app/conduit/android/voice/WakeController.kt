package app.conduit.android.voice

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Minimal seam over [SpeechRecognizer] so [WakeController] segment timing unit-tests cleanly. */
internal interface WakeRecognizer {
    fun setRecognitionListener(listener: RecognitionListener?)
    fun startListening(intent: Intent)
    fun stopListening()
    fun cancel()
    fun destroy()
}

private fun SpeechRecognizer.asWakeRecognizer(): WakeRecognizer = object : WakeRecognizer {
    override fun setRecognitionListener(listener: RecognitionListener?) = this@asWakeRecognizer.setRecognitionListener(listener)
    override fun startListening(intent: Intent) = this@asWakeRecognizer.startListening(intent)
    override fun stopListening() = this@asWakeRecognizer.stopListening()
    override fun cancel() = this@asWakeRecognizer.cancel()
    override fun destroy() = this@asWakeRecognizer.destroy()
}

/** Minimal seam over Android playback callbacks so [WakeController] other-audio gating unit-tests cleanly. */
internal interface OtherAudioMonitor {
    fun isPlaying(): Boolean
    /** Starts reporting media-playback changes; returns true if monitoring is active. */
    fun start(handler: Handler, onChanged: (Boolean) -> Unit): Boolean
    fun stop()
}

internal class AndroidOtherAudioMonitor(context: Context) : OtherAudioMonitor {
    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var callback: AudioManager.AudioPlaybackCallback? = null

    override fun isPlaying(): Boolean {
        val manager = audioManager ?: return false
        return runCatching { hasMediaPlayback(manager.activePlaybackConfigurations) }.getOrDefault(false)
    }

    override fun start(handler: Handler, onChanged: (Boolean) -> Unit): Boolean {
        if (callback != null) return true
        val manager = audioManager ?: return false
        val cb = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
                onChanged(hasMediaPlayback(configs))
            }
        }
        callback = cb
        return runCatching { manager.registerAudioPlaybackCallback(cb, handler) }
            .onFailure {
                runCatching { manager.unregisterAudioPlaybackCallback(cb) }
                callback = null
            }
            .isSuccess
    }

    override fun stop() {
        val cb = callback ?: return
        callback = null
        runCatching { audioManager?.unregisterAudioPlaybackCallback(cb) }
    }
}

/**
 * True when any active playback configuration represents media or game audio.
 * Public [AudioPlaybackConfiguration] omits `clientUid`, so app-owned or
 * recognizer-owned `USAGE_MEDIA` audio (including muted active streams) cannot
 * be excluded here; verify on device whether any target recognizer emits a
 * `USAGE_MEDIA` earcon.
 */
internal fun hasMediaPlayback(configs: List<AudioPlaybackConfiguration>): Boolean =
    configs.any { config ->
        when (config.audioAttributes?.usage) {
            AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME -> true
            else -> false
        }
    }

/**
 * Foreground wake phrase listening (iOS `AppleSpeechWakeWordService` and
 * `AppState+WakePhrase`, issue #174): while Conduit is on screen and this
 * profile has a phrase, the phone's recognizer listens and
 * [WakePhraseMatcher] looks for the phrase in what it hears. A match stops
 * the listener (so the voice conversation can take the microphone) and is
 * announced on [detections]; [refresh] after the phrases or the voice
 * conversation change starts it again.
 *
 * Port notes: the recognizer is Android's [SpeechRecognizer] (on the phone when
 * it has an on-device model; iOS insists on that, Android can't always), and
 * its cycle is short, so the loop restarts it as iOS' does every 30 s. Some
 * Android recognizers play a start tone. Eligibility tracks resumed/top-resumed
 * activity state so wake yields in split-screen/multi-window when another app
 * takes focus, and defers while other media or game audio plays (matching iOS's
 * default policy, with no settings override yet). While Conduit remains the
 * focused top-resumed window (for example pressing Play on a Bluetooth headset
 * or hardware media controls), standard Android apps cannot intercept another
 * app's audio focus request before playback starts. One language: the phone's;
 * iOS' per-script recognizers (`WakeSpeechLocale`) and the CarPlay switch have
 * no counterpart here yet.
 * **Not built or run:** see the PR.
 */
class WakeController internal constructor(
    private val app: Application,
    private val prefs: VoicePrefs,
    private val profile: () -> String,
    private val cueSuppressor: SpeechCueSuppressor = SpeechCueSuppressor.forContext(app),
    private val makers: () -> List<Pair<String, () -> WakeRecognizer>> = {
        SpeechRecognizers.makers(app).map { it.name to { it.make().asWakeRecognizer() } }
    },
    private val recognitionAvailable: () -> Boolean = {
        runCatching { SpeechRecognizer.isRecognitionAvailable(app) }.getOrDefault(false) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(app) }.getOrDefault(false))
    },
    private val otherAudio: OtherAudioMonitor = AndroidOtherAudioMonitor(app),
) {
    constructor(app: Application, prefs: VoicePrefs, profile: () -> String) :
        this(app, prefs, profile, SpeechCueSuppressor.forContext(app))

    private val handler = Handler(Looper.getMainLooper())
    private val _detections = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)

    /** One value per detection: whether the phrase starts a new conversation. */
    val detections: SharedFlow<Boolean> = _detections.asSharedFlow()

    private var resumed = 0
    private var topResumed = false
    private var held = 0
    private var readAloudHeld = false
    private var readAloudReady: (() -> Unit)? = null
    private var monitoringOtherAudio = false
    private var monitorEpoch = 0L
    private var lastMediaPlaying: Boolean? = null
    private var teardownTailUntilMs = 0L
    private var recognizer: WakeRecognizer? = null
    private var generation = 0L
    private var failures = 0
    /** Names of the recognizer in use and of the last one that worked, where [end] returns; null: the first. */
    private var currentMaker: String? = null
    private var workingMaker: String? = null
    private var restartRunnable: Runnable? = null
    private var watchdogRunnable: Runnable? = null
    private var restorePending = false
    private var suppressedAtMs: Long? = null
    private val restoreAudioRunnable = Runnable {
        restorePending = false
        restoreNow()
        fireReadAloudReady()
    }

    /** Conduit itself needs the microphone or is reading aloud. */
    val isPaused: Boolean get() = held > 0 || readAloudHeld
    /** Follows [refresh], for the listening on the lock screen. */
    var onRefresh: () -> Unit = {}

    /** Set while a voice conversation (or a dictation) holds the microphone. */
    var microphoneHeld: Boolean
        get() = held > 0
        set(value) { held = if (value) 1 else 0; refresh() }

    /** Called by foreground activities on Android 10+ when multi-resume focus changes. */
    fun onTopResumedChanged(isTopResumed: Boolean) {
        if (topResumed == isTopResumed) return
        topResumed = isTopResumed
        refresh()
    }

    init {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                resumed++
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !activity.isInMultiWindowMode) {
                    topResumed = true
                }
                refresh()
            }
            override fun onActivityPaused(activity: Activity) {
                resumed = (resumed - 1).coerceAtLeast(0)
                if (resumed == 0) topResumed = false
                refresh()
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    private fun phrases(): List<String> = prefs.wakePhrases(profile()).filter(WakePhraseMatcher::isUsable)

    private fun canListenIgnoringOtherAudio(): Boolean =
        resumed > 0 && topResumed && held == 0 && !readAloudHeld && phrases().isNotEmpty() &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            recognitionAvailable()

    private fun shouldListen(): Boolean =
        canListenIgnoringOtherAudio() && !otherAudio.isPlaying()

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == handler.looper) block() else handler.post(block)
    }

    private fun fireReadAloudReady() {
        val ready = readAloudReady ?: return
        readAloudReady = null
        ready()
    }

    private fun stopForIneligible() {
        monitorEpoch++
        monitoringOtherAudio = false
        lastMediaPlaying = null
        otherAudio.stop()
        if (recognizer != null || restartRunnable != null || !restorePending) end()
    }

    /** Pauses wake listening for Read Aloud and invokes [onReady] after any stop-chime tail ends. */
    fun pauseForReadAloud(onReady: () -> Unit) = onMain {
        readAloudHeld = true
        readAloudReady = onReady
        onRefresh()
        stopForIneligible()
        if (!restorePending) fireReadAloudReady()
    }

    /** Releases the Read Aloud pause so wake listening resumes if still eligible. */
    fun resumeFromReadAloud() = onMain {
        if (!readAloudHeld && readAloudReady == null) return@onMain
        readAloudHeld = false
        readAloudReady = null
        refresh()
    }

    /** Starts or stops listening to match what should be happening now. */
    fun refresh() {
        onRefresh()
        handler.post {
            if (!canListenIgnoringOtherAudio()) {
                stopForIneligible()
                return@post
            }
            if (!monitoringOtherAudio) {
                val epoch = ++monitorEpoch
                monitoringOtherAudio = otherAudio.start(handler) { playing ->
                    handler.post {
                        if (!monitoringOtherAudio || epoch != monitorEpoch || lastMediaPlaying == playing) return@post
                        lastMediaPlaying = playing
                        if (playing) {
                            if (recognizer != null || restartRunnable != null) end()
                        } else if (canListenIgnoringOtherAudio() && recognizer == null && restartRunnable == null) {
                            if (otherAudio.isPlaying()) {
                                lastMediaPlaying = true
                            } else {
                                begin()
                            }
                        }
                    }
                }
            }
            val playingNow = otherAudio.isPlaying()
            lastMediaPlaying = playingNow
            if (playingNow) {
                if (recognizer != null || restartRunnable != null) end()
            } else if (recognizer == null && restartRunnable == null) {
                begin()
            }
        }
    }

    private fun suppressNow() {
        handler.removeCallbacks(restoreAudioRunnable)
        restorePending = false
        if (!cueSuppressor.isSuppressed) {
            suppressedAtMs = SystemClock.elapsedRealtime()
        }
        cueSuppressor.suppress()
    }

    private fun restoreNow() {
        suppressedAtMs = null
        teardownTailUntilMs = 0L
        cueSuppressor.restore()
    }

    private fun scheduleAudioRestore(delayMillis: Long) {
        handler.removeCallbacks(restoreAudioRunnable)
        if (!cueSuppressor.isSuppressed) {
            restorePending = false
            return
        }
        restorePending = true
        handler.postDelayed(restoreAudioRunnable, delayMillis)
    }

    private fun teardownRecognizer(suppressStopChime: Boolean) {
        val current = recognizer ?: return
        if (suppressStopChime) suppressNow()
        recognizer = null
        teardownTailUntilMs = SystemClock.elapsedRealtime() + CHIME_TAIL_MILLIS
        current.setRecognitionListener(null)
        runCatching { current.cancel() }
        runCatching { current.destroy() }
    }

    private fun cancelTimers() {
        restartRunnable?.let(handler::removeCallbacks)
        restartRunnable = null
        watchdogRunnable?.let(handler::removeCallbacks)
        watchdogRunnable = null
    }

    private fun logSegmentEnd(readyForSpeechAt: Long?, now: Long) {
        val sinceReady = readyForSpeechAt?.let { (now - it).coerceAtLeast(0L) }
        val suppressed = suppressedAtMs?.let { at -> if (readyForSpeechAt != null) at - readyForSpeechAt else at }
        Log.i(VOICE_LOG_TAG, "wake segment end sinceReady=${sinceReady ?: -1} suppressedAt=${suppressed ?: "none"}")
    }

    private fun end() {
        generation++
        cancelTimers()
        currentMaker = workingMaker
        failures = 0
        val hadRecognizer = recognizer != null
        teardownRecognizer(suppressStopChime = hadRecognizer)
        when {
            hadRecognizer -> scheduleAudioRestore(CHIME_TAIL_MILLIS)
            restorePending -> Unit // Preserve the already-scheduled restoration deadline.
            else -> {
                val remainingTail = teardownTailUntilMs - SystemClock.elapsedRealtime()
                if (remainingTail > 0L) scheduleAudioRestore(remainingTail) else restoreNow()
            }
        }
    }

    private fun begin() {
        cancelTimers()
        // Hold earcon suppression across the entire wake session; only end() releases it.
        suppressNow()
        val gen = ++generation
        // The same chain dictation uses, best first: one that keeps failing gives way to the next.
        val availableMakers = makers()
        val index = availableMakers.indexOfFirst { it.first == currentMaker }.coerceAtLeast(0)
        val maker = availableMakers.getOrNull(index)
        val makerName = maker?.first
        val nextMaker = availableMakers.getOrNull(index + 1)?.first
        // Kept across healthy short restarts: tearing down and rebinding at once disconnects on Android 16+.
        val reused = recognizer?.takeIf { makerName != null && makerName == currentMaker }
        currentMaker = makerName
        val r = reused ?: run {
            teardownRecognizer(suppressStopChime = false)
            runCatching { maker?.second?.invoke() }.getOrNull()
                ?: return fail("not created", nextMaker, switchNow = true)
        }
        recognizer = r
        val attemptStartedAt = SystemClock.elapsedRealtime()
        var readyForSpeechAt: Long? = null
        r.setRecognitionListener(object : RecognitionListener {
            private var heardPartial = false
            private var speaking = false
            private var proactiveEndPending = false

            private fun armWatchdog() {
                watchdogRunnable?.let(handler::removeCallbacks)
                val task = Runnable {
                    watchdogRunnable = null
                    if (gen != generation) return@Runnable
                    if (heardPartial || workingMaker == makerName) restart(1_000)
                    else fail("stall", nextMaker, switchNow = true)
                }
                watchdogRunnable = task
                handler.postDelayed(task, CYCLE_TIMEOUT_MILLIS)
            }

            private fun endSegmentNow() {
                // Mute before stopListening() crosses binder so the stop chime cannot race the callback.
                suppressNow()
                runCatching { r.stopListening() }
            }

            override fun onReadyForSpeech(params: Bundle?) {
                if (gen != generation) return
                val now = SystemClock.elapsedRealtime()
                readyForSpeechAt = now
                if (reused == null) Log.i(VOICE_LOG_TAG, "wake ready maker=$makerName bindMs=${(now - attemptStartedAt).coerceAtLeast(0L)}")
                // Proactively mute and stop just before the 25 s segment expires so the service
                // cannot emit its stop earcon ahead of our callback; defer while speech is active.
                handler.postDelayed(
                    {
                        if (gen != generation) return@postDelayed
                        if (speaking) {
                            suppressNow()
                            proactiveEndPending = true
                        } else {
                            endSegmentNow()
                        }
                    },
                    PROACTIVE_END_MILLIS,
                )
                armWatchdog()
            }

            override fun onBeginningOfSpeech() {
                if (gen != generation) return
                speaking = true
                // Speech extends when completeSilenceMillis is satisfied, so re-arm the stall watchdog.
                armWatchdog()
            }
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                if (gen != generation) return
                speaking = false
                suppressNow()
                if (proactiveEndPending) {
                    proactiveEndPending = false
                    endSegmentNow()
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
            override fun onPartialResults(partialResults: Bundle?) {
                if (gen != generation) return
                val candidates = candidates(partialResults)
                if (candidates.isNotEmpty()) { heardPartial = true; worked() }
                heard(candidates)
            }
            override fun onResults(results: Bundle?) {
                if (gen != generation) return
                worked()
                if (!heard(candidates(results))) {
                    logSegmentEnd(readyForSpeechAt, SystemClock.elapsedRealtime())
                    restart(300)
                }
            }
            override fun onSegmentResults(segmentResults: Bundle) = onPartialResults(segmentResults)
            override fun onEndOfSegmentedSession() {
                if (gen != generation) return
                val now = SystemClock.elapsedRealtime()
                val sinceReadyMs = readyForSpeechAt?.let { now - it }
                logSegmentEnd(readyForSpeechAt, now)
                if (!heardPartial && (sinceReadyMs == null || sinceReadyMs < RecognizerFallback.IMMEDIATE_FAILURE_WINDOW_MS)) {
                    fail("segment-end", nextMaker)
                } else {
                    worked()
                    restart(300)
                }
            }
            override fun onError(error: Int) {
                if (gen != generation) return
                val now = SystemClock.elapsedRealtime()
                val sinceReadyMs = readyForSpeechAt?.let { now - it }
                if (wakeErrorIsFailure(error, sinceReadyMs)) {
                    fail("error=$error", nextMaker)
                } else {
                    logSegmentEnd(readyForSpeechAt, now)
                    worked()
                    restart(300)
                }
            }
        })
        handler.postDelayed({ if (gen == generation && readyForSpeechAt == null) fail("ready-timeout", nextMaker, switchNow = true) }, READY_TIMEOUT_MILLIS)
        runCatching {
            r.startListening(
                SpeechRecognizers.buildIntent(app, SpeechRecognizerProfile.Wake, phrases()).apply {
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                },
            )
        }.onFailure { if (gen == generation) fail("not started", nextMaker, switchNow = true) }
    }

    private fun worked() {
        failures = 0
        workingMaker = currentMaker
    }

    /** A few tries, then the next recognizer gets its own; after the last, wake stops until the next refresh. */
    private fun fail(reason: String, nextMaker: String?, switchNow: Boolean = false) {
        failures++
        Log.w(VOICE_LOG_TAG, "wake failed $reason maker=$currentMaker failures=$failures")
        if ((switchNow && nextMaker != null) || failures >= MAXIMUM_FAILURES) {
            if (nextMaker == null) {
                workingMaker = null
                return end()
            }
            failures = 0
            currentMaker = nextMaker
            Log.i(VOICE_LOG_TAG, "wake switch maker=$nextMaker")
        }
        restart(1_500)
    }

    private fun restart(delayMillis: Long) {
        val nextGen = ++generation
        cancelTimers()
        suppressNow()
        // Short restarts keep the bound recognizer (rebinding at once disconnects on Android 16+);
        // longer backoffs tear it down while keeping suppression held until end().
        if (delayMillis > CHIME_TAIL_MILLIS) {
            teardownRecognizer(suppressStopChime = false)
        }
        val next = Runnable {
            restartRunnable = null
            if (nextGen == generation) if (shouldListen()) begin() else end()
        }
        restartRunnable = next
        handler.postDelayed(next, delayMillis)
    }

    private fun candidates(bundle: Bundle?): List<String> = wakeCandidates(
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty(),
        bundle?.getStringArrayList(SpeechRecognizers.EXTRA_UNSTABLE_TEXT).orEmpty(),
    )

    private fun heard(candidates: List<String>): Boolean {
        val phrases = phrases()
        for (text in candidates) {
            if (WakePhraseMatcher.match(text, phrases) != null) {
                // Stopped before the announcement, so the microphone is free to be taken.
                end()
                _detections.tryEmit(prefs.wakeStartsFresh)
                return true
            }
        }
        return false
    }

    internal companion object {
        const val MAXIMUM_FAILURES = 3
        const val READY_TIMEOUT_MILLIS = 5_000L
        /** Keeps suppression through Android's remote recognition service start/stop earcon tail. */
        const val CHIME_TAIL_MILLIS = 600L
        /** Proactively mute and stop just before [SpeechRecognizerProfile.Wake]'s 25 s segment expires. */
        val PROACTIVE_END_MILLIS = SpeechRecognizerProfile.Wake.minimumLengthMillis - CHIME_TAIL_MILLIS
        private const val WATCHDOG_SLACK_MILLIS = 5_000L
        /** Derived from [SpeechRecognizerProfile.Wake] so speech mid-segment cannot trip the stall watchdog. */
        val CYCLE_TIMEOUT_MILLIS =
            SpeechRecognizerProfile.Wake.minimumLengthMillis +
                SpeechRecognizerProfile.Wake.completeSilenceMillis +
                WATCHDOG_SLACK_MILLIS
    }
}

/** Non-blank stable results with the recognizer's unstable tail, plus their combination when both have text. */
internal fun wakeCandidates(results: List<String>, unstable: List<String>): List<String> {
    val stable = results.filter { it.isNotBlank() }
    val draft = unstable.filter { it.isNotBlank() }
    val combined = if (stable.isNotEmpty() && draft.isNotEmpty()) listOf("${stable.first()} ${draft.first()}") else emptyList()
    return stable + combined + draft
}

/** Silence is normal while wake listens, unless it comes before or right after ready: then the recognizer is broken. */
// One that never calls onReadyForSpeech is treated as broken too, as dictation does.
internal fun wakeErrorIsFailure(error: Int, sinceReadyMs: Long?): Boolean = when (error) {
    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
        sinceReadyMs == null || sinceReadyMs < RecognizerFallback.IMMEDIATE_FAILURE_WINDOW_MS
    else -> true
}
