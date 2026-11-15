package com.abufaisal.nutday.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abufaisal.nutday.data.project.ProjectRepository
import com.abufaisal.nutday.domain.model.Project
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

data class HomeUiState(
    val projects: List<Project> = emptyList(),
    val loading: Boolean = true,
    val deletingId: Long? = null,
)

sealed interface HomeEvent {
    data class Message(val resId: Int) : HomeEvent
}

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val repository: ProjectRepository,
) : ViewModel() {
    private val local = MutableStateFlow(HomeUiState())
    private val _events = Channel<HomeEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    val state: StateFlow<HomeUiState> = combine(repository.projects, local) { projects, localState ->
        localState.copy(projects = projects, loading = false)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(),
    )

    fun delete(project: Project) {
        local.update { it.copy(deletingId = project.id) }
        viewModelScope.launch {
            repository.deleteProject(project.id)
            local.update { it.copy(deletingId = null) }
            _events.send(HomeEvent.Message(com.abufaisal.nutday.R.string.story_deleted))
        }
    }
}
