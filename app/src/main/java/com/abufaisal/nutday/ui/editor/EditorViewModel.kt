package com.abufaisal.nutday.ui.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abufaisal.nutday.R
import com.abufaisal.nutday.data.project.ProjectAutoSaver
import com.abufaisal.nutday.data.project.ProjectRepository
import com.abufaisal.nutday.data.storage.ProjectStorage
import com.abufaisal.nutday.domain.model.LabelData
import com.abufaisal.nutday.domain.model.Overlay
import com.abufaisal.nutday.domain.model.OverlayType
import com.abufaisal.nutday.domain.model.Project
import com.abufaisal.nutday.domain.timing.OverlayTiming
import com.abufaisal.nutday.domain.timing.StoryTimeline
import com.abufaisal.nutday.stickers.ImportedSticker
import com.abufaisal.nutday.stickers.ImportedStickerRenderer
import com.abufaisal.nutday.stickers.ImportedStickerRepository
import com.abufaisal.nutday.stickers.SvgArtwork
import com.abufaisal.nutday.stickers.StickerUsageRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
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
import kotlinx.coroutines.withContext

enum class EditorSheet { NONE, LABEL, STICKER }

data class EditorUiState(
    val loading: Boolean = true,
    val project: Project? = null,
    val timeline: StoryTimeline? = null,
    val overlays: List<Overlay> = emptyList(),
    val selectedShot: Int = 0,
    val selectedOverlayId: String? = null,
    val shotThumbnails: List<Bitmap?> = emptyList(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val sheet: EditorSheet = EditorSheet.NONE,
    val errorRes: Int? = null,
    val importedStickers: List<ImportedSticker> = emptyList(),
    val recentStickerKeys: List<String> = emptyList(),
    val importingStickers: Boolean = false,
    val stickerTintArgb: Int = Color.WHITE,
    val stickerPreviewKey: String? = null,
    val artworkRevision: Int = 0,
    /** Global camera-tracking setting; overlays also carry their own override. */
    val cameraTrackingEnabled: Boolean = true,
) {
    val selectedOverlay: Overlay? get() = overlays.firstOrNull { it.id == selectedOverlayId }
    val selectedShotWindow get() = timeline?.shots?.getOrNull(selectedShot)
}

sealed interface EditorEvent {
    data class OpenExport(val projectId: Long) : EditorEvent
    data class Message(val resId: Int) : EditorEvent
}

@HiltViewModel
class EditorViewModel @Inject constructor(
    private val repository: ProjectRepository,
    private val storage: ProjectStorage,
    private val autoSaver: ProjectAutoSaver,
    private val importedStickers: ImportedStickerRepository,
    private val stickerUsage: StickerUsageRepository,
    private val settingsRepository: com.abufaisal.nutday.data.settings.SettingsRepository,
    @ApplicationContext appContext: Context,
    savedStateHandle: androidx.lifecycle.SavedStateHandle,
) : ViewModel() {
    private val defaultLabelText = appContext.getString(R.string.label_default_text)
    private val projectId: Long? = savedStateHandle["projectId"]
    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state.asStateFlow()
    private val _events = Channel<EditorEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private val undoStack = ArrayDeque<List<Overlay>>()
    private val redoStack = ArrayDeque<List<Overlay>>()
    private var saveJob: Job? = null
    private var gestureSnapshotOpen = false

    init {
        load()
        refreshStickers()
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                _state.update { it.copy(cameraTrackingEnabled = settings.trackCamera) }
            }
        }
        viewModelScope.launch {
            importedStickers.artworkVersion.collect { version ->
                _state.update { it.copy(artworkRevision = version) }
            }
        }
    }

    fun refreshStickers() {
        viewModelScope.launch {
            importedStickers.load()
            val pack = importedStickers.pack.value
            _state.update {
                it.copy(
                    importedStickers = pack?.stickers.orEmpty(),
                    recentStickerKeys = stickerUsage.recent(),
                )
            }
            importedStickers.preload(_state.value.overlays.mapNotNull { it.stickerId })
        }
    }

    fun importedArtwork(id: String): SvgArtwork? = importedStickers.cachedArtwork(id)

    /** Decoded flipbook frames for the editor preview, or null for vector stickers. */
    fun importedFlipbook(id: String): ImportedStickerRenderer.FlipbookArt? =
        importedStickers.cachedFlipbook(id)

    /**
     * Loads one imported sticker's parsed artwork so the picker can draw a real thumbnail for it.
     * The picker calls this for tiles that have no cached artwork yet; the repository caches the
     * result in memory and on disk, so repeat calls are cheap.
     */
    fun ensureArtwork(id: String) {
        viewModelScope.launch { importedStickers.ensureArtwork(id) }
    }

    /** Loads whatever a sticker needs: parsed SVG artwork, or decoded flipbook frames. */
    fun ensureStickerArt(id: String) {
        viewModelScope.launch {
            val sticker = importedStickers.sticker(id)
            if (sticker?.data?.isFlipbook == true) {
                importedStickers.ensureFrames(id)
            } else {
                importedStickers.ensureArtwork(id)
            }
        }
    }

    fun setStickerTint(argb: Int) {
        _state.update { it.copy(stickerTintArgb = argb) }
    }

    /** Flips the camera tracking of the selected overlay only. */
    fun toggleSelectedCameraTracking() {
        val id = _state.value.selectedOverlayId ?: return
        pushUndo()
        _state.update { state ->
            state.copy(
                overlays = state.overlays.map { overlay ->
                    if (overlay.id == id) overlay.copy(trackCamera = !overlay.trackCamera) else overlay
                },
            )
        }
        scheduleSave(immediate = true)
    }

    fun importStickerZip(uri: Uri) {
        importStickers { importedStickers.importZip(uri) }
    }

    fun importStickerFolder(uri: Uri) {
        importStickers { importedStickers.importFolder(uri) }
    }

    private fun importStickers(block: suspend () -> Boolean) {
        if (_state.value.importingStickers) return
        viewModelScope.launch {
            _state.update { it.copy(importingStickers = true) }
            val ok = runCatching { block() }.getOrDefault(false)
            importedStickers.load()
            val pack = importedStickers.pack.value
            _state.update {
                it.copy(
                    importingStickers = false,
                    importedStickers = pack?.stickers.orEmpty(),
                    recentStickerKeys = stickerUsage.recent(),
                )
            }
            _events.send(
                EditorEvent.Message(
                    if (ok) R.string.sticker_import_success else R.string.sticker_import_failed,
                ),
            )
        }
    }

    fun previewSticker(key: String) {
        viewModelScope.launch {
            if (key.startsWith(ImportedStickerRepository.PREFIX)) {
                importedStickers.ensureArtwork(key.removePrefix(ImportedStickerRepository.PREFIX))
            }
            _state.update { it.copy(stickerPreviewKey = key) }
        }
    }

    fun dismissStickerPreview() {
        _state.update { it.copy(stickerPreviewKey = null) }
    }

    private fun load() {
        viewModelScope.launch {
            val id = projectId
            if (id == null) {
                _state.update {
                    it.copy(loading = false, errorRes = R.string.editor_missing_project)
                }
                return@launch
            }
            val project = repository.getProject(id)
            if (project == null) {
                _state.update {
                    it.copy(loading = false, errorRes = R.string.editor_missing_project)
                }
                return@launch
            }
            val timeline = StoryTimeline.fromMarkers(project.markersMs, project.videoDurationMs)
            _state.update {
                it.copy(
                    loading = false,
                    project = project,
                    timeline = timeline,
                    overlays = project.overlays,
                )
            }
            loadThumbnails(project, timeline)
            viewModelScope.launch {
                importedStickers.preload(project.overlays.mapNotNull { it.stickerId })
            }
            awaitCameraPath(id)
        }
    }

    /**
     * The camera path is measured in the background right after capture. Wait for it without
     * blocking the editor, then patch only that field so in-progress overlay edits are untouched.
     */
    private fun awaitCameraPath(id: Long) {
        if (_state.value.project?.cameraPath != null) return
        viewModelScope.launch {
            val withPath = kotlinx.coroutines.withTimeoutOrNull(CAMERA_PATH_TIMEOUT_MS) {
                repository.observeProject(id).first { it?.cameraPath != null }
            } ?: return@launch
            val path = withPath.cameraPath ?: return@launch
            _state.update { state ->
                state.copy(project = state.project?.copy(cameraPath = path))
            }
        }
    }

    private fun loadThumbnails(project: Project, timeline: StoryTimeline) {
        viewModelScope.launch(Dispatchers.IO) {
            val file = java.io.File(project.videoPath)
            val thumbs = timeline.shots.map { shot ->
                storage.frameAt(file, shot.markerMs, 192)
            }
            _state.update { it.copy(shotThumbnails = thumbs) }
        }
    }

    fun selectShot(index: Int) {
        if (index !in 0..2) return
        _state.update {
            it.copy(selectedShot = index, selectedOverlayId = null, sheet = EditorSheet.NONE)
        }
    }

    fun selectOverlay(id: String?) {
        _state.update { it.copy(selectedOverlayId = id) }
    }

    fun addLabel() {
        val shot = _state.value.selectedShot
        val overlay = Overlay(
            id = UUID.randomUUID().toString(),
            type = OverlayType.LABEL,
            shotIndex = shot,
            x = 0.5f,
            y = 0.36f,
            rotationDeg = 0f,
            label = LabelData(text = defaultLabelText),
        )
        pushUndo()
        _state.update {
            it.copy(
                overlays = it.overlays + overlay,
                selectedOverlayId = overlay.id,
                sheet = EditorSheet.LABEL,
            )
        }
        scheduleSave(immediate = true)
    }

    fun addSticker(stickerId: String) {
        val shot = _state.value.selectedShot
        val overlay = Overlay(
            id = UUID.randomUUID().toString(),
            type = OverlayType.STICKER,
            shotIndex = shot,
            x = 0.64f,
            y = 0.64f,
            rotationDeg = OverlayTiming.labelRotation(stickerId + shot),
            stickerId = stickerId,
        )
        pushUndo()
        _state.update {
            it.copy(
                overlays = it.overlays + overlay,
                selectedOverlayId = overlay.id,
                sheet = EditorSheet.NONE,
            )
        }
        markStickerUsed("builtin:$stickerId")
        scheduleSave(immediate = true)
    }

    fun addImportedSticker(id: String) {
        val sticker = importedStickers.sticker(id) ?: return
        val shot = _state.value.selectedShot
        val overlay = Overlay(
            id = UUID.randomUUID().toString(),
            type = OverlayType.STICKER,
            shotIndex = shot,
            x = 0.64f,
            y = 0.64f,
            rotationDeg = OverlayTiming.labelRotation(id + shot),
            stickerId = ImportedStickerRepository.PREFIX + id,
            tintArgb = if (sticker.tintable) _state.value.stickerTintArgb else null,
        )
        pushUndo()
        _state.update {
            it.copy(
                overlays = it.overlays + overlay,
                selectedOverlayId = overlay.id,
                sheet = EditorSheet.NONE,
            )
        }
        markStickerUsed(ImportedStickerRepository.PREFIX + id)
        viewModelScope.launch { importedStickers.ensureArtwork(id) }
        scheduleSave(immediate = true)
    }

    private fun markStickerUsed(key: String) {
        stickerUsage.markUsed(key)
        _state.update { it.copy(recentStickerKeys = stickerUsage.recent()) }
    }

    fun duplicateSelected() {
        val selected = _state.value.selectedOverlay ?: return
        val copy = selected.copy(
            id = UUID.randomUUID().toString(),
            x = (selected.x + 0.05f).coerceIn(0.08f, 0.92f),
            y = (selected.y + 0.05f).coerceIn(0.08f, 0.92f),
        )
        pushUndo()
        _state.update {
            it.copy(overlays = it.overlays + copy, selectedOverlayId = copy.id)
        }
        scheduleSave(immediate = true)
    }

    fun deleteSelected() {
        val selected = _state.value.selectedOverlayId ?: return
        pushUndo()
        _state.update {
            it.copy(
                overlays = it.overlays.filterNot { overlay -> overlay.id == selected },
                selectedOverlayId = null,
            )
        }
        scheduleSave(immediate = true)
        _events.trySend(EditorEvent.Message(R.string.overlay_deleted))
    }

    fun openLabelEditor() {
        val selected = _state.value.selectedOverlay
        if (selected?.type != OverlayType.LABEL) {
            addLabel()
            return
        }
        pushUndo()
        _state.update { it.copy(sheet = EditorSheet.LABEL) }
    }

    fun openStickerPicker() {
        _state.update { it.copy(sheet = EditorSheet.STICKER) }
        refreshStickers()
    }

    fun closeSheet() {
        _state.update { it.copy(sheet = EditorSheet.NONE) }
    }

    fun updateLabel(label: LabelData) {
        val selected = _state.value.selectedOverlay ?: return
        replaceLive { overlay ->
            if (overlay.id == selected.id) overlay.copy(label = label) else overlay
        }
    }

    fun beginOverlayGesture(id: String) {
        if (!gestureSnapshotOpen) {
            pushUndo()
            gestureSnapshotOpen = true
        }
        selectOverlay(id)
    }

    fun transformOverlay(
        id: String,
        dx: Float,
        dy: Float,
        zoom: Float,
        rotation: Float,
    ) {
        replaceLive { overlay ->
            if (overlay.id != id) return@replaceLive overlay
            overlay.copy(
                x = (overlay.x + dx).coerceIn(-0.1f, 1.1f),
                y = (overlay.y + dy).coerceIn(-0.1f, 1.1f),
                scale = (overlay.scale * zoom).coerceIn(0.3f, 4f),
                rotationDeg = overlay.rotationDeg + rotation,
            )
        }
    }

    fun endOverlayGesture(deleteOverlay: Boolean) {
        gestureSnapshotOpen = false
        if (deleteOverlay) {
            val selected = _state.value.selectedOverlayId
            _state.update {
                it.copy(
                    overlays = it.overlays.filterNot { overlay -> overlay.id == selected },
                    selectedOverlayId = null,
                )
            }
        }
        scheduleSave(immediate = true)
    }

    private fun replaceLive(transform: (Overlay) -> Overlay) {
        _state.update { it.copy(overlays = it.overlays.map(transform)) }
        scheduleSave(immediate = false)
    }

    fun undo() {
        val previous = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(_state.value.overlays)
        applyHistory(previous)
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(_state.value.overlays)
        applyHistory(next)
    }

    private fun applyHistory(overlays: List<Overlay>) {
        _state.update {
            it.copy(
                overlays = overlays,
                selectedOverlayId = it.selectedOverlayId?.takeIf { id -> overlays.any { o -> o.id == id } },
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
            )
        }
        scheduleSave(immediate = true)
    }

    private fun pushUndo() {
        undoStack.addLast(_state.value.overlays)
        while (undoStack.size > MAX_HISTORY) undoStack.removeFirst()
        redoStack.clear()
        _state.update {
            it.copy(canUndo = true, canRedo = false)
        }
    }

    private fun scheduleSave(immediate: Boolean) {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            if (!immediate) delay(350)
            val current = _state.value
            current.project?.let { autoSaver.enqueue(it.id, current.overlays) }
        }
    }

    fun requestExport() {
        viewModelScope.launch {
            val current = _state.value
            val project = current.project ?: return@launch
            repository.saveOverlays(project.id, current.overlays)
            _events.send(EditorEvent.OpenExport(project.id))
        }
    }

    fun refreshThumbnail() {
        val project = _state.value.project ?: return
        val timeline = _state.value.timeline ?: return
        loadThumbnails(project, timeline)
    }

    override fun onCleared() {
        val current = _state.value
        current.project?.let { autoSaver.enqueue(it.id, current.overlays) }
    }

    private companion object {
        const val MAX_HISTORY = 40
        const val CAMERA_PATH_TIMEOUT_MS = 60_000L
    }
}
