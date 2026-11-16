package com.abufaisal.nutday.data.project

import android.util.Log
import com.abufaisal.nutday.domain.model.Overlay
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** Narrow seam so the auto-saver can be tested without a Room database. */
interface OverlaySaver {
    suspend fun saveOverlays(id: Long, overlays: List<Overlay>): Boolean
}

/**
 * Serialises draft writes on a process-scoped worker. The editor enqueues a conflated snapshot,
 * so even if the ViewModel goes away immediately after a gesture the newest overlay state lands
 * in Room.
 */
@Singleton
class ProjectAutoSaver @Inject constructor(
    private val saver: OverlaySaver,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val channel = Channel<Save>(capacity = Channel.CONFLATED)

    init {
        scope.launch {
            for (save in channel) {
                runCatching { saver.saveOverlays(save.projectId, save.overlays) }
                    .onFailure { Log.e(TAG, "Auto-save failed for project ${save.projectId}", it) }
            }
        }
    }

    fun enqueue(projectId: Long, overlays: List<Overlay>) {
        channel.trySend(Save(projectId, overlays))
    }

    private data class Save(val projectId: Long, val overlays: List<Overlay>)

    private companion object {
        private const val TAG = "ProjectAutoSaver"
    }
}
