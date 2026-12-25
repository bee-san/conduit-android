package app.conduit.android.voice.live

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.conduit.android.data.tr
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import livekit.org.webrtc.AudioSource
import livekit.org.webrtc.AudioTrack
import livekit.org.webrtc.DataChannel
import livekit.org.webrtc.IceCandidate
import livekit.org.webrtc.MediaConstraints
import livekit.org.webrtc.MediaStream
import livekit.org.webrtc.PeerConnection
import livekit.org.webrtc.PeerConnectionFactory
import livekit.org.webrtc.RtpReceiver
import livekit.org.webrtc.SdpObserver
import livekit.org.webrtc.SessionDescription
import livekit.org.webrtc.audio.JavaAudioDeviceModule

/**
 * The transport of one GPT-Live session (iOS `GPTLivePeer`), a seam that keeps the session and its controller
 * testable without WebRTC or audio hardware. Called on the main thread, which is also where [Listener] is called.
 */
interface GptLivePeer {
    interface Listener {
        fun onConnected()

        /** ICE lost the path for now (true), or found it again (false). */
        fun onInterrupted(interrupted: Boolean)

        /** The connection failed or closed. */
        fun onDisconnected()

        /** The microphone couldn't be opened, or stopped. */
        fun onMicrophoneFailed()

        /** One text message from the data channel. */
        fun onMessage(text: String)
    }

    /** 0..1, how loud the microphone and the model are right now. */
    val inputLevel: Float
    val outputLevel: Float

    /** Opens the microphone and the data channel, and returns the SDP offer with its ICE candidates in it. */
    suspend fun makeOffer(): String
    suspend fun acceptAnswer(sdp: String)

    /** False when the data channel isn't open or refused the message. */
    fun send(text: String): Boolean

    /** Muting disables a track: GPT-Live has no event for it. Both can be set before the call connects. */
    fun setMicrophoneEnabled(enabled: Boolean)
    fun setSpeakerEnabled(enabled: Boolean)
    fun close()
}

/**
 * [GptLivePeer] over WebRTC: the microphone and the model's voice are audio tracks, which WebRTC records, plays and
 * echo-cancels itself. Everything that touches WebRTC runs on one thread of its own, so closing never races the setup.
 */
class WebRtcGptLivePeer(
    context: Context,
    private val listener: GptLivePeer.Listener,
    /** Null in a call from Hermes, whose audio Android's call system routes. */
    private val route: GptLiveAudioRoute?,
) : GptLivePeer {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "conduit-gpt-live") }
    private val webRtc = executor.asCoroutineDispatcher()

    private var factory: PeerConnectionFactory? = null
    private var connection: PeerConnection? = null
    private var microphoneSource: AudioSource? = null
    private var microphone: AudioTrack? = null
    /** Also read on the main thread, by [send]. */
    @Volatile private var channel: DataChannel? = null

    @Volatile private var microphoneEnabled = true
    @Volatile private var speakerEnabled = true
    @Volatile private var closed = false
    private var interrupted = false

    private val input = LevelMeter()
    private val output = LevelMeter()
    override val inputLevel: Float get() = if (microphoneEnabled) input.level else 0f
    override val outputLevel: Float get() = if (speakerEnabled) output.level else 0f

    override suspend fun makeOffer(): String {
        route?.start()
        return withContext(webRtc) {
            if (closed) throw offerFailed()
            connect()
            try {
                val offer = describe { live().createOffer(it, MediaConstraints()) } ?: throw offerFailed()
                describe { live().setLocalDescription(it, offer) }
            } catch (e: SdpException) {
                Log.w(TAG, "GPT-Live's offer failed: ${e.message}")
                throw offerFailed()
            }
            // Candidates of the phone's own addresses come almost at once; the offer goes with those it has.
            withTimeoutOrNull(ICE_GATHERING_TIMEOUT_MS) {
                while (live().iceGatheringState() != PeerConnection.IceGatheringState.COMPLETE) delay(50)
            }
            live().localDescription?.description?.takeIf { it.isNotEmpty() } ?: throw offerFailed()
        }
    }

    /** The connection, asked for anew after every wait: WebRTC crashes the app when a disposed one is used. */
    private fun live(): PeerConnection = connection?.takeIf { !closed } ?: throw offerFailed()

    private fun connect() {
        initialize(context)
        val device = JavaAudioDeviceModule.builder(context)
            .setSamplesReadyCallback { input.feed(it.data) }
            .setPlaybackSamplesReadyCallback { output.feed(it.data) }
            .setAudioRecordErrorCallback(MicrophoneErrors())
            .createAudioDeviceModule()
        val factory = PeerConnectionFactory.builder().setAudioDeviceModule(device).createPeerConnectionFactory()
            .also { factory = it }
        // The factory holds its own reference.
        device.release()
        // GPT-Live's answer carries its own address: no STUN or TURN server is needed.
        val configuration = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }
        val peer = factory.createPeerConnection(configuration, ConnectionObserver()) ?: throw offerFailed()
        connection = peer
        val processing = MediaConstraints().apply {
            listOf("googEchoCancellation", "googAutoGainControl", "googNoiseSuppression").forEach {
                optional.add(MediaConstraints.KeyValuePair(it, "true"))
            }
        }
        val source = factory.createAudioSource(processing).also { microphoneSource = it }
        val track = factory.createAudioTrack("conduit-microphone", source).also { microphone = it }
        // A call muted before it connected sends nothing from the start.
        track.setEnabled(microphoneEnabled)
        peer.addTrack(track, listOf("conduit"))
        // Before the offer, so that the offer negotiates it.
        val events = peer.createDataChannel(GptLiveProtocol.DATA_CHANNEL, DataChannel.Init()) ?: throw offerFailed()
        events.registerObserver(ChannelObserver(events))
        channel = events
    }

    override suspend fun acceptAnswer(sdp: String) = withContext(webRtc) {
        val peer = connection
        if (closed || peer == null) throw answerRejected()
        try {
            describe { peer.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, sdp)) }
        } catch (e: SdpException) {
            Log.w(TAG, "GPT-Live's answer was rejected: ${e.message}")
            throw answerRejected()
        }
        applySpeaker()
    }

    override fun send(text: String): Boolean {
        if (closed) return false
        val open = channel?.takeIf { it.state() == DataChannel.State.OPEN } ?: return false
        return open.send(DataChannel.Buffer(ByteBuffer.wrap(text.toByteArray()), false))
    }

    override fun setMicrophoneEnabled(enabled: Boolean) {
        microphoneEnabled = enabled
        if (!closed) executor.execute { microphone?.setEnabled(microphoneEnabled) }
    }

    override fun setSpeakerEnabled(enabled: Boolean) {
        speakerEnabled = enabled
        if (!closed) executor.execute { applySpeaker() }
    }

    /** The model's track exists only once the answer is in, so a mute made before that is applied then. */
    private fun applySpeaker() {
        connection?.receivers?.forEach { (it.track() as? AudioTrack)?.setEnabled(speakerEnabled) }
    }

    override fun close() {
        if (closed) return
        closed = true
        // After whatever [connect] is still making, so that all of it is let go.
        executor.execute {
            channel?.unregisterObserver()
            channel?.close()
            channel?.dispose()
            connection?.dispose()
            microphone?.dispose()
            microphoneSource?.dispose()
            factory?.dispose()
            channel = null
            connection = null
            microphone = null
            microphoneSource = null
            factory = null
        }
        executor.shutdown()
        route?.stop()
    }

    /** WebRTC reports on its own threads; the listener hears of it on the main one, in the same order. */
    private fun report(event: GptLivePeer.Listener.() -> Unit) {
        main.post { if (!closed) listener.event() }
    }

    private inner class MicrophoneErrors : JavaAudioDeviceModule.AudioRecordErrorCallback {
        override fun onWebRtcAudioRecordInitError(message: String?) = failed(message)
        override fun onWebRtcAudioRecordStartError(code: JavaAudioDeviceModule.AudioRecordStartErrorCode?, message: String?) = failed(message)
        override fun onWebRtcAudioRecordError(message: String?) = failed(message)

        private fun failed(message: String?) {
            Log.w(TAG, "The microphone failed: $message")
            report { onMicrophoneFailed() }
        }
    }

    private inner class ConnectionObserver : PeerConnection.Observer {
        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
            when (state) {
                PeerConnection.PeerConnectionState.CONNECTED -> report {
                    onConnected()
                    if (interrupted) { interrupted = false; onInterrupted(false) }
                }
                PeerConnection.PeerConnectionState.DISCONNECTED -> report {
                    if (!interrupted) { interrupted = true; onInterrupted(true) }
                }
                PeerConnection.PeerConnectionState.FAILED, PeerConnection.PeerConnectionState.CLOSED -> report { onDisconnected() }
                else -> Unit
            }
        }

        override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit
        override fun onIceCandidate(candidate: IceCandidate?) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
        override fun onAddStream(stream: MediaStream?) = Unit
        override fun onRemoveStream(stream: MediaStream?) = Unit
        override fun onDataChannel(channel: DataChannel?) = Unit
        override fun onRenegotiationNeeded() = Unit
        override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) = Unit
    }

    private inner class ChannelObserver(private val events: DataChannel) : DataChannel.Observer {
        override fun onBufferedAmountChange(previousAmount: Long) = Unit

        override fun onStateChange() {
            if (events.state() == DataChannel.State.CLOSED) report { onDisconnected() }
        }

        override fun onMessage(buffer: DataChannel.Buffer) {
            if (buffer.binary) return
            // The buffer is only valid during this call.
            val text = Charsets.UTF_8.decode(buffer.data).toString()
            report { onMessage(text) }
        }
    }

    private class SdpException(message: String?) : Exception(message)

    /** Runs one SDP step and waits for it: the description it made, or null for a step that only sets one. */
    private suspend fun describe(step: (SdpObserver) -> Unit): SessionDescription? = suspendCancellableCoroutine { waiting ->
        step(object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription?) = waiting.resume(description)
            override fun onSetSuccess() = waiting.resume(null)
            override fun onCreateFailure(error: String?) = waiting.resumeWithException(SdpException(error))
            override fun onSetFailure(error: String?) = waiting.resumeWithException(SdpException(error))
        })
    }

    private companion object {
        const val TAG = "ConduitGptLive"
        const val ICE_GATHERING_TIMEOUT_MS = 3_000L

        private var initialized = false

        /** Once per process: WebRTC doesn't allow it while a factory exists, and a reconnect may overlap the old one. */
        @Synchronized
        fun initialize(context: Context) {
            if (initialized) return
            PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions())
            initialized = true
        }

        fun offerFailed() = GptLiveException(tr("Couldn't prepare the GPT-Live call."))
        fun answerRejected() = GptLiveException(tr("GPT-Live's call answer couldn't be used."))
    }
}

/**
 * Where a GPT-Live call plays and listens: a headset when one is connected, else the loudspeaker, as iOS'
 * capture policy (`defaultToSpeaker`) has it. Without this Android plays call audio through the earpiece.
 */
class GptLiveAudioRoute(context: Context) {
    private val audio = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var running = false

    private val deviceChanges = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = apply()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = apply()
    }

    fun start() {
        if (running) return
        running = true
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        // Reports the devices already there at once, which makes the first choice.
        audio.registerAudioDeviceCallback(deviceChanges, Handler(Looper.getMainLooper()))
    }

    fun stop() {
        if (!running) return
        running = false
        audio.unregisterAudioDeviceCallback(deviceChanges)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) audio.clearCommunicationDevice() else legacyRoute(null)
        audio.mode = AudioManager.MODE_NORMAL
    }

    private fun apply() {
        if (!running) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val devices = audio.availableCommunicationDevices
            val type = preferred(devices.map { it.type })
            devices.firstOrNull { it.type == type }?.let(audio::setCommunicationDevice)
        } else {
            legacyRoute(preferred(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }))
        }
    }

    @Suppress("DEPRECATION") // The only routing there is before Android 12.
    private fun legacyRoute(type: Int?) {
        val bluetooth = type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        if (bluetooth != audio.isBluetoothScoOn) {
            if (bluetooth) audio.startBluetoothSco() else audio.stopBluetoothSco()
            audio.isBluetoothScoOn = bluetooth
        }
        audio.isSpeakerphoneOn = type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
    }

    companion object {
        /** Best first. */
        @SuppressLint("InlinedApi") // Plain numbers: an older phone never reports the newer ones.
        private val ORDER = listOf(
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        )

        /** The device type to use of those in [types]; null leaves the choice to Android. */
        fun preferred(types: Collection<Int>): Int? = ORDER.firstOrNull { it in types }
    }
}
