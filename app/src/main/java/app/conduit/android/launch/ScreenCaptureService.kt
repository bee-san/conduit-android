package app.conduit.android.launch

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.graphics.createBitmap
import app.conduit.android.ConduitApp
import app.conduit.android.MainActivity
import app.conduit.android.R
import app.conduit.android.data.Attachment
import app.conduit.android.data.AttachmentStaging
import app.conduit.android.data.ChatDeviceSettings
import app.conduit.android.data.StageResult
import app.conduit.android.data.tr
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Short-lived `mediaProjection` foreground service that captures a single RGBA frame,
 * encodes a lossless PNG, immediately releases `ImageReader` / `VirtualDisplay` /
 * `MediaProjection`, stages via [AttachmentStaging.stageScreenshot], enqueues into
 * [ConduitApp.screenQuestions], and hands off launch of [MainActivity] to the live
 * foreground [ScreenCaptureActivity] (with a clickable notification fallback when
 * backgrounded so Android 10–15 BAL never strands the screenshot).
 *
 * Projection tokens are single-use and never cached. `FLAG_SECURE` windows render
 * black by OS design; Conduit never attempts to work around it.
 */
class ScreenCaptureService : Service() {

    private val frameCaptured = AtomicBoolean(false)
    private val serviceFinished = AtomicBoolean(false)
    private val completionSignaled = AtomicBoolean(false)
    private val imageLock = Any()
    private var capturing = false
    private var activeCaptureId: String? = null

    private var handlerThread: HandlerThread? = null
    private var handler: Handler? = null
    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel(this)
        // Android 14+ requires startForeground(..., MEDIA_PROJECTION) before getMediaProjection().
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            0
        }
        val entered = runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(this), fgsType)
        }.onFailure { Log.w(TAG, "Unable to enter mediaProjection foreground: ${it.javaClass.simpleName}") }.isSuccess
        if (!entered) {
            stopSelf()
            return START_NOT_STICKY
        }

        // If finishService() already ran before this late start arrived, tear down the FGS immediately.
        if (serviceFinished.get()) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
            return START_NOT_STICKY
        }

        val captureId = intent?.getStringExtra(EXTRA_CAPTURE_ID)?.takeIf { it.isNotBlank() }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val resultData = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_RESULT_DATA, Intent::class.java) }
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            if (!capturing) {
                activeCaptureId = captureId
                finishService()
            }
            return START_NOT_STICKY
        }
        if (capturing) return START_NOT_STICKY
        capturing = true
        activeCaptureId = captureId

        val options = CaptureOptions(
            preferVoice = intent.getBooleanExtra(EXTRA_PREFER_VOICE, false),
            startsNewChat = intent.getBooleanExtra(EXTRA_STARTS_NEW_CHAT, false),
            question = intent.getStringExtra(EXTRA_QUESTION)?.takeIf { it.isNotBlank() },
            untrustedExternal = intent.getBooleanExtra(EXTRA_UNTRUSTED_EXTERNAL, true),
        )
        val thread = HandlerThread("conduit-screen-capture").apply { start() }
        val captureHandler = Handler(thread.looper)
        val installed = synchronized(this) {
            if (serviceFinished.get()) {
                false
            } else {
                handlerThread = thread
                handler = captureHandler
                true
            }
        }
        if (!installed) {
            thread.quitSafely()
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
            return START_NOT_STICKY
        }
        captureHandler.postDelayed({ beginCapture(resultCode, resultData, options, captureHandler) }, CAPTURE_SETTLE_DELAY_MS)
        return START_NOT_STICKY
    }

    private fun beginCapture(resultCode: Int, resultData: Intent, options: CaptureOptions, captureHandler: Handler) {
        if (serviceFinished.get()) return
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val mediaProjection = runCatching { manager?.getMediaProjection(resultCode, resultData) }
            .onFailure { Log.w(TAG, "getMediaProjection failed: ${it.javaClass.simpleName}") }
            .getOrNull() ?: return finishService()

        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                releaseProjection()
                if (!frameCaptured.get()) finishService()
            }
        }
        // Android 14+ requires registering a MediaProjection.Callback before createVirtualDisplay.
        mediaProjection.registerCallback(callback, captureHandler)

        val (width, height, densityDpi) = displayDimensions()
        if (width <= 0 || height <= 0) {
            runCatching { mediaProjection.unregisterCallback(callback) }
            runCatching { mediaProjection.stop() }
            return finishService()
        }

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        // Register listener before publishing imageReader so teardown can never race with setup.
        reader.setOnImageAvailableListener({ onImageAvailable(it, options) }, captureHandler)
        val active = synchronized(this) {
            if (serviceFinished.get()) {
                false
            } else {
                projection = mediaProjection
                projectionCallback = callback
                imageReader = reader
                true
            }
        }
        if (!active) {
            runCatching { reader.setOnImageAvailableListener(null, null) }
            runCatching { reader.close() }
            runCatching { mediaProjection.unregisterCallback(callback) }
            runCatching { mediaProjection.stop() }
            return
        }

        captureHandler.postDelayed({ if (!frameCaptured.get()) finishService() }, CAPTURE_TIMEOUT_MS)

        val display = runCatching {
            mediaProjection.createVirtualDisplay(
                DISPLAY_NAME, width, height, densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, captureHandler,
            )
        }.onFailure { Log.w(TAG, "createVirtualDisplay failed: ${it.javaClass.simpleName}") }.getOrNull()
        if (display == null) return finishService()
        val keepDisplay = synchronized(this) {
            if (serviceFinished.get()) false else { virtualDisplay = display; true }
        }
        if (!keepDisplay) runCatching { display.release() }
    }

    private fun onImageAvailable(reader: ImageReader, options: CaptureOptions) {
        // Hold imageLock only across native Image acquisition and fast row-stride copy so
        // releaseProjection() cannot close the ImageReader while native plane buffers are read.
        val capturedFrame: Triple<ByteArray, Int, Int>? = synchronized(imageLock) {
            if (imageReader !== reader) return
            val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
            if (!frameCaptured.compareAndSet(false, true)) {
                image.close()
                return
            }
            runCatching {
                image.use { frame ->
                    val plane = frame.planes.firstOrNull() ?: return@use null
                    if (plane.pixelStride != RGBA_PIXEL_STRIDE) return@use null
                    val packed = ScreenCaptureStride.stripRowPadding(
                        plane.buffer, frame.width, frame.height, plane.pixelStride, plane.rowStride,
                    )
                    Triple(packed, frame.width, frame.height)
                }
            }.onFailure { Log.w(TAG, "Screen frame read failed: ${it.javaClass.simpleName}") }.getOrNull()
        }

        // Tear down MediaProjection and VirtualDisplay immediately after reading one frame.
        releaseProjection()

        val pngBytes = capturedFrame?.let { (packed, width, height) ->
            runCatching {
                val bitmap = createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(packed))
                    ByteArrayOutputStream().use { out ->
                        if (bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) out.toByteArray() else null
                    }
                } finally {
                    bitmap.recycle()
                }
            }.onFailure { Log.w(TAG, "Screen PNG encode failed: ${it.javaClass.simpleName}") }.getOrNull()
        }
        var delivered = false
        if (pngBytes != null) {
            when (val result = AttachmentStaging.stageScreenshot(this, pngBytes, "screenshot.png", ChatDeviceSettings.attachmentLimitMegabytes())) {
                is StageResult.Staged -> {
                    enqueueScreenshot(this, result.attachment, options)
                    if (completionSignaled.compareAndSet(false, true)) {
                        completeCapture(this, activeCaptureId, ready = true)
                    }
                    delivered = true
                }
                is StageResult.TooLarge -> Handler(Looper.getMainLooper()).post { Toast.makeText(applicationContext, result.message, Toast.LENGTH_LONG).show() }
                is StageResult.Failed -> Handler(Looper.getMainLooper()).post { Toast.makeText(applicationContext, result.message, Toast.LENGTH_LONG).show() }
            }
        }
        // A refused file has said why above; without a picture, finishService says so.
        if (pngBytes != null && !delivered && completionSignaled.compareAndSet(false, true)) {
            completeCapture(this, activeCaptureId, ready = false)
        }
        finishService()
    }

    private fun displayDimensions(): Triple<Int, Int, Int> {
        val metrics = resources.displayMetrics
        val densityDpi = metrics.densityDpi.coerceAtLeast(1)
        val bounds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getSystemService(WindowManager::class.java)?.currentWindowMetrics?.bounds
        } else {
            null
        }
        return if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
            Triple(bounds.width(), bounds.height(), densityDpi)
        } else {
            Triple(metrics.widthPixels, metrics.heightPixels, densityDpi)
        }
    }

    private fun releaseProjection() {
        val reader: ImageReader?
        val display: VirtualDisplay?
        val proj: MediaProjection?
        val cb: MediaProjection.Callback?
        synchronized(this) {
            reader = imageReader; imageReader = null
            display = virtualDisplay; virtualDisplay = null
            proj = projection; projection = null
            cb = projectionCallback; projectionCallback = null
        }
        if (reader != null) {
            synchronized(imageLock) {
                runCatching { reader.setOnImageAvailableListener(null, null) }
                runCatching { reader.close() }
            }
        }
        display?.let { runCatching { it.release() } }
        if (proj != null && cb != null) runCatching { proj.unregisterCallback(cb) }
        proj?.let { runCatching { it.stop() } }
    }

    private fun finishService() {
        if (!serviceFinished.compareAndSet(false, true)) return
        if (completionSignaled.compareAndSet(false, true)) {
            completeCapture(this, activeCaptureId, ready = false)
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(applicationContext, tr("Conduit couldn't take the screenshot. Try again."), Toast.LENGTH_LONG).show()
            }
        }
        val h: Handler?
        val thread: HandlerThread?
        synchronized(this) {
            h = handler; handler = null
            thread = handlerThread; handlerThread = null
        }
        h?.removeCallbacksAndMessages(null)
        releaseProjection()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
        thread?.quitSafely()
    }

    override fun onDestroy() {
        finishService()
        super.onDestroy()
    }

    internal data class CaptureOptions(
        val preferVoice: Boolean,
        val startsNewChat: Boolean,
        val question: String?,
        val untrustedExternal: Boolean,
    )

    companion object {
        const val CHANNEL_SCREEN_CAPTURE = "screen_capture"
        const val NOTIFICATION_ID = 42210
        const val FALLBACK_NOTIFICATION_ID = 42211
        private const val TAG = "ConduitScreenCapture"
        private const val DISPLAY_NAME = "ConduitScreenCapture"
        private const val RGBA_PIXEL_STRIDE = 4
        private const val CAPTURE_SETTLE_DELAY_MS = 250L
        private const val CAPTURE_TIMEOUT_MS = 4_000L

        internal const val EXTRA_CAPTURE_ID = "capture_id"
        internal const val EXTRA_RESULT_CODE = "result_code"
        internal const val EXTRA_RESULT_DATA = "result_data"
        internal const val EXTRA_PREFER_VOICE = "prefer_voice"
        internal const val EXTRA_STARTS_NEW_CHAT = "starts_new_chat"
        internal const val EXTRA_QUESTION = "question"
        internal const val EXTRA_UNTRUSTED_EXTERNAL = "untrusted_external"

        /**
         * Coordinates capture completion with a live foreground [ScreenCaptureActivity] so
         * [MainActivity] launches from the foreground Activity (BAL-safe on Android 10–16).
         * Falls back to a clickable notification if the Activity is gone or backgrounded.
         */
        private val handoffLock = Any()
        private var waiterCaptureId: String? = null
        private var waiterCallback: ((Boolean) -> Boolean)? = null
        private var completedCaptureId: String? = null
        private var completedReady: Boolean = false

        internal fun registerCaptureWaiter(captureId: String, onComplete: (ready: Boolean) -> Boolean) {
            val replay: Boolean? = synchronized(handoffLock) {
                if (completedCaptureId == captureId) {
                    val ready = completedReady
                    completedCaptureId = null
                    completedReady = false
                    ready
                } else {
                    waiterCaptureId = captureId
                    waiterCallback = onComplete
                    null
                }
            }
            if (replay != null) {
                runOnMain { onComplete(replay) }
            }
        }

        internal fun unregisterCaptureWaiter(captureId: String) {
            synchronized(handoffLock) {
                if (waiterCaptureId == captureId) {
                    waiterCaptureId = null
                    waiterCallback = null
                }
            }
        }

        internal fun clearHandoffStateForTest() {
            synchronized(handoffLock) {
                waiterCaptureId = null
                waiterCallback = null
                completedCaptureId = null
                completedReady = false
            }
        }

        internal fun completeCapture(context: Context, captureId: String?, ready: Boolean) {
            val callback: ((Boolean) -> Boolean)? = synchronized(handoffLock) {
                if (captureId != null && waiterCaptureId == captureId) {
                    val cb = waiterCallback
                    waiterCaptureId = null
                    waiterCallback = null
                    cb
                } else {
                    if (captureId != null) {
                        completedCaptureId = captureId
                        completedReady = ready
                    }
                    null
                }
            }
            if (callback != null) {
                val appCtx = context.applicationContext
                runOnMain {
                    val launched = runCatching { callback(ready) }.getOrDefault(false)
                    if (ready && !launched) postReadyNotification(appCtx)
                }
            } else if (ready) {
                postReadyNotification(context.applicationContext)
            }
        }

        private fun runOnMain(block: () -> Unit) {
            if (Looper.myLooper() == Looper.getMainLooper()) block() else Handler(Looper.getMainLooper()).post(block)
        }

        fun mainActivityIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }

        fun startIntent(
            context: Context,
            resultCode: Int,
            resultData: Intent,
            parsed: ParsedAskScreenIntent,
            captureId: String? = null,
        ): Intent = Intent(context, ScreenCaptureService::class.java).apply {
            captureId?.let { putExtra(EXTRA_CAPTURE_ID, it) }
            putExtra(EXTRA_RESULT_CODE, resultCode)
            putExtra(EXTRA_RESULT_DATA, resultData)
            putExtra(EXTRA_PREFER_VOICE, parsed.preferVoice)
            putExtra(EXTRA_STARTS_NEW_CHAT, parsed.startsNewChat)
            putExtra(EXTRA_UNTRUSTED_EXTERNAL, !parsed.trustedInternal)
            parsed.question?.let { putExtra(EXTRA_QUESTION, it) }
        }

        internal fun buildRequest(
            attachment: Attachment,
            options: CaptureOptions,
            dashboardId: String?,
            nowMs: Long = System.currentTimeMillis(),
        ): ScreenQuestionRequest = ScreenQuestionRequest(
            attachment = attachment,
            question = options.question,
            startWith = if (options.preferVoice && !options.untrustedExternal) ScreenQuestionStart.VOICE else ScreenQuestionStart.KEYBOARD,
            enqueuedAtMs = nowMs,
            startsNewChat = options.startsNewChat,
            profile = null,
            dashboardId = dashboardId,
            untrustedExternal = options.untrustedExternal,
        )

        internal fun enqueueScreenshot(
            context: Context,
            attachment: Attachment,
            options: CaptureOptions,
            nowMs: Long = System.currentTimeMillis(),
        ) {
            val app = context.applicationContext as? ConduitApp ?: return
            app.screenQuestions.recordUse(nowMs)
            app.screenQuestions.enqueue(buildRequest(attachment, options, app.dashboardRegistry.activeId(), nowMs))
        }

        internal fun cancelReadyNotification(context: Context) {
            runCatching { NotificationManagerCompat.from(context).cancel(FALLBACK_NOTIFICATION_ID) }
        }

        internal fun postReadyNotification(context: Context) {
            ensureChannel(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val pi = PendingIntent.getActivity(context, FALLBACK_NOTIFICATION_ID, mainActivityIntent(context), flags)
            val notification = NotificationCompat.Builder(context, CHANNEL_SCREEN_CAPTURE)
                .setSmallIcon(R.drawable.ic_stat_conduit)
                .setContentTitle(tr("Ask Hermes About Screen"))
                .setContentText(tr("Tap to open Conduit with your screenshot."))
                .setAutoCancel(true)
                .setContentIntent(pi)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            runCatching { NotificationManagerCompat.from(context).notify(FALLBACK_NOTIFICATION_ID, notification) }
        }

        fun ensureChannel(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (manager.getNotificationChannel(CHANNEL_SCREEN_CAPTURE) != null) return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_SCREEN_CAPTURE, tr("Ask Hermes About Screen"), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                    enableLights(false)
                    enableVibration(false)
                    setSound(null, null)
                },
            )
        }

        fun buildNotification(context: Context): Notification =
            NotificationCompat.Builder(context, CHANNEL_SCREEN_CAPTURE)
                .setSmallIcon(R.drawable.ic_stat_conduit)
                .setContentTitle(tr("Capturing screen…"))
                .setOngoing(true)
                .setSilent(true)
                .setShowWhen(false)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .build()
    }
}
