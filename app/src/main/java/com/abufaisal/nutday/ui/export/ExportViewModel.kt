package com.abufaisal.nutday.ui.export

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.abufaisal.nutday.R
import com.abufaisal.nutday.data.project.ProjectRepository
import com.abufaisal.nutday.data.settings.SettingsRepository
import com.abufaisal.nutday.domain.model.Project
import com.abufaisal.nutday.work.ExportWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ExportPhase { LOADING, RUNNING, SUCCEEDED, FAILED, CANCELLED }

data class ExportUiState(
    val phase: ExportPhase = ExportPhase.LOADING,
    val progress: Int = 0,
    val project: Project? = null,
    val errorRes: Int? = null,
    val outputPath: String? = null,
)

sealed interface ExportEvent {
    data class OpenResult(val projectId: Long, val path: String) : ExportEvent
    data object Closed : ExportEvent
}

@HiltViewModel
class ExportViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val repository: ProjectRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {
    private val projectId: Long? = savedStateHandle["projectId"]
    private val _state = MutableStateFlow(ExportUiState())
    val state: StateFlow<ExportUiState> = _state.asStateFlow()
    private val _events = Channel<ExportEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()
    private val workManager = WorkManager.getInstance(context)
    private val uniqueName = projectId?.let(ExportWorker::uniqueName)
    private var started = false
    private var navigated = false

    init {
        viewModelScope.launch {
            val id = projectId
            if (id == null) {
                _state.update { it.copy(phase = ExportPhase.FAILED, errorRes = R.string.error_no_video) }
                return@launch
            }
            val project = repository.getProject(id)
            _state.update { it.copy(project = project) }
            if (project == null) {
                _state.update { it.copy(phase = ExportPhase.FAILED, errorRes = R.string.error_no_video) }
                return@launch
            }
            val settings = settingsRepository.settings.first()
            if (!started) {
                started = true
                ExportWorker.enqueue(
                    context = context,
                    projectId = id,
                    quality = settings.quality,
                    keepAudio = settings.keepAudio,
                    watermark = settings.watermarkEnabled,
                    trackCamera = settings.trackCamera,
                )
            }
            collectWork()
        }
    }

    fun retry() {
        val id = projectId ?: return
        if (_state.value.project == null) return
        viewModelScope.launch {
            val settings = settingsRepository.settings.first()
            navigated = false
            _state.update { it.copy(phase = ExportPhase.RUNNING, progress = 0, errorRes = null) }
            ExportWorker.enqueue(
                context = context,
                projectId = id,
                quality = settings.quality,
                keepAudio = settings.keepAudio,
                watermark = settings.watermarkEnabled,
                trackCamera = settings.trackCamera,
            )
        }
    }

    fun cancel() {
        val id = projectId ?: return
        ExportWorker.cancel(context, id)
        _state.update { it.copy(phase = ExportPhase.CANCELLED) }
    }

    private suspend fun collectWork() {
        val name = uniqueName ?: return
        val id = projectId ?: return
        workManager.getWorkInfosForUniqueWorkFlow(name).collect { infos ->
            val info = infos.firstOrNull() ?: return@collect
            when (info.state) {
                WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED, WorkInfo.State.RUNNING -> {
                    val progress = info.progress.getInt(ExportWorker.KEY_PROGRESS, 0)
                    _state.update {
                        it.copy(
                            phase = ExportPhase.RUNNING,
                            progress = progress.coerceIn(0, 100),
                        )
                    }
                }
                WorkInfo.State.SUCCEEDED -> {
                    if (navigated) return@collect
                    navigated = true
                    val path = info.outputData.getString(ExportWorker.KEY_OUTPUT_PATH)
                    _state.update {
                        it.copy(
                            phase = ExportPhase.SUCCEEDED,
                            progress = 100,
                            outputPath = path,
                        )
                    }
                    if (path != null) {
                        _events.send(ExportEvent.OpenResult(id, path))
                    } else {
                        _state.update {
                            it.copy(phase = ExportPhase.FAILED, errorRes = R.string.export_failed_body)
                        }
                    }
                }
                WorkInfo.State.FAILED -> {
                    val res = info.outputData.getInt(ExportWorker.KEY_ERROR_RES, R.string.export_failed_body)
                    _state.update {
                        it.copy(phase = ExportPhase.FAILED, errorRes = res)
                    }
                }
                WorkInfo.State.CANCELLED -> {
                    _state.update { it.copy(phase = ExportPhase.CANCELLED) }
                }
            }
        }
    }
}
