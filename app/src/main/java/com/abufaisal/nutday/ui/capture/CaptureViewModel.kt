package com.abufaisal.nutday.ui.capture

import android.annotation.SuppressLint
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.camera.view.PreviewView
import com.abufaisal.nutday.R
import com.abufaisal.nutday.data.project.ProjectRepository
import com.abufaisal.nutday.data.settings.SettingsRepository
import com.abufaisal.nutday.data.storage.ProjectStorage
import com.abufaisal.nutday.domain.timing.TimingConfig
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class CapturePhase { PERMISSION, IDLE, STARTING, RECORDING, FINALIZING, SAVING, ERROR }

data class CaptureUiState(
    val phase: CapturePhase = CapturePhase.PERMISSION,
    val cameraPermission: Boolean = false,
    val microphonePermission: Boolean = false,
    val microphoneDenied: Boolean = false,
    val permanentlyDenied: Boolean = false,
    val facing: CameraFacing = CameraFacing.BACK,
    val hasFrontCamera: Boolean = true,
    val hasFlash: Boolean = false,
    val torchOn: Boolean = false,
    val markers: List<Long> = emptyList(),
    val elapsedMs: Long = 0L,
    val cooldownRemainingMs: Long = 0L,
    val errorRes: Int? = null,
    val isFinalizing: Boolean = false,
) {
    val shotCount: Int get() = markers.size
    val nextShot: Int get() = (markers.size + 1).coerceAtMost(3)
    val canTapShutter: Boolean
        get() = phase == CapturePhase.IDLE ||
            (phase == CapturePhase.RECORDING && shotCount < 3 && cooldownRemainingMs == 0L)
    val progress: Float get() = shotCount / 3f
}

sealed interface CaptureEvent {
    data class OpenEditor(val projectId: Long) : CaptureEvent
    data object Closed : CaptureEvent
    data class Message(val resId: Int) : CaptureEvent
    data class ShotMarked(val shot: Int) : CaptureEvent
}

@SuppressLint("StaticFieldLeak")
@HiltViewModel
class CaptureViewModel @Inject constructor(
    private val cameraController: CameraController,
    private val repository: ProjectRepository,
    private val storage: ProjectStorage,
    private val settingsRepository: SettingsRepository,
    private val cameraPaths: com.abufaisal.nutday.media.CameraPathExtractor,
) : ViewModel() {

    private val _state = MutableStateFlow(CaptureUiState())
    val state: StateFlow<CaptureUiState> = _state.asStateFlow()

    private val _events = Channel<CaptureEvent>(capacity = Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var lifecycleOwner: LifecycleOwner? = null
    private var previewView: PreviewView? = null
    private var previewAttached = false
    private var recordingFile: File? = null
    private var startElapsedMs = 0L
    private var ticker: Job? = null
    private var stopRequested = false
    private var pendingDiscard = false
    private var keepAudio = true

    init {
        viewModelScope.launch {
            keepAudio = settingsRepository.settings.first().keepAudio
        }
        viewModelScope.launch {
            cameraController.events.collect { event ->
                when (event) {
                    is CameraEvent.Bound -> _state.update {
                        it.copy(
                            facing = event.facing,
                            hasFrontCamera = event.hasFrontCamera,
                            hasFlash = event.hasFlash,
                            phase = if (it.cameraPermission) CapturePhase.IDLE else CapturePhase.PERMISSION,
                        )
                    }
                    CameraEvent.RecordingStarted -> onRecordingStarted()
                    is CameraEvent.Finalized -> onRecordingFinalized(event)
                    is CameraEvent.Failure -> onCameraFailure(event)
                }
            }
        }
    }

    fun onPermissionsChecked(
        cameraGranted: Boolean,
        microphoneGranted: Boolean,
        permanentlyDenied: Boolean,
    ) {
        _state.update {
            it.copy(
                cameraPermission = cameraGranted,
                microphonePermission = microphoneGranted,
                microphoneDenied = !microphoneGranted,
                permanentlyDenied = permanentlyDenied && !cameraGranted,
                phase = if (cameraGranted) {
                    if (it.phase == CapturePhase.PERMISSION) CapturePhase.IDLE else it.phase
                } else {
                    CapturePhase.PERMISSION
                },
            )
        }
    }

    fun attachPreview(owner: LifecycleOwner, view: PreviewView) {
        lifecycleOwner = owner
        previewView = view
        if (!_state.value.cameraPermission) return
        if (previewAttached && _state.value.phase != CapturePhase.ERROR) return
        bindCamera()
    }

    fun detachPreview() {
        previewAttached = false
        previewView = null
        lifecycleOwner = null
        if (_state.value.phase != CapturePhase.RECORDING &&
            _state.value.phase != CapturePhase.STARTING &&
            _state.value.phase != CapturePhase.FINALIZING
        ) {
            cameraController.release()
        }
    }

    private fun bindCamera() {
        val owner = lifecycleOwner ?: return
        val view = previewView ?: return
        previewAttached = true
        viewModelScope.launch {
            cameraController.bind(
                owner = owner,
                previewView = view,
                facing = _state.value.facing,
                withAudio = _state.value.microphonePermission && keepAudio,
            )
        }
    }

    fun onShutter() {
        val current = _state.value
        when {
            current.phase == CapturePhase.IDLE -> startRecording()
            current.phase == CapturePhase.RECORDING &&
                current.shotCount < 3 &&
                current.cooldownRemainingMs == 0L -> addMarker()
            current.phase == CapturePhase.RECORDING && current.cooldownRemainingMs > 0L -> Unit
        }
    }

    private fun startRecording() {
        if (!storage.hasRoomForRecording()) {
            _state.update { it.copy(errorRes = R.string.capture_storage_low) }
            _events.trySend(CaptureEvent.Message(R.string.capture_storage_low))
            return
        }
        val file = storage.newRecordingFile()
        recordingFile = file
        stopRequested = false
        pendingDiscard = false
        _state.update {
            it.copy(
                phase = CapturePhase.STARTING,
                markers = emptyList(),
                elapsedMs = 0,
                cooldownRemainingMs = 0,
                errorRes = null,
                isFinalizing = false,
                torchOn = false,
            )
        }
        cameraController.setTorch(false)
        cameraController.startRecording(
            file = file,
            withAudio = _state.value.microphonePermission && keepAudio,
        )
    }

    private fun onRecordingStarted() {
        if (_state.value.phase != CapturePhase.STARTING) return
        startElapsedMs = SystemClock.elapsedRealtime()
        _state.update {
            it.copy(
                phase = CapturePhase.RECORDING,
                // The first shot keeps SHOT_PRE_ROLL_MS of footage before its marked moment so the
                // story opens on real footage like the reference app, and so a full-cadence capture
                // composes to ~14 s (pre-roll + 2 x cooldown + hold + post-roll).
                markers = listOf(TimingConfig.SHOT_PRE_ROLL_MS),
                elapsedMs = 0L,
                cooldownRemainingMs = TimingConfig.SHUTTER_COOLDOWN_MS,
            )
        }
        _events.trySend(CaptureEvent.ShotMarked(1))
        startTicker()
    }

    private fun addMarker() {
        val elapsed = SystemClock.elapsedRealtime() - startElapsedMs
        val current = _state.value
        val markers = (current.markers + elapsed).take(3)
        val cooldown = if (markers.size >= 3) 0L else TimingConfig.SHUTTER_COOLDOWN_MS
        _state.update {
            it.copy(
                markers = markers,
                cooldownRemainingMs = cooldown,
                elapsedMs = elapsed,
            )
        }
        _events.trySend(CaptureEvent.ShotMarked(markers.size))
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = viewModelScope.launch {
            while (true) {
                val current = _state.value
                if (current.phase != CapturePhase.RECORDING) break
                val elapsed = SystemClock.elapsedRealtime() - startElapsedMs
                val lastMarker = current.markers.lastOrNull()
                val cooldown = if (current.markers.size >= 3 || lastMarker == null) {
                    0L
                } else {
                    (lastMarker + TimingConfig.SHUTTER_COOLDOWN_MS - elapsed).coerceAtLeast(0L)
                }
                _state.update { it.copy(elapsedMs = elapsed, cooldownRemainingMs = cooldown) }
                if (current.markers.size >= 3 &&
                    elapsed >= current.markers.last() + TimingConfig.SHOT_HOLD_MS +
                    TimingConfig.POST_ROLL_MS
                ) {
                    stopAndFinalize()
                    break
                }
                if (elapsed >= TimingConfig.MAX_RECORDING_MS) {
                    if (current.markers.size < 3) {
                        pendingDiscard = true
                        _events.trySend(CaptureEvent.Message(R.string.capture_too_short))
                    }
                    stopAndFinalize()
                    break
                }
                delay(50)
            }
        }
    }

    private fun stopAndFinalize() {
        if (stopRequested) return
        stopRequested = true
        ticker?.cancel()
        ticker = null
        _state.update { it.copy(phase = CapturePhase.FINALIZING, isFinalizing = true) }
        cameraController.stopRecording()
        viewModelScope.launch {
            delay(FINALIZE_TIMEOUT_MS)
            if (_state.value.phase == CapturePhase.FINALIZING) {
                onCameraFailure(CameraEvent.Failure("Recording finalize timed out"))
            }
        }
    }

    fun discard() {
        if (_state.value.phase == CapturePhase.SAVING) return
        pendingDiscard = true
        if (_state.value.phase == CapturePhase.RECORDING ||
            _state.value.phase == CapturePhase.STARTING
        ) {
            stopAndFinalize()
        } else {
            cleanupFile()
            _events.trySend(CaptureEvent.Closed)
        }
    }

    fun onBackgrounded() {
        if (_state.value.phase == CapturePhase.RECORDING ||
            _state.value.phase == CapturePhase.STARTING
        ) {
            pendingDiscard = true
            _events.trySend(CaptureEvent.Message(R.string.capture_backgrounded))
            stopAndFinalize()
        }
    }

    fun toggleTorch() {
        if (_state.value.phase == CapturePhase.RECORDING) return
        if (!_state.value.hasFlash) return
        val next = !_state.value.torchOn
        if (cameraController.setTorch(next)) {
            _state.update { it.copy(torchOn = next) }
        }
    }

    fun switchCamera() {
        if (!_state.value.hasFrontCamera) {
            _events.trySend(CaptureEvent.Message(R.string.capture_no_front_camera))
            return
        }
        if (_state.value.phase == CapturePhase.RECORDING ||
            _state.value.phase == CapturePhase.STARTING ||
            _state.value.phase == CapturePhase.FINALIZING ||
            _state.value.phase == CapturePhase.SAVING
        ) {
            return
        }
        _state.update {
            it.copy(
                facing = if (it.facing == CameraFacing.BACK) CameraFacing.FRONT else CameraFacing.BACK,
                torchOn = false,
                phase = CapturePhase.IDLE,
            )
        }
        previewAttached = false
        cameraController.setTorch(false)
        bindCamera()
    }

    fun retryCamera() {
        if (!_state.value.cameraPermission) return
        _state.update { it.copy(errorRes = null, phase = CapturePhase.IDLE) }
        previewAttached = false
        bindCamera()
    }

    private fun onRecordingFinalized(event: CameraEvent.Finalized) {
        if (_state.value.phase != CapturePhase.FINALIZING) return
        recordingFile = event.file
        if (pendingDiscard) {
            cleanupFile()
            resetAfterRecording()
            _events.trySend(CaptureEvent.Closed)
            return
        }
        val current = _state.value
        if (current.markers.size < 3) {
            cleanupFile()
            resetAfterRecording()
            _events.trySend(CaptureEvent.Message(R.string.capture_too_short))
            return
        }
        val duration = if (event.durationMs > 0) event.durationMs else current.elapsedMs
        val markers = current.markers.map { it.coerceIn(0L, duration) }
        if (markers.distinct().size < 3) {
            cleanupFile()
            resetAfterRecording()
            _events.trySend(CaptureEvent.Message(R.string.capture_too_short))
            return
        }
        _state.update { it.copy(phase = CapturePhase.SAVING, isFinalizing = true) }
        viewModelScope.launch {
            val id = runCatching {
                repository.createProject(event.file, duration, markers)
            }.getOrNull()
            if (id == null) {
                cleanupFile()
                resetAfterRecording()
                _events.trySend(CaptureEvent.Message(R.string.error_generic))
            } else {
                // Measure the camera translation in the background: the editor opens immediately and
                // picks the path up as soon as it lands, so overlays start tracking a few seconds in.
                viewModelScope.launch {
                    val startedAt = SystemClock.elapsedRealtime()
                    runCatching {
                        cameraPaths.extract(event.file)?.let { path ->
                            repository.saveCameraPath(id, path)
                        }
                    }.onFailure { Log.w(TAG, "Camera path unavailable", it) }
                    Log.i(
                        TAG,
                        "Camera path analysis took ${SystemClock.elapsedRealtime() - startedAt} ms",
                    )
                }
                _events.trySend(CaptureEvent.OpenEditor(id))
            }
        }
    }

    private fun onCameraFailure(event: CameraEvent.Failure) {
        val wasRecording = _state.value.phase == CapturePhase.RECORDING ||
            _state.value.phase == CapturePhase.STARTING ||
            _state.value.phase == CapturePhase.FINALIZING
        if (wasRecording) {
            cleanupFile()
        }
        _state.update {
            it.copy(
                phase = CapturePhase.ERROR,
                errorRes = R.string.capture_failed,
                isFinalizing = false,
            )
        }
        _events.trySend(CaptureEvent.Message(R.string.capture_failed))
    }

    private fun resetAfterRecording() {
        ticker?.cancel()
        ticker = null
        stopRequested = false
        pendingDiscard = false
        recordingFile = null
        _state.update {
            it.copy(
                phase = if (it.cameraPermission) CapturePhase.IDLE else CapturePhase.PERMISSION,
                markers = emptyList(),
                elapsedMs = 0,
                cooldownRemainingMs = 0,
                isFinalizing = false,
            )
        }
        previewAttached = false
        bindCamera()
    }

    private fun cleanupFile() {
        recordingFile?.let { file ->
            viewModelScope.launch { storage.deleteFiles(file.absolutePath) }
        }
        recordingFile = null
        stopRequested = false
        pendingDiscard = false
        _state.update {
            it.copy(phase = CapturePhase.IDLE, markers = emptyList(), elapsedMs = 0, cooldownRemainingMs = 0)
        }
    }

    override fun onCleared() {
        ticker?.cancel()
        cameraController.release()
    }

    private companion object {
        const val FINALIZE_TIMEOUT_MS = 5_000L
        const val TAG = "CaptureViewModel"
    }
}
