package com.abufaisal.nutday.ui.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class CameraFacing { BACK, FRONT }

sealed interface CameraEvent {
    data class Bound(
        val facing: CameraFacing,
        val hasFrontCamera: Boolean,
        val hasFlash: Boolean,
    ) : CameraEvent

    data object RecordingStarted : CameraEvent

    data class Finalized(
        val file: File,
        val durationMs: Long,
        val hasAudio: Boolean,
    ) : CameraEvent

    data class Failure(val message: String, val cause: Throwable? = null) : CameraEvent
}

/**
 * Owns the CameraX preview/video binding. Only Preview + VideoCapture are bound, so recording is
 * one continuous asset; shots are timestamps, not separate photos.
 */
@Singleton
class CameraController @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val mainExecutor = ContextCompat.getMainExecutor(context)
    private val _events = MutableSharedFlow<CameraEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<CameraEvent> = _events

    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var camera: Camera? = null
    private var recording: Recording? = null
    private var currentFacing = CameraFacing.BACK
    private var audioEnabled = false

    suspend fun bind(
        owner: LifecycleOwner,
        previewView: PreviewView,
        facing: CameraFacing,
        withAudio: Boolean,
    ) {
        if (recording != null) return
        currentFacing = facing
        audioEnabled = withAudio
        val cameraProvider = provider ?: runCatching {
            ProcessCameraProvider.getInstance(context).await()
        }.getOrElse { throwable ->
            _events.tryEmit(CameraEvent.Failure("Camera unavailable", throwable))
            return
        }.also {
            provider = it
        }
        val selector = if (facing == CameraFacing.FRONT) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }
        val hasFront = runCatching { cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }
            .getOrDefault(false)
        try {
            cameraProvider.unbindAll()
            val newPreview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }
            val recorder = Recorder.Builder()
                .setQualitySelector(
                    QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.HD)),
                )
                .build()
            val capture = VideoCapture.withOutput(recorder)
            val boundCamera = cameraProvider.bindToLifecycle(owner, selector, newPreview, capture)
            preview = newPreview
            videoCapture = capture
            camera = boundCamera
            _events.tryEmit(
                CameraEvent.Bound(
                    facing = facing,
                    hasFrontCamera = hasFront,
                    hasFlash = boundCamera.cameraInfo.hasFlashUnit(),
                ),
            )
        } catch (throwable: Throwable) {
            _events.tryEmit(CameraEvent.Failure("Camera unavailable", throwable))
        }
    }

    fun startRecording(file: File, withAudio: Boolean) {
        val capture = videoCapture ?: run {
            _events.tryEmit(CameraEvent.Failure("Camera is not ready"))
            return
        }
        val options = FileOutputOptions.Builder(file).build()
        var pending = capture.output.prepareRecording(context, options)
        if (withAudio && ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            pending = runCatching { pending.withAudioEnabled() }.getOrElse { pending }
        }
        recording = runCatching {
            pending.start(mainExecutor) { event ->
                when (event) {
                    is VideoRecordEvent.Start -> _events.tryEmit(CameraEvent.RecordingStarted)
                    is VideoRecordEvent.Finalize -> {
                        recording = null
                        val durationMs = event.recordingStats.recordedDurationNanos / 1_000_000L
                        if (event.hasError()) {
                            _events.tryEmit(
                                CameraEvent.Failure(
                                    "Recording stopped with error ${event.error}",
                                    event.cause,
                                ),
                            )
                        } else {
                            _events.tryEmit(
                                CameraEvent.Finalized(
                                    file = file,
                                    durationMs = durationMs,
                                    hasAudio = audioEnabled,
                                ),
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }.getOrElse { throwable ->
            _events.tryEmit(CameraEvent.Failure("Failed to start recording", throwable))
            null
        }
    }

    fun stopRecording() {
        recording?.stop()
    }

    fun setTorch(enabled: Boolean): Boolean {
        val camera = camera ?: return false
        if (!camera.cameraInfo.hasFlashUnit()) return false
        camera.cameraControl.enableTorch(enabled)
        return true
    }

    fun release() {
        recording?.stop()
        recording = null
        provider?.unbindAll()
        provider = null
        preview = null
        videoCapture = null
        camera = null
    }

    private suspend fun <T> com.google.common.util.concurrent.ListenableFuture<T>.await(): T =
        suspendCancellableCoroutine { continuation ->
            addListener(
                {
                    try {
                        continuation.resume(get())
                    } catch (throwable: Throwable) {
                        continuation.resumeWithException(throwable)
                    }
                },
                mainExecutor,
            )
            continuation.invokeOnCancellation { cancel(true) }
        }
}
