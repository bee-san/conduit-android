package app.conduit.android.ui

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.conduit.android.data.Attachment
import app.conduit.android.data.AttachmentStaging
import app.conduit.android.data.ChatDeviceSettings
import app.conduit.android.data.PictureUpload
import app.conduit.android.data.StageResult
import app.conduit.android.data.tr
import app.conduit.android.launch.SharedPictureKind
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.voice.VoiceCall
import app.conduit.android.voice.live.GeminiLiveConversationController
import app.conduit.android.voice.live.GptLiveConversationController
import app.conduit.android.voice.live.GptLiveInstructions
import app.conduit.android.voice.live.LiveVoicePhotoFrame
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.util.concurrent.Executor
import kotlin.coroutines.resumeWithException

/**
 * The call screen's Camera (iOS `CameraCapture` over a voice screen): one still, looked at before it is used.
 * It runs inside Conduit because another app's camera would put the call in the background, where Android
 * silences its microphone.
 */
@Composable
internal fun CallCamera(onUse: (Bitmap) -> Unit, onFailed: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val hasBack = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA) }
    val hasFront = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT) }
    val camera = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_CAPTURE)
            cameraSelector = if (hasBack) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
            // Hermes is sent no more than this many pixels anyway.
            imageCaptureResolutionSelector = ResolutionSelector.Builder().setResolutionStrategy(
                ResolutionStrategy(
                    Size(PictureUpload.MAX_PIXEL_SIZE, PictureUpload.MAX_PIXEL_SIZE * 3 / 4),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
                ),
            ).build()
        }
    }
    var ready by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner) {
        var open = true
        camera.bindToLifecycle(lifecycleOwner)
        onCameraStarted(camera.initializationFuture, ContextCompat.getMainExecutor(context)) { started ->
            if (open) { if (started) ready = true else onFailed() }
        }
        onDispose {
            open = false
            camera.unbind()
        }
    }
    var capturing by remember { mutableStateOf(false) }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    BackHandler(onBack = onClose)

    Column(
        modifier = Modifier.fillMaxSize().background(Color.Black).blockTouches().safeDrawingPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        IconButton(onClick = onClose) { Icon(ConduitIcons.Xmark, contentDescription = tr("Close"), tint = Color.White) }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            // Stays under a taken photo: a new preview would forget which way the phone is held.
            AndroidView(
                factory = {
                    PreviewView(it).apply {
                        // The whole frame, so what is shown is what is sent.
                        scaleType = PreviewView.ScaleType.FIT_CENTER
                        controller = camera
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            photo?.let { taken ->
                Image(
                    bitmap = remember(taken) { taken.asImageBitmap() },
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().background(Color.Black),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val taken = photo
            if (taken == null) {
                Spacer(Modifier.size(48.dp))
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .alpha(if (ready && !capturing) 1f else 0.4f)
                        .border(4.dp, Color.White, CircleShape)
                        .padding(8.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable(enabled = ready && !capturing, role = Role.Button) {
                            capturing = true
                            scope.launch {
                                try {
                                    photo = camera.takePhoto()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Throwable) {
                                    onFailed()
                                } finally {
                                    capturing = false
                                }
                            }
                        }
                        .semantics { contentDescription = tr("Take a photo") },
                )
                if (hasBack && hasFront) {
                    IconButton(
                        enabled = !capturing,
                        onClick = {
                            camera.cameraSelector = if (camera.cameraSelector == CameraSelector.DEFAULT_BACK_CAMERA) {
                                CameraSelector.DEFAULT_FRONT_CAMERA
                            } else {
                                CameraSelector.DEFAULT_BACK_CAMERA
                            }
                        },
                    ) { Icon(ConduitIcons.Refresh, contentDescription = tr("Switch camera"), tint = Color.White) }
                } else {
                    Spacer(Modifier.size(48.dp))
                }
            } else {
                ConduitAccentButton(label = tr("Try again"), onClick = { photo = null }, style = AccentButtonStyle.TONAL)
                ConduitAccentButton(label = tr("Use"), onClick = { onUse(taken) })
            }
        }
    }
}

/** Tells [onResult] whether the camera started: the future also completes when it couldn't. */
internal fun onCameraStarted(start: ListenableFuture<*>, executor: Executor, onResult: (Boolean) -> Unit) =
    start.addListener({ onResult(runCatching { start.get() }.isSuccess) }, executor)

/** One still as an upright bitmap. */
private suspend fun CameraController.takePhoto(): Bitmap = suspendCancellableCoroutine { continuation ->
    takePicture(
        Dispatchers.Default.asExecutor(),
        object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) = continuation.resumeWith(
                runCatching { image.use { it.toBitmap().rotated(it.imageInfo.rotationDegrees) } },
            )

            override fun onError(exception: ImageCaptureException) = continuation.resumeWithException(exception)
        },
    )
}

private fun Bitmap.rotated(degrees: Int): Bitmap =
    if (degrees == 0) this else Bitmap.createBitmap(this, 0, 0, width, height, Matrix().apply { postRotate(degrees.toFloat()) }, true)

/**
 * Puts a call's [photo] on the call's chat for its next turn to Hermes, and tells the live model it is there
 * (iOS `AppState.addVoicePhoto`). Returns what to tell the user when it couldn't be added. A call closed
 * meanwhile cancels this, and the photo is deleted.
 */
internal suspend fun addCallPhoto(
    context: Context,
    photo: Bitmap,
    viewModel: ChatViewModel,
    live: VoiceCall?,
): String? {
    var staged: Attachment? = null
    try {
        var frame: ByteArray? = null
        val result = withContext(Dispatchers.IO) {
            if (live is GeminiLiveConversationController && live.provider.takesPhotos) frame = LiveVoicePhotoFrame.jpeg(photo)
            stagePhoto(context, photo).also { staged = (it as? StageResult.Staged)?.attachment }
        }
        return when (result) {
            is StageResult.Staged -> if (viewModel.addVoicePhoto(result.attachment)) {
                staged = null
                when (live) {
                    is GeminiLiveConversationController -> live.sharePhoto(frame)
                    is GptLiveConversationController -> live.notePendingPicture(GptLiveInstructions.pictureNotice(SharedPictureKind.PHOTO))
                }
                null
            } else {
                tr("The photo goes to the call's chat. Ask for something first, so the call has a chat, then add it.")
            }
            is StageResult.TooLarge -> result.message
            is StageResult.Failed -> photoNotSavedMessage()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        // Out of memory for a large photo, too: the call goes on without it.
        return photoNotSavedMessage()
    } finally {
        staged?.let(AttachmentStaging::delete)
    }
}

internal fun photoNotSavedMessage(): String = tr("Conduit couldn't save the photo. Try again.")

/** compress() answers false when writing stops halfway, as on a full disk: the cut file isn't a photo. */
internal fun writePhoto(photo: Bitmap, to: OutputStream) =
    check(photo.compress(Bitmap.CompressFormat.JPEG, PictureUpload.JPEG_QUALITY, to))

private fun stagePhoto(context: Context, photo: Bitmap): StageResult {
    val file = AttachmentStaging.cameraFile(context)
    return try {
        file.outputStream().use { writePhoto(photo, it) }
        AttachmentStaging.stageCameraShot(context, file, ChatDeviceSettings.attachmentLimitMegabytes())
    } catch (e: Throwable) {
        file.delete()
        throw e
    }
}
