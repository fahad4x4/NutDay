package com.abufaisal.nutday.data.project

import com.abufaisal.nutday.domain.model.Overlay
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Serialises draft writes on a process-scoped worker. The editor enqueues a conflated snapshot,
 * so even if the ViewModel goes away immediately after a gesture the newest overlay state lands
 * in Room.
 */
@Singleton
class ProjectAutoSaver @Inject constructor(
    private val repository: ProjectRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val channel = Channel<Save>(capacity = Channel.CONFLATED)

    init {
        scope.launch {
            for (save in channel) {
                repository.saveOverlays(save.projectId, save.overlays)
            }
        }
    }

    fun enqueue(projectId: Long, overlays: List<Overlay>) {
        channel.trySend(Save(projectId, overlays))
    }

    private data class Save(val projectId: Long, val overlays: List<Overlay>)
}
