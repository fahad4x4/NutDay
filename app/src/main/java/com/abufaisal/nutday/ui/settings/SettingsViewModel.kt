package com.abufaisal.nutday.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abufaisal.nutday.data.settings.AppSettings
import com.abufaisal.nutday.data.settings.SettingsRepository
import com.abufaisal.nutday.data.storage.ProjectStorage
import com.abufaisal.nutday.domain.model.ThemeMode
import com.abufaisal.nutday.domain.model.VideoQuality
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val cacheBytes: Long = 0L,
    val clearing: Boolean = false,
)

sealed interface SettingsEvent {
    data object CacheCleared : SettingsEvent
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repository: SettingsRepository,
    private val storage: ProjectStorage,
) : ViewModel() {
    private val local = MutableStateFlow(SettingsUiState())
    private val _events = Channel<SettingsEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    val state: StateFlow<SettingsUiState> = combine(repository.settings, local) { settings, local ->
        local.copy(settings = settings)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(),
    )

    init {
        refreshCache()
    }

    fun setQuality(quality: VideoQuality) {
        viewModelScope.launch { repository.setQuality(quality) }
    }

    fun setKeepAudio(enabled: Boolean) {
        viewModelScope.launch { repository.setKeepAudio(enabled) }
    }

    fun setTheme(theme: ThemeMode) {
        viewModelScope.launch { repository.setTheme(theme) }
    }

    fun setTrackCamera(enabled: Boolean) {
        viewModelScope.launch { repository.setTrackCamera(enabled) }
    }

    fun clearCache() {
        if (local.value.clearing) return
        local.update { it.copy(clearing = true) }
        viewModelScope.launch {
            storage.clearTemporaryFiles()
            local.update { it.copy(clearing = false) }
            refreshCache()
            _events.send(SettingsEvent.CacheCleared)
        }
    }

    private fun refreshCache() {
        viewModelScope.launch {
            local.update { it.copy(cacheBytes = storage.cacheSizeBytes()) }
        }
    }
}
